"""Validate and read the public display catalogue. No network or database access."""

import gzip
import hashlib
import json
import re
from collections import Counter
from pathlib import Path

HERE = Path(__file__).resolve().parent / 'catalog'
TEMPLATE = 'https://files.example.invalid'
DIGESTS = {
    'objects.json': '99ef3b2f6c860d6412e22c9d9bddc141d2b9b6bdea9e8e47ba20bf2fb31de5c3',
    'media.json': '86054a12da0a7f8dfe80160e193f88fe3bea9377f2e0bf667d92a27d72bdf82d',
    'catalog.json.gz': '864638fe196fdcc9b47892f098a637f52e5bde6b8f7edc101e6ec2e35a6d1a7c',
    'product.ndjson': 'dd262a638ce7ba0bbcd6d257d1207bf0a0faabc16db0621f13df923529bce9c7',
}
TABLES = {
    'mall4cloud_biz': {'morrow_file_asset': 1457, 'morrow_file_reference': 1457},
    'mall4cloud_multishop': {
        'shop_detail': 24, 'morrow_shop_settings': 24, 'morrow_shop_freight_rule': 24,
        'hot_search': 9, 'index_img': 29, 'morrow_storefront_section': 30,
        'morrow_storefront_scope': 25,
    },
    'mall4cloud_product': {
        'brand': 48, 'category': 324, 'category_brand': 576, 'attr': 1,
        'attr_category': 144, 'attr_value': 3, 'spu': 864, 'spu_detail': 864,
        'spu_attr_value': 864, 'sku': 2592, 'spu_sku_attr_value': 2592, 'sku_stock': 2592,
        'spu_extension': 864, 'sku_member_price_revision': 2592,
    },
}
SIZES = {db + '.' + table: n for db, items in TABLES.items() for table, n in items.items()}
# These are the source snapshot bounds. An importer that remaps IDs must use the new upper bounds.
WATERMARKS = {'mall4cloud-shop-detail': 9921400000024, 'mall4cloud-storefront-section': 100572}


def require(ok, message):
    if not ok:
        raise ValueError(message)


def quote_value(value, origin):
    """Serialize data as hex so quotes and newlines never become SQL syntax."""
    if value is None:
        return 'NULL'
    if value == '':
        return "''"
    return 'CONVERT(0x' + value.replace(TEMPLATE, origin).encode('utf8').hex() + ' USING utf8mb4)'


def columns(spec):
    fields = spec['columns']
    require(fields and len(fields) == len(set(fields))
            and all(re.fullmatch(r'[a-z][a-z_0-9]*', c) for c in fields), 'Invalid column names')
    return ','.join(f'`{c}`' for c in fields)


def _index(rows, key):
    result = {r[key]: r for r in rows}
    require(len(result) == len(rows) and None not in result, 'Missing or duplicate ' + key)
    return result


def _records(tables):
    require(set(tables) == set(SIZES), 'Unexpected catalogue tables')
    result = {}
    for table, spec in tables.items():
        columns(spec)
        fields, rows = spec['columns'], spec['rows']
        require(set(spec) == {'columns', 'rows'} and len(rows) == SIZES[table]
                and all(len(row) == len(fields) and re.fullmatch(r'0|[1-9][0-9]*', row[0])
                        and all(v is None or isinstance(v, str) for v in row) for row in rows)
                and len({row[0] for row in rows}) == len(rows), 'Invalid row set: ' + table)
        result[table.split('.')[1]] = [dict(zip(fields, row)) for row in rows]
    return result


def _check_public(rows):
    # Hex digests sometimes contain 11- or 18-digit runs. Only exempt validated digest fields.
    personal = re.compile(r'(?<!\d)(?:1[3-9]\d{9}|\d{17}[\dXx])(?!\d)')
    for name, records in rows.items():
        for record in records:
            for key, value in record.items():
                if name == 'morrow_file_asset' and key in ('sha256', 'declared_sha256', 'complete_sha256'):
                    continue
                require(not value or not personal.search(value), 'Unexpected personal identifier')
    # Each synthetic shop has one file owner. The platform owns category, brand and homepage images.
    owners = {str(9921400000000 + i): str(9921400001000 + 3 * i) for i in range(24)}
    owners['0'] = '9921400001072'
    for table in ('morrow_shop_freight_rule', 'morrow_storefront_section'):
        for row in rows[table]:
            require(row['updated_by'] == owners[row['shop_id']], 'Unexpected content owner')
    for file in rows['morrow_file_asset']:
        require(file['owner_user_id'] == owners[file['tenant_id'] or '0']
                and file['file_name'] in ('xd.jpg', 'xd.png')
                and re.fullmatch(r'morrow/staging/[a-z]+-catalog-[0-9]+', file['staging_object_key']),
                'Unexpected uploader or original upload metadata')


