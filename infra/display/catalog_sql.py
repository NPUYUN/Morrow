"""Stage verified data with MySQL's real column types. Never replace existing rows."""
import re
import subprocess

from catalog_data import SIZES, WATERMARKS, columns, quote_value, require

# These seven keys are local auto-increment row numbers. Business references
# (including IDs embedded in URLs and JSON) must stay unchanged across servers.
NATURAL = {
    'morrow_file_reference': ('file_id', 'reference_type', 'reference_id', 'active_reference'),
    'category_brand': ('category_id', 'brand_id'),
    'attr_category': ('category_id', 'attr_id'),
    'spu_attr_value': ('spu_id', 'attr_id'),
    'spu_sku_attr_value': ('spu_id', 'sku_id', 'attr_id'),
    'sku_stock': ('sku_id',),
    'spu_extension': ('spu_id',),
}
GUARD = 'INSERT INTO display_guard SELECT '
SHOP_TAG = 'mall4cloud-shop-detail'
SECTION_TAG = 'mall4cloud-storefront-section'
SHOP_TABLE = 'mall4cloud_multishop.shop_detail'
CLAIMS = 'mall4cloud_multishop.morrow_shop_name_claim'
MIGRATION = '20261231_merchant_order_internal_notes.sql'


def stage(tables, origin):
    require(set(tables) == set(SIZES), 'Unexpected tables')
    yield "SET NAMES utf8mb4; SET time_zone='+00:00'; USE mall4cloud_product;"
    yield "SET SESSION sql_mode='STRICT_ALL_TABLES,NO_ENGINE_SUBSTITUTION';"
    yield "SET SESSION innodb_lock_wait_timeout=10;"
    yield 'CREATE TEMPORARY TABLE display_guard(ok TINYINT NOT NULL CHECK(ok=1));'
    yield "INSERT INTO display_guard VALUES(GET_LOCK('morrow.display.catalog.v1',5));"
    for i, (table, spec) in enumerate(tables.items()):
        yield f'CREATE TEMPORARY TABLE incoming_{i} LIKE {table};'
        fields = columns(spec)
        for j in range(0, len(spec['rows']), 128):
            values = ','.join('(' + ','.join(quote_value(v, origin) for v in row) + ')'
                              for row in spec['rows'][j:j+128])
            yield f'INSERT INTO incoming_{i} ({fields}) VALUES {values};'


def comparison(i, table, spec):
    name = table.split('.')[1]
    cols = spec['columns']
    keys = NATURAL.get(name, (cols[0],))
    preserved = cols[1:] if name in NATURAL else cols
    link = ' AND '.join(f'd.`{key}`=s.`{key}`' for key in keys)
    equal = ' AND '.join(f'(BINARY d.`{c}` <=> BINARY s.`{c}`)' for c in preserved)
    join = f' FROM {table} d JOIN incoming_{i} s ON {link}'
    # Count distinct matched source rows too, for tables without a unique natural key.
    return preserved, join, equal


def confirm(tables):
    for i, (table, spec) in enumerate(tables.items()):
        _, join, equal = comparison(i, table, spec)
        pk = spec['columns'][0]
        size = SIZES[table]
        yield f"SELECT 'checking {table}';"
        yield (GUARD + f'COUNT(*)={size} AND COUNT(DISTINCT s.`{pk}`)={size} '
               f'AND SUM({equal})={size}' + join + ';')
    for tag, bound in WATERMARKS.items():
        yield (GUARD + 'COUNT(*)=1 FROM mall4cloud_leaf.leaf_alloc '
               f"WHERE biz_tag='{tag}' AND max_id>={bound};")


def fresh_only(tables):
    # Existing course samples and tenants are allowed, never a partial catalogue.
    yield "SELECT 'checking external references and reserved ranges';"
    shops = 'incoming_' + str(list(tables).index(SHOP_TABLE))
    yield "SELECT 'checking existing shops and name reservations';"
    yield (GUARD + f'COUNT(*)=0 FROM {SHOP_TABLE} d JOIN {shops} s '
           'ON d.shop_name=s.shop_name WHERE d.shop_status<>-1;')
    yield (GUARD + f'COUNT(*)=0 FROM {CLAIMS} d JOIN {shops} s '
           'ON d.shop_name=s.shop_name OR d.shop_id=s.shop_id;')
    for tag, first in [(SHOP_TAG, 9921400000000), (SECTION_TAG, 100300)]:
        yield (GUARD + 'COUNT(*)=1 FROM mall4cloud_leaf.leaf_alloc '
               f"WHERE biz_tag='{tag}' AND max_id<{first};")
    sku = 'sku_id BETWEEN 9910000000126 AND 9910000002717'
    shop = 'shop_id BETWEEN 9921400000000 AND 9921400000023'
    for table, where in [
        ('mall4cloud_order.order_item', f'{sku} OR spu_id BETWEEN 9910000000123 AND 9910000000986 OR {shop}'),
        ('mall4cloud_product.shop_cart_item', sku),
        ('mall4cloud_multishop.shop_user', f'{shop} OR shop_user_id BETWEEN 9921400001000 AND 9921400001072'),
        ('mall4cloud_platform.sys_user', 'sys_user_id=9921400001072'),
        ('mall4cloud_multishop.index_img', 'img_id BETWEEN 100300 AND 100571'),
        ('mall4cloud_multishop.morrow_storefront_section', 'section_id BETWEEN 100300 AND 100571 OR shop_id=0'),
        ('mall4cloud_biz.morrow_file_reference', "reference_id REGEXP '^banner-100[345][0-9][0-9]-v1$'"),
    ]:
        yield GUARD + f'COUNT(*)=0 FROM {table} WHERE {where};'
    for i, (table, spec) in enumerate(tables.items()):
        _, join, _ = comparison(i, table, spec)
        yield f"SELECT 'checking {table}';"
        if table.endswith('.morrow_storefront_scope'):
            join += ' WHERE d.shop_id<>0'
        yield GUARD + 'COUNT(*)=0' + join + ';'


