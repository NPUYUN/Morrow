"""Create separate local managers; retain the existing restricted demonstration roles.

Only synthetic identity/role fixtures are written. No orders, stock, payment,
onboarding decisions or financial terminal states are manufactured here.
"""
from __future__ import annotations
import argparse
import json
from pathlib import Path
import re
import secrets
import subprocess
import bcrypt
from management_demo_context import parse_env_file
from complete_runtime import is_private_runtime_file

ROOT = Path(__file__).resolve().parents[3]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--env-file', type=Path, required=True)
    parser.add_argument('--project', required=True)
    args = parser.parse_args()
    env_path = args.env_file.resolve()
    runtime_root = (ROOT / 'infra/local/.runtime').resolve()
    if not is_private_runtime_file(env_path,ROOT) or not re.fullmatch(r'morrow-[a-z0-9-]+', args.project):
        raise SystemExit('Use a dedicated local runtime and project.')
    config = parse_env_file(env_path)
    if config.get('MORROW_COMPOSE_PROJECT') != args.project:
        raise SystemExit('Project differs from the dedicated environment.')
    actors = [
        ('PLATFORM_MANAGER', 2, 9910000002201, 9910000002202, None, 39103, 'mc_pmanager'),
        ('SHOP_MANAGER', 1, 9910000002203, 9910000002204, int(config['MORROW_DEMO_SHOP_ID']), 39101, 'mc_s1manager'),
        ('SECOND_SHOP_MANAGER', 1, 9910000002205, 9910000002206, int(config['MORROW_TEST_SHOP_ID']), 39102, 'mc_s2manager'),
    ]
    additions = []
    for name, *_rest, username in actors:
        for suffix, value in [('USERNAME', username), ('PASSWORD', 'Mc_' + secrets.token_hex(5))]:
            key = 'MORROW_' + name + '_' + suffix
            if key not in config:
                config[key] = value
                additions.append(key + '=' + value)
    if additions:
        with env_path.open('a', encoding='utf-8') as target:
            target.write('\n# Dedicated complete-local managers; restricted actors remain separate.\n' + '\n'.join(additions) + '\n')
    containers = subprocess.run(['docker', 'ps', '--filter', 'label=com.docker.compose.project=' + args.project,
        '--filter', 'label=com.docker.compose.service=mysql', '--format', '{{.ID}}'], capture_output=True, text=True, check=True).stdout.split()
    if len(containers) != 1:
        raise SystemExit('Expected one owned MySQL container.')

    def sql(value):
        result = subprocess.run(['docker', 'exec', '-i', containers[0], 'sh', '-c',
            'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -N -B -uroot --default-character-set=utf8mb4'],
            input=value.encode(), capture_output=True)
        if result.returncode:
            (env_path.parent / 'complete-access-error.log').write_bytes(result.stderr)
            raise RuntimeError('Dedicated manager fixture SQL failed; inspect locally without publishing credentials.')
        return result.stdout.decode().strip()

    def literal(value):
        return 'NULL' if value is None else '(CONVERT(0x' + str(value).encode().hex() + ' USING utf8mb4) COLLATE utf8mb4_general_ci)'

    spec = json.loads((ROOT / 'docs/api/openapi-v1.json').read_text(encoding='utf-8'))
    grants = {1: {'member-level:read'}, 2: set()}
    # Existing metadata/staff controllers accept their original permission names.
    # Keep aliases explicit rather than granting every future catalog entry.
    for kind in (1, 2):
        grants[kind].update('product:attr:' + action for action in ('read','save','update','delete'))
        grants[kind].update('product:category:' + action for action in ('read','save','update','delete','enableOrDisable'))
        grants[kind].add('product:brand:read')
    grants[1].update('product:category:' + action for action in ('platformRead','shopRead','childRead'))
    grants[1].update('admin:shopUser:' + action for action in ('save','update','delete'))
    grants[2].update('product:brand:' + action for action in ('save','update','delete','status'))
    for family in ('user','userAccount','menuPermission','menuRoute','platformMenuRoute'):
        grants[2].update('system:' + family + ':' + action for action in ('save','update','delete'))
    for methods in spec['paths'].values():
        for operation in methods.values():
            permission = operation.get('x-permission')
            if permission in (None, '', 'authenticated:self', 'shop:create'):
                continue
            for kind, role in [(1, 'MERCHANT'), (2, 'PLATFORM')]:
                if role in operation.get('x-roles', []):
                    grants[kind].add(permission)

    statements = []
    for name, kind, user, auth, tenant, role, default_name in actors:
        code = 'LOCAL-COMPLETE-' + name
        username, password = config['MORROW_' + name + '_USERNAME'], config['MORROW_' + name + '_PASSWORD']
        if not re.fullmatch(r'(?![0-9]+$)[A-Za-z0-9_]{4,16}', username) or not 6 <= len(password) <= 16:
            raise SystemExit('Manager credentials do not satisfy the account policy.')
        table, column = ('mall4cloud_platform.sys_user', 'sys_user_id') if kind == 2 else ('mall4cloud_multishop.shop_user', 'shop_user_id')
        collision = sql(f'SELECT COUNT(*) FROM {table} WHERE {column}={user} AND (code IS NULL OR code<>{literal(code)});'
            f'SELECT COUNT(*) FROM mall4cloud_auth.auth_account WHERE (uid={auth} OR (sys_type={kind} AND username={literal(username)})) AND (uid<>{auth} OR user_id<>{user} OR sys_type<>{kind});'
            f'SELECT COUNT(*) FROM mall4cloud_rbac.role WHERE role_id={role} AND remark<>{literal(code)};')
        if any(int(value) for value in collision.split()):
            raise SystemExit('Synthetic identity collision; no manager fixtures were changed.')
        encoded = bcrypt.hashpw(password.encode(), bcrypt.gensalt(10)).decode()
        columns = f'{column},nick_name,code,has_account' + (',shop_id' if tenant else '')
        values = f'{user},{literal(name)},{literal(code)},1' + (f',{tenant}' if tenant else '')
        if kind == 2:
            columns += ',avatar'
            values += ",''"
        statements.append(f'INSERT INTO {table}({columns}) VALUES({values}) ON DUPLICATE KEY UPDATE has_account=1;')
        statements.append(f'INSERT INTO mall4cloud_auth.auth_account(uid,username,password,create_ip,status,sys_type,user_id,tenant_id,is_admin) VALUES({auth},{literal(username)},{literal(encoded)},\'127.0.0.1\',1,{kind},{user},{tenant or "NULL"},0) ON DUPLICATE KEY UPDATE password=VALUES(password),status=1;')
        statements.append(f'INSERT INTO mall4cloud_rbac.role(role_id,role_name,remark,create_user_id,biz_type,tenant_id) VALUES({role},{literal(name)},{literal(code)},{user},{kind},{tenant or "NULL"}) ON DUPLICATE KEY UPDATE role_name=VALUES(role_name);')
        statements.append(f'DELETE FROM mall4cloud_rbac.role_menu WHERE role_id={role};')
        allowed = ','.join(literal(value) for value in sorted(grants[kind]))
        statements.append(f'INSERT IGNORE INTO mall4cloud_rbac.role_menu(role_id,menu_id,menu_permission_id) SELECT {role},menu_id,menu_permission_id FROM mall4cloud_rbac.menu_permission WHERE biz_type={kind} AND permission IN ({allowed});')
        statements.append(f'INSERT IGNORE INTO mall4cloud_rbac.user_role(user_id,role_id) VALUES({user},{role});')
    collision=sql("SELECT COUNT(*) FROM mall4cloud_order.logistics_carrier WHERE carrier_code='MORROW_LOCAL_TEST' AND mode<>'TEST';")
    if int(collision.strip()):
        raise SystemExit('Synthetic carrier name is already used by a non-TEST configuration.')
    statements.append("INSERT INTO mall4cloud_order.logistics_carrier(carrier_code,name,tracking_pattern,enabled,mode) VALUES('MORROW_LOCAL_TEST','本地测试物流','^MORROWTEST[0-9]{12,30}$',1,'TEST') ON DUPLICATE KEY UPDATE enabled=1;")
    sql('START TRANSACTION;\n' + '\n'.join(statements) + '\nCOMMIT;')
    print('Created/refreshed three separate synthetic managers. Restricted roles 39001-39003 retained. Credentials remain in the dedicated local env file.')


if __name__ == '__main__':
    main()