def _photos(rows, paths, manifest):
    require(paths == sorted(manifest) and len(paths) == 1457, 'Invalid object inventory')
    assets = _index(rows['morrow_file_asset'], 'file_id')
    refs = _index(rows['morrow_file_reference'], 'file_id')
    require(assets.keys() == refs.keys(), 'Missing or unclaimed images')
    for file_id, a in assets.items():
        r = refs[file_id]
        key = a['bucket_name'] + '/' + a['object_key']
        prefix = f"mall4cloud/morrow/ready/{a['owner_sys_type']}/{a['owner_user_id']}/{file_id}/"
        require(key.startswith(prefix) and re.fullmatch(
            r'[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}', key[len(prefix):]), 'Invalid media path')
        require(a['status'] == 'READY' and a['scan_state'] == 'CLEAN' and a['private_file'] == '0'
                and all(a[k] is None for k in ('context_id', 'complete_key', 'snapshot_object_key',
                                               'deleted_at', 'failure_code'))
                and a['content_type'] == a['declared_content_type'] in ('image/jpeg', 'image/png')
                and a['sha256'] == a['complete_sha256'] == a['declared_sha256']
                and re.fullmatch(r'[0-9a-f]{64}', a['sha256'])
                and a['declared_size'] == a['file_size'] and 0 < int(a['file_size']) <= 5_000_000
                and manifest.get(key) == {'type': a['content_type'], 'sha256': a['sha256'],
                                          'size': int(a['file_size'])}, 'Unsafe or inconsistent image')
        require(r['released_at'] is None and r['active_reference'] == '1'
                and all(a[k] == r[k] for k in ('owner_sys_type', 'owner_user_id', 'tenant_id', 'scene')),
                'Image reference identity mismatch')

    used = set()

    def check(file_id, url, reference, shop, owner=None, product=False):
        a, r = assets[file_id], refs[file_id]
        require(r['reference_id'] == reference
                and r['reference_type'] == ('PRODUCT_IMAGE' if product else 'SHOP_BANNER')
                and r['scene'] == ('PRODUCT' if product else 'SHOP_BANNER')
                and r['owner_sys_type'] == ('2' if shop == '0' else '1')
                and r['tenant_id'] == (None if shop == '0' else shop)
                and (product or r['owner_user_id'] == owner)
                and url == TEMPLATE + '/' + a['bucket_name'] + '/' + a['object_key'],
                'Unmatched image URL, owner or target')
        used.add(file_id)

    for row in rows['brand']:
        check(row['logo_file_id'], row['img_url'], 'BRAND_' + row['brand_id'], '0', row['logo_owner_user_id'])
    for row in rows['category']:
        if row['shop_id'] == '0':
            check(row['img_file_id'], row['img_url'], 'CAT_' + row['category_id'], '0', row['img_owner_user_id'])
        else:
            require(row['img_file_id'] is None and row['img_url'] is None, 'Unexpected shop category photo')
    shops = _index(rows['shop_detail'], 'shop_id')
    for row in rows['morrow_shop_settings']:
        shop = row['shop_id']
        check(row['logo_file_id'], shops[shop]['shop_logo'], 'shop-logo-' + shop, shop, row['logo_owner_user_id'])
    for row in rows['index_img']:
        require(row['file_reference_id'] == 'banner-' + row['img_id'] + '-v1', 'Invalid banner reference')
        check(row['file_id'], row['img_url'], row['file_reference_id'], row['shop_id'], row['file_owner_user_id'])
    images = {}
    for row in rows['spu']:
        sid = row['spu_id']
        ids, urls = row['image_file_ids'].split(','), row['img_urls'].split(',')
        require(len(ids) == len(set(ids)) == len(urls) and ids[0] == row['main_img_file_id']
                and urls[0] == row['main_img_url'], 'Invalid main photo')
        images[sid] = dict(zip(ids, urls))
        for file_id, url in images[sid].items():
            check(file_id, url, sid, row['shop_id'], product=True)
    for row in rows['sku']:
        require(images[row['spu_id']][row['img_file_id']] == row['img_url'], 'SKU photo mismatch')
    require(used == set(assets) and len({assets[r['main_img_file_id']]['sha256'] for r in rows['spu']}) == 864,
            'Unused assets or duplicate main photos')


