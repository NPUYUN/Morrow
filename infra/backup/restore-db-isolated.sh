#!/usr/bin/env bash
set -Eeuo pipefail
umask 077

usage() {
  printf 'Usage: %s --archive /secure/path/morrow-db-*.sql.gz.age --apply --isolated-target morrow-restore-YYYYMMDDTHHMMSSZ --config-target /secure/new/recovery-config-dir\n' "$0"
}
archive=
apply=0
target=
config_target=
while (($#)); do
  case "$1" in
    --archive) archive=${2:?}; shift 2 ;;
    --apply) apply=1; shift ;;
    --isolated-target) target=${2:?}; shift 2 ;;
    --config-target) config_target=${2:?}; shift 2 ;;
    --help|-h) usage; exit 0 ;;
    *) usage >&2; exit 2 ;;
  esac
done

[[ "$apply" == 1 ]] || { printf 'Restore writes its named target volume; pass --apply explicitly.\n' >&2; exit 2; }
[[ "$target" =~ ^morrow-restore-[0-9]{8}T[0-9]{6}Z$ ]] || { printf 'Target must be a unique morrow-restore-UTC timestamp name.\n' >&2; exit 2; }
[[ "$config_target" = /* && ! -e "$config_target" && ! -L "$config_target" ]] || { printf 'Provide a new absolute --config-target path outside the active configuration.\n' >&2; exit 2; }
[[ -f "$archive" && ! -L "$archive" && "$(basename "$archive")" == morrow-db-*.sql.gz.age ]] || { printf 'Archive must be a regular Morrow encrypted database backup file.\n' >&2; exit 2; }
manifest="${archive%.sql.gz.age}.manifest.json"
[[ -f "$manifest" && ! -L "$manifest" ]] || { printf 'Matching backup manifest is missing.\n' >&2; exit 2; }
archive=$(realpath -e -- "$archive")
manifest=$(realpath -e -- "$manifest")
archive_dir=$(dirname "$archive")
archive_stamp=$(basename "$archive" .sql.gz.age)
archive_stamp=${archive_stamp#morrow-db-}
config_archive="$archive_dir/morrow-config-$archive_stamp.tar.gz.age"
[[ -f "$config_archive" && ! -L "$config_archive" ]] || { printf 'Matching encrypted deployment configuration archive is missing.\n' >&2; exit 2; }
identity_file=${MORROW_BACKUP_AGE_IDENTITY_FILE:-}
[[ -n "$identity_file" && -f "$identity_file" && ! -L "$identity_file" ]] || { printf 'External age identity file is missing or is a symlink.\n' >&2; exit 2; }
repo_root=$(realpath -e -- "${MORROW_REPO_ROOT:?Set MORROW_REPO_ROOT to the matching source checkout}")
report_root=${MORROW_RESTORE_REPORT_DIR:?Set an external protected restore report directory}
active_config_root=${MORROW_ACTIVE_CONFIG_ROOT:?Set MORROW_ACTIVE_CONFIG_ROOT to the currently active protected config directory}
report_root=$(realpath -m -- "$report_root")
active_config_root=$(realpath -e -- "$active_config_root")
python3 "$repo_root/infra/backup/backup_safety.py" restore-paths "$repo_root" "$active_config_root" "$identity_file" "$archive" "$report_root" "$config_target"
config_target=$(realpath -m -- "$config_target")
identity_file=$(realpath -e -- "$identity_file")
[[ ! -e "$report_root/$target.restore.json" && ! -e "$report_root/$target.expected-migrations.tsv" ]] || { printf 'Restore evidence for this target already exists; select a new target.\n' >&2; exit 2; }

for tool in docker age gzip tar sha256sum python3 realpath openssl flock; do
  command -v "$tool" >/dev/null 2>&1 || { printf 'Missing required command: %s\n' "$tool" >&2; exit 2; }
done
maintenance_lock=${MORROW_SCHEMA_MAINTENANCE_LOCK:-/run/lock/morrow-schema-maintenance.lock}
[[ ! -L "$maintenance_lock" ]] || { printf 'Maintenance lock must not be a symlink.\n' >&2; exit 2; }
exec 8>"$maintenance_lock"
flock -n 8 || { printf 'A schema migration, backup, or maintenance operation is active.\n' >&2; exit 2; }
docker image inspect mysql:8.0.35 >/dev/null 2>&1 || { printf 'mysql:8.0.35 image is not present; restore will not pull an unpinned image automatically.\n' >&2; exit 3; }
volume="${target}-data"
if docker container inspect "$target" >/dev/null 2>&1 || docker volume inspect "$volume" >/dev/null 2>&1; then
  printf 'Isolated target container or volume already exists; no data was overwritten or removed.\n' >&2; exit 3
fi

archive_sha=$(sha256sum "$archive" | cut -d ' ' -f 1)
config_archive_sha=$(sha256sum "$config_archive" | cut -d ' ' -f 1)
python3 - "$manifest" "$archive" "$archive_sha" "$config_archive" "$config_archive_sha" "$repo_root/infra/local/migration-registry.json" <<'PY'
import hashlib, json, pathlib, sys
manifest_path, archive_path, archive_sha, config_archive_path, config_archive_sha, registry_path = sys.argv[1:]
manifest = json.loads(pathlib.Path(manifest_path).read_text(encoding="utf-8"))
registry = pathlib.Path(registry_path)
if manifest.get("formatVersion") != 1 or manifest.get("status") != "COMPLETE" or manifest.get("encryptedArchive", {}).get("sha256") != archive_sha:
    raise SystemExit("Manifest status or encrypted archive digest does not match.")
if manifest.get("encryptedConfigurationArchive", {}).get("sha256") != config_archive_sha:
    raise SystemExit("Manifest does not match the encrypted deployment configuration archive.")
if not manifest.get("consistency", {}).get("ddlFrozen") or not manifest.get("consistency", {}).get("applicationsStopped"):
    raise SystemExit("Backup manifest does not prove DDL freeze and stopped applications.")
if hashlib.sha256(registry.read_bytes()).hexdigest() != manifest.get("migrationRegistrySha256"):
    raise SystemExit("Restore requires the exact migration registry used when this backup was created.")
root = registry.parents[2]
validation = manifest.get("validationSqlSha256", {})
for key, rel in {
    "criticalCounts": "infra/backup/critical-counts.sql",
    "recoverySummaries": "infra/backup/recovery-summaries.sql",
    "couponInventory": "infra/backup/coupon-table-inventory.sql",
}.items():
    if hashlib.sha256((root / rel).read_bytes()).hexdigest() != validation.get(key):
        raise SystemExit(f"Restore validation SQL differs from the backup source: {key}.")
if not manifest.get("mysqlServerVersion"):
    raise SystemExit("Backup manifest has no MySQL server version.")
if not isinstance(manifest.get("criticalTableRows"), dict) or not manifest.get("recoverySummaries"):
    raise SystemExit("Backup manifest has no critical-row or recovery-summary baseline.")
PY
age --decrypt --identity "$identity_file" "$config_archive" \
  | gzip --decompress --stdout \
  | python3 "$repo_root/infra/backup/backup_safety.py" extract-config "$config_target"

restore_password=$(openssl rand -hex 24)
docker volume create "$volume" >/dev/null
docker run --detach --name "$target" --network none --restart no \
  --mount "type=volume,source=$volume,target=/var/lib/mysql" \
  --env "MYSQL_ROOT_PASSWORD=$restore_password" \
  mysql:8.0.35 --character-set-server=utf8mb4 --collation-server=utf8mb4_general_ci >/dev/null

ready=0
for _ in $(seq 1 120); do
  if docker exec --env "MYSQL_PWD=$restore_password" "$target" mysqladmin --user=root ping --silent >/dev/null 2>&1; then ready=1; break; fi
  sleep 2
done
(( ready == 1 )) || { printf 'Isolated MySQL did not become ready; container and volume were retained for diagnosis.\n' >&2; exit 4; }

age --decrypt --identity "$identity_file" "$archive" \
  | gzip --decompress --stdout \
  | docker exec --interactive --env "MYSQL_PWD=$restore_password" "$target" mysql --user=root

phase=validate
schema_sql="SELECT COUNT(*) FROM information_schema.schemata WHERE schema_name IN ('mall4cloud_auth','mall4cloud_biz','mall4cloud_leaf','mall4cloud_multishop','mall4cloud_nacos','mall4cloud_order','mall4cloud_payment','mall4cloud_platform','mall4cloud_product','mall4cloud_rbac','mall4cloud_seata','mall4cloud_user')"
schema_count=$(docker exec --env "MYSQL_PWD=$restore_password" "$target" mysql --user=root --batch --skip-column-names -e "$schema_sql" | tr -d '[:space:]')
[[ "$schema_count" == 12 ]] || { printf 'Restored schema inventory is incomplete; isolated data was retained for diagnosis.\n' >&2; exit 5; }
table_total=$(docker exec --env "MYSQL_PWD=$restore_password" "$target" mysql --user=root --batch --skip-column-names -e \
  'SELECT COUNT(*) FROM information_schema.tables WHERE table_type=0x42415345205441424c45 AND table_schema LIKE 0x6d616c6c34636c6f75645f25' | tr -d '[:space:]')
[[ "$table_total" =~ ^[0-9]+$ ]] || { printf 'Restored base-table inventory is unreadable.\n' >&2; exit 5; }
restore_mysql_version=$(docker exec --env "MYSQL_PWD=$restore_password" "$target" mysql --user=root --batch --skip-column-names -e 'SELECT VERSION()' | tr -d '[:space:]')
source_mysql_version=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1],encoding="utf-8"))["mysqlServerVersion"])' "$manifest")
[[ "$restore_mysql_version" == "$source_mysql_version" ]] || { printf 'Restored MySQL version differs from the recorded source; isolated data was retained.\n' >&2; exit 5; }

registry_sha=$(sha256sum "$repo_root/infra/local/migration-registry.json" | cut -d ' ' -f 1)
history_count=$(docker exec --env "MYSQL_PWD=$restore_password" "$target" mysql --user=root --batch --skip-column-names -e "SELECT COUNT(*) FROM mall4cloud_platform.morrow_schema_history" | tr -d '[:space:]')
[[ "$history_count" =~ ^[0-9]+$ ]] && (( history_count > 0 )) || { printf 'Migration history is absent; isolated data was retained for diagnosis.\n' >&2; exit 5; }

python3 - "$repo_root" "$manifest" "$registry_sha" > "$report_root/$target.expected-migrations.tsv" <<'PY'
import hashlib, json, pathlib, sys
root, manifest_path, registry_sha = sys.argv[1:]
manifest = json.loads(pathlib.Path(manifest_path).read_text(encoding="utf-8"))
registry_path = pathlib.Path(root) / "infra/local/migration-registry.json"
if hashlib.sha256(registry_path.read_bytes()).hexdigest() != registry_sha:
    raise SystemExit("Migration registry changed during restore.")
registry = json.loads(registry_path.read_text(encoding="utf-8"))
names = [entry["id"] for entry in registry["migrations"]] + [registry["historyMigration"]]
for name in names:
    digest = hashlib.sha256((pathlib.Path(root) / "database/migrations" / name).read_bytes()).hexdigest()
    print(f"{name}\t{digest}")
PY
while IFS=$'\t' read -r migration_id expected_hash; do
  actual_hash=$(docker exec --env "MYSQL_PWD=$restore_password" "$target" mysql --user=root --batch --skip-column-names -e \
    "SELECT checksum_sha256 FROM mall4cloud_platform.morrow_schema_history WHERE migration_id='$migration_id'" | tr -d '[:space:]')
  [[ "$actual_hash" == "$expected_hash" ]] || { printf 'Migration checksum mismatch or missing version: %s\n' "$migration_id" >&2; exit 5; }
done < "$report_root/$target.expected-migrations.tsv"
expected_history=$(wc -l < "$report_root/$target.expected-migrations.tsv" | tr -d '[:space:]')
[[ "$history_count" == "$expected_history" ]] || { printf 'Migration history count differs from the registered source version.\n' >&2; exit 5; }

critical_counts=$(docker exec --interactive --env "MYSQL_PWD=$restore_password" "$target" mysql --user=root --batch --skip-column-names < "$repo_root/infra/backup/critical-counts.sql" | tr -d '\r')
recovery_summaries=$(docker exec --interactive --env "MYSQL_PWD=$restore_password" "$target" mysql --user=root --batch --skip-column-names < "$repo_root/infra/backup/recovery-summaries.sql" | tr -d '\r')
coupon_tables=$(docker exec --interactive --env "MYSQL_PWD=$restore_password" "$target" mysql --user=root --batch --skip-column-names < "$repo_root/infra/backup/coupon-table-inventory.sql" | tr -d '\r')
critical_json=$(python3 - "$critical_counts" <<'PY'
import json, sys
rows = {}
for line in sys.argv[1].splitlines():
    name, count = line.split("\t", 1)
    if name in rows:
        raise SystemExit(f"Duplicate critical table: {name}")
    rows[name] = int(count)
print(json.dumps(rows, sort_keys=True))
PY
)
python3 - "$manifest" "$critical_json" "$recovery_summaries" "$coupon_tables" "$table_total" <<'PY'
import json, sys
manifest_path, critical_raw, summaries_raw, coupons_raw, table_count = sys.argv[1:]
manifest = json.load(open(manifest_path, encoding="utf-8"))
critical = json.loads(critical_raw)
if critical != manifest["criticalTableRows"]:
    raise SystemExit("Restored critical table counts differ from the source backup manifest.")
if summaries_raw.splitlines() != manifest["recoverySummaries"]:
    raise SystemExit("Restored business summaries differ from the source backup manifest.")
if [line for line in coupons_raw.splitlines() if line] != manifest["couponTablesDetected"]:
    raise SystemExit("Restored coupon-table inventory differs from the source backup manifest.")
if int(table_count) != manifest["baseTableCount"]:
    raise SystemExit("Restored base-table count differs from the source backup manifest.")
PY

python3 - "$report_root/$target.restore.json" "$target" "$volume" "$schema_count" "$history_count" "$critical_json" "$recovery_summaries" "$coupon_tables" "$restore_mysql_version" <<'PY'
import json, pathlib, sys
path, container, volume, schemas, history, tables, summaries, coupons, mysql_version = sys.argv[1:]
payload = {
    "status": "RESTORED_AND_VALIDATED",
    "container": container,
    "isolatedVolume": volume,
    "network": "none",
    "schemasRestored": int(schemas),
    "mysqlServerVersion": mysql_version,
    "migrationHistoryRows": int(history),
    "configurationArchive": "DECRYPTED_PATH_VALIDATED_AND_EXTRACTED_TO_SEPARATE_PROTECTED_DIRECTORY",
    "criticalTableRows": json.loads(tables),
    "businessSummaries": summaries.splitlines(),
    "couponTablesDetected": [line for line in coupons.splitlines() if line],
    "sourceManifestComparisons": "PASS_CRITICAL_COUNTS_SUMMARIES_COUPON_INVENTORY_TABLE_COUNT",
    "couponLedgerValidation": "LIMITED_NO_COUPON_TABLES_DETECTED" if not coupons.strip() else "TABLE_PRESENCE_RECORDED",
    "externalObjectsAndSecrets": "MinIO object bytes and age identity are excluded; protected configuration was restored separately and must be reviewed/retargeted before application checks"
}
pathlib.Path(path).write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
PY
chmod 600 "$report_root/$target.restore.json"
rm -f -- "$report_root/$target.expected-migrations.tsv"
restore_password=
printf 'Isolated database restore and table-level checks completed. Container and volume were retained; no application traffic was started.\n'