def statements(tables, origin, mode):
    """probe -> plan or verify -> insert only after media verification.

    The insert path rechecks all conflicts with the same connection holding
    the allocator locks. A failing CHECK aborts the batch before COMMIT.
    """
    require(mode in ('probe', 'plan', 'insert', 'verify'), 'Invalid database action')
    if mode == 'probe':
        yield ('SELECT COUNT(*) FROM mall4cloud_product.spu '
               'WHERE spu_id BETWEEN 9910000000123 AND 9910000000986;')
        return
    yield from stage(tables, origin)
    yield 'SET TRANSACTION ISOLATION LEVEL SERIALIZABLE; START TRANSACTION;'
    yield "SELECT 'checking migration, engines and allocators';"
    yield (GUARD + 'COUNT(*)=1 FROM mall4cloud_platform.morrow_schema_history '
           f"WHERE migration_id='{MIGRATION}';")
    targets = (*tables, 'mall4cloud_leaf.leaf_alloc', CLAIMS)
    names = ','.join("'" + name + "'" for name in targets)
    yield (GUARD + f"COUNT(*)={len(targets)} FROM information_schema.tables "
           f"WHERE ENGINE='InnoDB' AND CONCAT(table_schema,'.',table_name) IN ({names});")
    if mode == 'insert':
        yield ("SELECT biz_tag FROM mall4cloud_leaf.leaf_alloc "
               f"WHERE biz_tag IN ('{SHOP_TAG}','{SECTION_TAG}') ORDER BY biz_tag FOR UPDATE;")
    if mode in ('plan', 'insert'):
        yield from fresh_only(tables)
    if mode == 'insert':
        for i, (table, spec) in enumerate(tables.items()):
            fields, _, _ = comparison(i, table, spec)
            projection = ','.join(f'`{c}`' for c in fields)
            # A platform scope is a single key with no payload and can predate the seed.
            cond = ''
            if table.endswith('.morrow_storefront_scope'):
                yield f'SET @has_scope=(SELECT COUNT(*) FROM {table} WHERE shop_id=0);'
                cond = ' WHERE shop_id<>0 OR @has_scope=0'
            yield f"SELECT 'appending {table}';"
            yield f'INSERT INTO {table} ({projection}) SELECT {projection} FROM incoming_{i}{cond};'
            if table == SHOP_TABLE:
                yield (f'INSERT INTO {CLAIMS} (shop_name,shop_id) '
                       f'SELECT shop_name,shop_id FROM incoming_{i};')
                yield GUARD + f'ROW_COUNT()={SIZES[SHOP_TABLE]};'
        for tag, bound in WATERMARKS.items():
            yield (f'UPDATE mall4cloud_leaf.leaf_alloc SET max_id={bound} '
                   f"WHERE biz_tag='{tag}' AND max_id<{bound};")
            yield GUARD + 'ROW_COUNT()=1;'
    if mode in ('verify', 'insert'):
        # Early R11 installations predate these synthetic claims. Never backfill on verify.
        shops = 'incoming_' + str(list(tables).index(SHOP_TABLE))
        yield (GUARD + f'COUNT(*)=0 FROM {CLAIMS} d JOIN {shops} s '
               'ON d.shop_id=s.shop_id OR d.shop_name=s.shop_name '
               'WHERE d.shop_id<>s.shop_id OR d.shop_name<>s.shop_name;')
        yield from confirm(tables)
    yield ('COMMIT;' if mode == 'insert' else 'ROLLBACK;') + " SELECT 'DISPLAY_OK';"


def execute(container, tables, origin, mode):
    # No --force, automatic reconnect or credential in argv. On any error
    # mysql closes the connection, rolling back all uncommitted InnoDB rows.
    batch = '\n'.join(statements(tables, origin, mode))
    result = subprocess.run(
        ['docker', 'exec', '-i', container, 'sh', '-ec',
         'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql --no-defaults --default-character-set=utf8mb4 '
         '-uroot -N -B --skip-reconnect'],
        input=batch.encode(), capture_output=True, timeout=360)
    lines = result.stdout.decode(errors='replace').strip().splitlines()
    if result.returncode:
        stage_name = next((s for s in reversed(lines) if s.startswith(('checking ', 'appending '))), 'staging')
        err = re.search(rb'ERROR [0-9]+', result.stderr)
        reason = err[0].decode() if err else 'connection/SQL failure'
        raise ValueError(f'{stage_name}: {reason}. Run plan before retrying. No automatic overwrite.')
    if mode == 'probe':
        require(len(lines) == 1 and lines[0] in ('0', '864'), 'Partial SPU range. Inspect before importing.')
        return 'MATCHED' if lines[0] == '864' else 'NEW'
    require(lines and lines[-1] == 'DISPLAY_OK', 'Database action unconfirmed. Run plan again.')