def _catalogue(rows, documents):
    shops = _index(rows['shop_detail'], 'shop_id')
    brands = _index(rows['brand'], 'brand_id')
    categories = _index(rows['category'], 'category_id')
    products = _index(rows['spu'], 'spu_id')
    skus = _index(rows['sku'], 'sku_id')
    stock = _index(rows['sku_stock'], 'sku_id')
    extension = _index(rows['spu_extension'], 'spu_id')
    require(set(shops) == {str(9921400000000 + i) for i in range(24)}
            and len({r['shop_name'] for r in shops.values()}) == len(shops)
            and all(r['shop_status'] == '1' and r['onboarding_pending'] == '0'
                    and re.fullmatch('XD-MOCK-[0-9]+', r['business_license'])
                    and r['identity_card_front'] is None and r['identity_card_later'] is None
                    for r in shops.values()), 'Unexpected shop identity')
    require(all(r['contact_phone'] is None and r['business_address'] is None
                and r['shop_id'] == r['logo_owner_tenant_id'] for r in rows['morrow_shop_settings'])
            and all(set(shops) == {r['shop_id'] for r in rows[name]}
                    for name in ('morrow_shop_settings', 'morrow_shop_freight_rule')),
            'Invalid shop settings or private contact data')
    require(Counter(p['shop_id'] for p in products.values()) == {s: 36 for s in shops}
            and Counter(s['spu_id'] for s in skus.values()) == {p: 3 for p in products}
            and extension.keys() == products.keys() and all(
                _index(rows[k], 'spu_id').keys() == products.keys() for k in ('spu_detail', 'spu_attr_value'))
            and stock.keys() == skus.keys() == _index(rows['sku_member_price_revision'], 'sku_id').keys(),
            'Incomplete product catalogue')

    levels = Counter(c['level'] for c in categories.values() if c['shop_id'] == '0')
    require(levels == {'0': 12, '1': 48, '2': 144}, 'Unexpected platform categories')
    for c in categories.values():
        parent = c['parent_id']
        path = '' if parent == '0' else (categories[parent]['path'] + '-' + parent).lstrip('-')
        require(c['status'] == '1' and (c['shop_id'] == '0' or c['shop_id'] in shops)
                and (parent == '0' or categories[parent]['shop_id'] == c['shop_id'])
                and c['path'] == path and int(c['level']) == (len(path.split('-')) if path else 0),
                'Category path or tenant mismatch')
    links = {(x['brand_id'], x['category_id']) for x in rows['category_brand']}
    require(len(links) == len(rows['category_brand']) and all(
        b in brands and categories[c]['shop_id'] == '0' for b, c in links), 'Invalid brand categories')
    attributes = _index(rows['attr'], 'attr_id')
    require(all(x['attr_id'] in attributes for name in ('attr_category', 'attr_value', 'spu_attr_value')
                for x in rows[name]) and {x['category_id'] for x in rows['attr_category']}
            == {x['category_id'] for x in products.values()}, 'Unmatched product attributes')
    sku_attributes = _index(rows['spu_sku_attr_value'], 'sku_id')
    totals = Counter()
    for sku_id, sku in skus.items():
        amount = stock[sku_id]
        option = sku_attributes[sku_id]
        product = products[sku['spu_id']]
        require(sku['status'] == '1' and sku['attrs'] == option['attr_id'] in attributes
                and option['spu_id'] == sku['spu_id'] and option['attr_value_name'] == sku['sku_name']
                and int(sku['price_fee']) >= int(product['price_fee']) > 0
                and amount['stock'] == amount['actual_stock'] and amount['lock_stock'] == '0'
                and int(amount['stock']) > 0, 'Invalid SKU, price or stock')
        totals[sku['spu_id']] += int(amount['stock'])

    lines = documents.splitlines()
    require(len(lines) == 2 * len(products), 'Unexpected bulk document count')
    seen = set()
    for action, body in zip(lines[::2], lines[1::2]):
        doc = json.loads(body)
        sid = str(doc['spuId'])
        p = products[sid]
        ext = extension[sid]
        category = categories[p['category_id']]
        local = categories[p['shop_category_id']]
        require(json.loads(action) == {'index': {'_index': 'product', '_id': sid}} and sid not in seen
                and p['status'] == '1' and p['review_status'] == 'APPROVED'
                and doc['spuStatus'] == 1 and doc['hasStock'] is True
                and doc['spuName'] == p['name'] and doc['mainImgUrl'] == p['main_img_url']
                and doc['shopId'] == int(p['shop_id']) and doc['shopName'] == shops[p['shop_id']]['shop_name']
                and (p['brand_id'], p['category_id']) in links and doc['brandId'] == int(p['brand_id'])
                and doc['brandName'] == brands[p['brand_id']]['name']
                and doc['categoryId'] == int(p['category_id']) and doc['categoryName'] == category['name']
                and category['path'] == f"{doc['primaryCategoryId']}-{doc['secondaryCategoryId']}"
                and local['shop_id'] == p['shop_id'] and doc['shopSecondaryCategoryId'] == int(p['shop_category_id'])
                and doc['shopPrimaryCategoryId'] == int(local['parent_id'])
                and doc['priceFee'] == int(p['price_fee']) and doc['marketPriceFee'] == int(p['market_price_fee'])
                and doc['stock'] == totals[sid] == int(ext['stock']) == int(ext['actual_stock']) > 0
                and doc['saleNum'] == int(ext['sale_num']) == int(ext['lock_stock']) == 0,
                'Product projection mismatch')
        seen.add(sid)

    require(set(_index(rows['morrow_storefront_scope'], 'shop_id')) == set(shops) | {'0'},
            'Unexpected storefront scopes')
    for row in rows['index_img']:
        target, shop = row['link_value'], row['shop_id']
        require(row['status'] == '1' and (
            (row['link_type'] == 'CATEGORY' and categories[target]['shop_id'] == shop)
            or (row['link_type'] == 'SPU' and target == row['spu_id']
                and shop in ('0', products[target]['shop_id']))), 'Wrong banner target')
    for section in rows['morrow_storefront_section']:
        body = json.loads(section['body_json'])
        require(section['status'] == 'PUBLISHED' and body['type'] == 'SPU_LIST'
                and body['spuIds'] and all(section['shop_id'] in ('0', products[sid]['shop_id'])
                                           for sid in body['spuIds']), 'Wrong storefront product')
    require(all(any(h['content'] in p['name'] for p in products.values()) for h in rows['hot_search']),
            'Unmatched search suggestions')


