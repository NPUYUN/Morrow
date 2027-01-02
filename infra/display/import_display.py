#!/usr/bin/env python3
"""Install or check the public catalogue on an existing Morrow demo stack."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import hashlib
import json
from pathlib import Path
import re
import sys
import time

sys.dont_write_bytecode = True
HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent / 'linux'))
import demo_cloud as cloud
import catalog_data
import catalog_sql
import public_assets as media
from catalog_data import require

CREDITS = {
    'NOTICE.txt': '7e2b32f1bcd691324d9b3da94555658afa21110b8c8cf68df8ae52af5bd01d22',
    'photos.json': '3cfc307583215dc1df03df8b01135c8a327a4476041a04100a5e153a0cbc20bc',
}


def offline(origin):
    for name, digest in CREDITS.items():
        path = HERE / name
        require(not path.is_symlink() and hashlib.sha256(path.read_bytes()).hexdigest() == digest,
                'Missing or changed attribution: ' + name)
    tables = catalog_data.read_bundle()
    directory = HERE / 'media'
    require(not directory.is_symlink(), 'Unexpected media link')
    assets, docs = media.load_assets(directory, origin)
    files = {path for path, item in assets.values()}
    require(len(files) == 1148 and files == set(directory.iterdir()), 'Unexpected or missing photo files')
    return tables, assets, docs


def validate_settings(cfg):
    project = cfg.get('MORROW_COMPOSE_PROJECT', '')
    require(re.fullmatch(r'morrow-[a-z0-9_-]+', project), 'Select the intended Morrow Compose project')
    require(cfg.get('MORROW_PAYMENT_ADAPTER') in ('test', 'disabled'), 'TEST or disabled payment only')
    require(cfg.get('MINIO_PUBLIC_BUCKET') == 'mall4cloud' and
            cfg.get('MINIO_PRIVATE_BUCKET') == 'morrow-private', 'Unexpected bucket configuration')
    origin = cfg.get('MORROW_FILE_PUBLIC_ORIGIN', '')
    require(origin in ('http://127.0.0.1:9000', 'http://127.0.0.1:19000') or
            (len(origin) <= 118 and re.fullmatch(r'https://[a-z0-9.-]+\.[a-z]{2,63}', origin)
             and not origin.endswith(('.invalid', '.localhost', '.example', '.test', '.local'))),
            'Set a browser-reachable media origin without a trailing slash')
    require(all(cfg.get(k) for k in ('MINIO_ROOT_USER', 'MINIO_ROOT_PASSWORD', 'ELASTIC_PASSWORD',
                                     'MORROW_FEIGN_KEY', 'MORROW_FEIGN_SECRET')), 'Incomplete private runtime settings')
    require(re.fullmatch(r'[a-zA-Z0-9_-]+', cfg['MORROW_FEIGN_KEY'])
            and re.fullmatch(r'[!-~]+', cfg['MORROW_FEIGN_SECRET']), 'Invalid internal service credentials')
    require(cfg.get('MORROW_ELASTIC_PORT', '').isdecimal()
            and 0 < int(cfg['MORROW_ELASTIC_PORT']) <= 65535, 'Invalid search port')


def settings(env, runtime):
    require(env and env.is_file() and not env.is_symlink(), 'Specify the existing private --env file')
    if runtime:
        cfg = cloud.settings(env, runtime)
    else:
        # local.ps1 starts Java on Windows, with the middleware in Docker Desktop.
        cfg = cloud.read_settings(env, allow_identical=True)
        require(cfg.get('MORROW_COMPOSE_PROJECT') == 'morrow-complete'
                and Path(cfg['MORROW_RUNTIME_DIR']).resolve() == env.resolve().parent,
                'Use the complete-local environment or pass --runtime for a Linux release')
    validate_settings(cfg)
    return cfg


def services(cfg):
    ids = {name: cloud.owned(cfg['MORROW_COMPOSE_PROJECT'], name)
           for name in ('mysql', 'redis', 'minio', 'elasticsearch')}
    for service, container_port, host_port in [('minio', 9000, 9000),
                                                ('elasticsearch', 9200, int(cfg['MORROW_ELASTIC_PORT']))]:
        require(cloud.docker('port', ids[service], f'{container_port}/tcp') == f'127.0.0.1:{host_port}',
                'Unexpected Docker binding: ' + service)
    # Catch a stopped web/gateway before making any changes.
    cloud.get_data(5180, '/api/mall4cloud_search/ua/search/simple_page?pageNum=1&pageSize=10')
    return ids


def cache_keys(tables):
    keys = {'mall4cloud_multishop:hot_search_list::0', 'mall4cloud_multishop:index_img::0'}
    cat = tables['mall4cloud_product.category']
    for row in cat['rows']:
        fields = dict(zip(cat['columns'], row))
        shop, parent = fields['shop_id'], fields['parent_id']
        keys.add('mall4cloud_product:category_list_all_of_shop:shopId:::' + shop)
        for prefix in ('category_list', 'category_list:shopIdAndParentId'):
            keys.add(f'mall4cloud_product:{prefix}:::{shop}:{parent}')
    for row in tables['mall4cloud_multishop.shop_detail']['rows']:
        keys.add('mall4cloud_multishop:shop_detail:getById:::' + row[0])
    return sorted(keys)


def refresh_categories(redis, tables):
    count = cloud.docker('exec', redis, 'sh', '-ec',
                         'REDISCLI_AUTH="$REDIS_PASSWORD" redis-cli --raw DEL "$@"',
                         'sh', *cache_keys(tables))
    require(count.isdigit(), 'Failed to invalidate display category keys')


def fix_missing_index(docs, cfg):
    port = int(cfg['MORROW_ELASTIC_PORT'])
    password = cfg['ELASTIC_PASSWORD']
    # Give Canal priority. Do not overwrite a document created while we wait.
    for delay in (0, 1, 2, 4, 8):
        if delay:
            time.sleep(delay)
        missing = media.scan_index(docs, port, password)
        if not missing:
            return 0

    def live_product(sid):
        data = cloud.get_data(9104, '/feign/insider/product/loadEsProductBO?spuId=' + sid,
                              {cfg['MORROW_FEIGN_KEY']: cfg['MORROW_FEIGN_SECRET']})
        for field in ('spuId', 'shopId', 'categoryId', 'primaryCategoryId', 'secondaryCategoryId',
                      'shopPrimaryCategoryId', 'shopSecondaryCategoryId', 'priceFee', 'marketPriceFee'):
            if data.get(field) is not None:
                data[field] = int(data[field])
        require(all(data.get(field) == docs[sid][field] for field in (*media.FIELDS, 'stock')),
                'Live product does not match the demonstration catalogue: ' + sid)
        return data

    with ThreadPoolExecutor(max_workers=3) as pool:
        authoritative = dict(zip(missing, pool.map(live_product, missing)))
    media.publish_index(authoritative, port, password)
    return len(missing)


def verify_storefront(tables, docs):
    def get(path):
        return cloud.get_data(5180, '/api/' + path)

    home = get('mall4cloud_multishop/ua/storefront/home?shopId=0&client=WEB')
    active = {str(section['sectionId']): section for section in home['sections']
              if section['state'] == 'AVAILABLE'}
    sections = tables['mall4cloud_multishop.morrow_storefront_section']
    expected = {r[0]: json.loads(r[3])['spuIds'] for r in sections['rows'] if r[1] == '0'}
    require(home['configured'] and len(expected) == 6 and all(
        key in active and sorted(str(p['spuId']) for p in active[key]['products']) == sorted(ids)
        for key, ids in expected.items()), 'Expected six published sections with the correct product cards')
    require({'HERO', 'SIDE_A', 'SIDE_B'} <= {b['position'] for b in home['banners']} and
            sum(b['position'] == 'HERO' for b in home['banners']) >= 3, 'Missing homepage banners')
    search = get('mall4cloud_search/ua/search/simple_page?pageNum=1&pageSize=10')
    require(int(search['total']) >= len(docs), 'Search catalogue incomplete')
    sample = next(iter(docs))
    detail = get('mall4cloud_product/ua/spu/prod_info?spuId=' + sample)
    require(str(detail['spuId']) == sample and detail['mainImgUrl'] == docs[sample]['mainImgUrl']
            and len(detail['skus']) == 3 and detail['saleStatus'] == 'ON_SALE', 'Product detail check failed')
    # Query each store through the web proxy to catch stale store scopes or unavailable cards.
    for row in sections['rows']:
        if row[1] == '0':
            continue
        store = get('mall4cloud_multishop/ua/storefront/home?shopId=' + row[1] + '&client=WEB')
        cards = [p for s in store['sections'] if str(s['sectionId']) == row[0]
                 and s['state'] == 'AVAILABLE' for p in s['products']]
        require(store['banners'] and all(str(p['shopId']) == row[1] for p in cards)
                and sorted(str(p['spuId']) for p in cards) == sorted(json.loads(row[3])['spuIds']),
                'Unexpected shop recommendations: ' + row[1])
    print('Web: 6 sections, 60 cards, 5 banners, 24 stores, 3 sample SKUs. Search total:', search['total'])


def run(action, cfg, tables, assets, docs):
    containers = services(cfg)
    origin = cfg['MORROW_FILE_PUBLIC_ORIGIN']
    port, password = int(cfg['MORROW_ELASTIC_PORT']), cfg['ELASTIC_PASSWORD']

    def database(mode):
        return catalog_sql.execute(containers['mysql'], tables, origin, mode)

    state = database('probe')
    database('verify' if state == 'MATCHED' else 'plan')
    missing = media.scan_index(docs, port, password)
    require(state != 'NEW' or len(missing) == len(docs), 'Existing index IDs overlap the new catalogue')
    matches = media.inspect_media(assets, 9000)
    print(f"Project {cfg['MORROW_COMPOSE_PROJECT']}, media {origin}, database {state}, "
          f"images present {matches}/{len(assets)}, missing index IDs {len(missing)}", flush=True)
    if action == 'plan':
        return
    if action == 'apply':
        if matches < len(assets):
            media.publish_media(assets, 9000, cfg['MINIO_ROOT_USER'], cfg['MINIO_ROOT_PASSWORD'])
        if state == 'NEW':
            # Canal can immediately publish every inserted SPU, so check ES again just before commit.
            require(len(media.scan_index(docs, port, password)) == len(docs), 'New index collision')
            database('insert')
            print('Database transaction committed. No accounts or orders imported.', flush=True)
        database('verify')
        refresh_categories(containers['redis'], tables)
        print('Index IDs requiring live product lookup:', fix_missing_index(docs, cfg))
    else:
        require(state == 'MATCHED' and matches == len(assets) and not missing, 'Incomplete. Run plan first.')
    # Verify the real public path even if every object was already present.
    for wait in (0, 1, 2, 4):
        try:
            if wait:
                time.sleep(wait)
            media.verify_index(docs, port, password)
            verify_storefront(tables, docs)
            break
        except (ValueError, cloud.Failure):
            if wait == 4:
                raise


def main():
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    parser.add_argument('action', choices=['check', 'plan', 'apply', 'verify'])
    parser.add_argument('--env', type=Path, help='Private settings file from the running deployment')
    parser.add_argument('--runtime', type=Path, help='Existing Linux runtime directory')
    args = parser.parse_args()
    try:
        cfg = None if args.action == 'check' else settings(args.env, args.runtime)
        bundle = offline(cfg['MORROW_FILE_PUBLIC_ORIGIN'] if cfg else catalog_data.TEMPLATE)
        print('Local files OK: 23 tables, 864 products, 2592 SKUs, 1457 public images, 1148 distinct files.')
        if cfg:
            run(args.action, cfg, *bundle)
        print(args.action.upper() + ' PASS')
    except (ValueError, cloud.Failure) as exc:
        # Do not include SQL, API bodies, credentials or environment dumps in logs.
        raise SystemExit(f'Display import stopped: {exc}') from None
    except Exception as exc:
        raise SystemExit('Display import stopped: ' + type(exc).__name__ + '. Check deployment and run plan.') from None


if __name__ == '__main__':
    main()