def read_bundle():
    """Return original {database.table: {columns, rows}} data after validating the complete snapshot."""
    data = {}
    require(HERE.is_dir() and not HERE.is_symlink(), 'Invalid catalogue directory')
    for name, digest in DIGESTS.items():
        path = HERE / name
        require(not path.is_symlink() and path.is_file(), 'Missing or linked catalogue file: ' + name)
        raw = path.read_bytes()
        require(hashlib.sha256(raw).hexdigest() == digest, 'Catalogue checksum mismatch: ' + name)
        data[name] = raw
    payload = gzip.decompress(data['catalog.json.gz'])
    # This bundle has only a replaceable public origin. No private host, contact or account material.
    forbidden = re.compile(rb'@|localhost|127\.0\.0\.1|https?://|password|authorization|accessToken|'
                           rb'refreshToken|private key|secret|credential|bearer ', re.IGNORECASE)
    prefix = (TEMPLATE + '/mall4cloud/morrow/ready/').encode()
    for content in (payload, data['product.ndjson']):
        require(not forbidden.search(content.replace(prefix, b'')), 'Unexpected private data or external origin')
    try:
        tables = json.loads(payload)
        rows = _records(tables)
        _check_public(rows)
        _photos(rows, json.loads(data['objects.json']), json.loads(data['media.json']))
        _catalogue(rows, data['product.ndjson'])
    except (KeyError, TypeError, IndexError) as exc:
        raise ValueError('Missing or invalid catalogue data') from exc
    return tables
