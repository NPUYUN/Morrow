#!/usr/bin/env bash
set -Eeuo pipefail
umask 077

phase=preflight
stopped=0
completed=0
failure_reporting_enabled=0
publication_started=0
published=0
tmp_archive=
tmp_manifest=
tmp_config_archive=
backup_root=
compose_file=${MORROW_COMPOSE_FILE:?Set MORROW_COMPOSE_FILE to the deployment Compose file}
env_file=${MORROW_ENV_FILE:?Set MORROW_ENV_FILE to the external, permission-restricted environment file}
repo_root=${MORROW_REPO_ROOT:?Set MORROW_REPO_ROOT to the checked-out Morrow directory}
backup_root=${MORROW_BACKUP_DIR:?Set MORROW_BACKUP_DIR outside the repository}
config_root=${MORROW_BACKUP_CONFIG_ROOT:?Set MORROW_BACKUP_CONFIG_ROOT to the protected deployment config directory}
retention_days=${MORROW_BACKUP_RETENTION_DAYS:-7}
age_recipient=${MORROW_BACKUP_AGE_RECIPIENT:?Set a public age recipient; unencrypted backups are refused}
[[ "${MORROW_BACKUP_ACTION_CONFIRM:-}" == BACKUP_MORROW_DATABASES ]] || { printf 'Set MORROW_BACKUP_ACTION_CONFIRM=BACKUP_MORROW_DATABASES in the protected scheduler environment.\n' >&2; exit 2; }
seata_store_mode=${MORROW_SEATA_STORE_MODE:-db}
quiesce_timeout=${MORROW_BACKUP_QUIESCE_TIMEOUT_SECONDS:-600}
maintenance_lock=${MORROW_SCHEMA_MAINTENANCE_LOCK:-/run/lock/morrow-schema-maintenance.lock}
seata_drain_result=NOT_CHECKED
app_services=(nginx gateway leaf auth rbac multishop platform biz product search user order payment nacos)
schemas=(mall4cloud_auth mall4cloud_biz mall4cloud_leaf mall4cloud_multishop mall4cloud_nacos mall4cloud_order mall4cloud_payment mall4cloud_platform mall4cloud_product mall4cloud_rbac mall4cloud_seata mall4cloud_user)

write_failure_report() {
  (( failure_reporting_enabled )) || return 0
  local phase_name=$1 now report
  now=$(date -u +%Y%m%dT%H%M%S%NZ)
  report="$backup_root/morrow-db-failure-$now.json"
  python3 - "$report" "$phase_name" "$now" <<'PY'
import json, pathlib, sys
path, phase, now = sys.argv[1:]
pathlib.Path(path).write_text(json.dumps({
    "status": "FAILED",
    "phase": phase,
    "occurredAt": now,
    "details": "See systemd journal for the command exit status; credentials and raw database output are intentionally omitted."
}, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
PY
  chmod 600 "$report" 2>/dev/null || true
}

restore_application_services() {
  if (( stopped )); then
    phase=restart-applications
    docker compose --env-file "$env_file" -f "$compose_file" --profile app --profile middleware up -d --no-build --wait --wait-timeout 900 "${app_services[@]}" >/dev/null || return $?
    stopped=0
  fi
}

on_exit() {
  local status=$?
  trap - EXIT
  if (( stopped )); then
    if ! restore_application_services; then
      status=1
    fi
  fi
  if [[ -n "$tmp_archive" && -f "$tmp_archive" ]]; then rm -f -- "$tmp_archive"; fi
  if [[ -n "$tmp_manifest" && -f "$tmp_manifest" ]]; then rm -f -- "$tmp_manifest"; fi
  if [[ -n "$tmp_config_archive" && -f "$tmp_config_archive" ]]; then rm -f -- "$tmp_config_archive"; fi
  if (( status != 0 && publication_started && ! published )); then
    rm -f -- "${archive:-}" "${manifest:-}" "${config_archive:-}"
  fi
  if (( status != 0 )) && [[ -n "$backup_root" && -d "$backup_root" ]]; then write_failure_report "$phase"; fi
  if (( status == 0 && completed )); then printf 'Database backup succeeded; encrypted archive and manifest are in the protected backup directory.\n'; fi
  exit "$status"
}
trap on_exit EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

for tool in docker age gzip tar sha256sum python3 flock realpath stat; do
  command -v "$tool" >/dev/null 2>&1 || { printf 'Missing required command: %s\n' "$tool" >&2; exit 2; }
done
[[ -f "$env_file" && ! -L "$env_file" ]] || { printf 'External environment file is missing or is a symlink.\n' >&2; exit 2; }
[[ -f "$compose_file" && ! -L "$compose_file" ]] || { printf 'Compose file is missing or is a symlink.\n' >&2; exit 2; }
[[ -d "$repo_root" && ! -L "$repo_root" ]] || { printf 'Repository root is missing or is a symlink.\n' >&2; exit 2; }
[[ -d "$config_root" && ! -L "$config_root" ]] || { printf 'Protected configuration root is missing or is a symlink.\n' >&2; exit 2; }
repo_root=$(realpath -e -- "$repo_root")
config_root=$(realpath -e -- "$config_root")
compose_file=$(realpath -e -- "$compose_file")
env_file=$(realpath -e -- "$env_file")
case "$config_root/" in "$repo_root/"* ) printf 'Protected configuration root must be outside the repository.\n' >&2; exit 2;; esac
case "$compose_file" in "$config_root/"* ) ;; * ) printf 'Compose file must be inside the protected configuration root.\n' >&2; exit 2;; esac
case "$env_file" in "$config_root/"* ) ;; * ) printf 'Runtime environment file must be inside the protected configuration root.\n' >&2; exit 2;; esac
if find "$config_root" ! -type d ! -type f -print -quit | grep -q .; then printf 'Protected configuration tree contains a non-regular file; refusing an incomplete archive.\n' >&2; exit 2; fi
[[ "$retention_days" =~ ^[1-9][0-9]*$ ]] && (( retention_days == 7 )) || { printf 'The approved database retention is exactly 7 days.\n' >&2; exit 2; }
[[ "$seata_store_mode" == db || "$seata_store_mode" == file ]] || { printf 'MORROW_SEATA_STORE_MODE must be db or file.\n' >&2; exit 2; }
[[ "$quiesce_timeout" =~ ^[1-9][0-9]*$ ]] || { printf 'MORROW_BACKUP_QUIESCE_TIMEOUT_SECONDS must be a positive integer.\n' >&2; exit 2; }
[[ "$backup_root" = /* ]] || { printf 'MORROW_BACKUP_DIR must be an absolute path outside the repository.\n' >&2; exit 2; }
backup_root=$(python3 "$repo_root/infra/backup/backup_safety.py" backup-root "$repo_root" "$config_root" "$backup_root")
failure_reporting_enabled=1
[[ ! -L "$backup_root/.morrow-db-backup.lock" && ! -L "$maintenance_lock" ]] || { printf 'Maintenance lock must not be a symlink.\n' >&2; exit 2; }
exec 9>"$backup_root/.morrow-db-backup.lock"
flock -n 9 || { printf 'Another database backup is running.\n' >&2; exit 2; }
exec 8>"$maintenance_lock"
flock -n 8 || { printf 'A schema migration or maintenance operation is active.\n' >&2; exit 2; }

phase=compose-preflight
docker compose --env-file "$env_file" -f "$compose_file" --profile app config -q
running_services=$(docker compose --env-file "$env_file" -f "$compose_file" --profile app --profile middleware ps --services --status running)
for required_service in "${app_services[@]}"; do
  if ! grep -Fxq "$required_service" <<< "$running_services"; then
    printf 'Refusing backup because required application service is not already running: %s\n' "$required_service" >&2
    exit 3
  fi
done
phase=maintenance
# This deliberately causes a short, documented write outage. Nginx is stopped
# first; application processes then close in-flight work gracefully.
stopped=1
docker compose --env-file "$env_file" -f "$compose_file" --profile app --profile middleware stop --timeout 90 "${app_services[@]}" >/dev/null

phase=seata-drain
if [[ "$seata_store_mode" == db ]]; then
  deadline=$(( $(date +%s) + quiesce_timeout ))
  active_global=1
  active_branch=1
  while (( $(date +%s) < deadline )); do
    active_global=$(docker compose --env-file "$env_file" -f "$compose_file" exec -T mysql sh -ec \
      'export MYSQL_PWD="$MYSQL_ROOT_PASSWORD"; mysql -N -uroot -e "SELECT COUNT(*) FROM mall4cloud_seata.global_table"' | tr -d '\r[:space:]')
    active_branch=$(docker compose --env-file "$env_file" -f "$compose_file" exec -T mysql sh -ec \
      'export MYSQL_PWD="$MYSQL_ROOT_PASSWORD"; mysql -N -uroot -e "SELECT COUNT(*) FROM mall4cloud_seata.branch_table"' | tr -d '\r[:space:]')
    [[ "$active_global" =~ ^[0-9]+$ && "$active_branch" =~ ^[0-9]+$ ]] || { printf 'Could not read the Seata global and branch transaction counts.\n' >&2; exit 3; }
    (( active_global == 0 && active_branch == 0 )) && break
    sleep 5
  done
  (( active_global == 0 && active_branch == 0 )) || { printf 'Seata global or branch sessions remain; backup did not start.\n' >&2; exit 3; }
  seata_drain_result=DB_STORE_ZERO_GLOBAL_AND_BRANCH_ROWS
else
  [[ "${MORROW_SEATA_DRAIN_CONFIRMED:-}" == YES_AFTER_STOP ]] || {
    printf 'File-mode Seata cannot be counted from MySQL; confirm its persistent session store is drained after stopping applications.\n' >&2; exit 3;
  }
  seata_drain_result=FILE_STORE_OPERATOR_CONFIRMED
fi

phase=snapshot
stamp=$(date -u +%Y%m%dT%H%M%SZ)
archive="$backup_root/morrow-db-$stamp.sql.gz.age"
manifest="$backup_root/morrow-db-$stamp.manifest.json"
config_archive="$backup_root/morrow-config-$stamp.tar.gz.age"
tmp_archive="$archive.part"
tmp_manifest="$manifest.part"
tmp_config_archive="$config_archive.part"
[[ ! -e "$archive" && ! -e "$manifest" && ! -e "$tmp_archive" && ! -e "$tmp_manifest" && ! -e "$config_archive" && ! -e "$tmp_config_archive" ]] || { printf 'Backup timestamp collision; refusing to overwrite an existing artifact.\n' >&2; exit 4; }
docker compose --env-file "$env_file" -f "$compose_file" exec -T mysql sh -ec \
  'export MYSQL_PWD="$MYSQL_ROOT_PASSWORD"; exec mysqldump -uroot --single-transaction --quick --skip-lock-tables --routines --triggers --events --hex-blob --set-gtid-purged=OFF --default-character-set=utf8mb4 --databases mall4cloud_auth mall4cloud_biz mall4cloud_leaf mall4cloud_multishop mall4cloud_nacos mall4cloud_order mall4cloud_payment mall4cloud_platform mall4cloud_product mall4cloud_rbac mall4cloud_seata mall4cloud_user' \
  | gzip -c \
  | age -r "$age_recipient" -o "$tmp_archive"
chmod 600 "$tmp_archive"
tar -C "$(dirname "$config_root")" -czf - "$(basename "$config_root")" \
  | age -r "$age_recipient" -o "$tmp_config_archive"
chmod 600 "$tmp_config_archive"

phase=snapshot-metadata
table_total=$(docker compose --env-file "$env_file" -f "$compose_file" exec -T mysql sh -ec \
  'export MYSQL_PWD="$MYSQL_ROOT_PASSWORD"; mysql -N -uroot -e "SELECT COUNT(*) FROM information_schema.tables WHERE table_type=0x42415345205441424c45 AND table_schema LIKE 0x6d616c6c34636c6f75645f25"' | tr -d '[:space:]')
[[ "$table_total" =~ ^[0-9]+$ ]] && (( table_total > 0 )) || { printf 'Database table inventory is empty or unreadable.\n' >&2; exit 4; }
critical_counts=$(docker compose --env-file "$env_file" -f "$compose_file" exec -T mysql sh -ec \
  'export MYSQL_PWD="$MYSQL_ROOT_PASSWORD"; exec mysql -N -B -uroot' < "$repo_root/infra/backup/critical-counts.sql" | tr -d '\r')
recovery_summaries=$(docker compose --env-file "$env_file" -f "$compose_file" exec -T mysql sh -ec \
  'export MYSQL_PWD="$MYSQL_ROOT_PASSWORD"; exec mysql -N -B -uroot' < "$repo_root/infra/backup/recovery-summaries.sql" | tr -d '\r')
coupon_tables=$(docker compose --env-file "$env_file" -f "$compose_file" exec -T mysql sh -ec \
  'export MYSQL_PWD="$MYSQL_ROOT_PASSWORD"; exec mysql -N -B -uroot' < "$repo_root/infra/backup/coupon-table-inventory.sql" | tr -d '\r')
source_commit=uncommitted
if [[ -z "$(git -C "$repo_root" status --porcelain --untracked-files=all 2>/dev/null)" ]]; then
  source_commit=$(git -C "$repo_root" rev-parse HEAD 2>/dev/null || printf 'unavailable')
fi
registry_sha=$(sha256sum "$repo_root/infra/local/migration-registry.json" | cut -d ' ' -f 1)
archive_sha=$(sha256sum "$tmp_archive" | cut -d ' ' -f 1)
archive_bytes=$(stat -c '%s' "$tmp_archive")
config_archive_sha=$(sha256sum "$tmp_config_archive" | cut -d ' ' -f 1)
config_archive_bytes=$(stat -c '%s' "$tmp_config_archive")
critical_sql_sha=$(sha256sum "$repo_root/infra/backup/critical-counts.sql" | cut -d ' ' -f 1)
summary_sql_sha=$(sha256sum "$repo_root/infra/backup/recovery-summaries.sql" | cut -d ' ' -f 1)
coupon_sql_sha=$(sha256sum "$repo_root/infra/backup/coupon-table-inventory.sql" | cut -d ' ' -f 1)
mysql_version=$(docker compose --env-file "$env_file" -f "$compose_file" exec -T mysql sh -ec \
  'export MYSQL_PWD="$MYSQL_ROOT_PASSWORD"; mysql -N -uroot -e "SELECT VERSION()"' | tr -d '[:space:]')
python3 - "$tmp_manifest" "$stamp" "$source_commit" "$registry_sha" "$archive_sha" "$archive_bytes" "$table_total" "$seata_drain_result" "$critical_counts" "$recovery_summaries" "$coupon_tables" "$critical_sql_sha" "$summary_sql_sha" "$coupon_sql_sha" "$mysql_version" "$config_archive_sha" "$config_archive_bytes" <<'PY'
import json, pathlib, sys
path, stamp, commit, registry, archive, size, tables, seata, critical, summaries, coupons, critical_sql, summary_sql, coupon_sql, mysql_version, config_archive, config_size = sys.argv[1:]
critical_counts = {}
for line in critical.splitlines():
    name, count = line.split("\t", 1)
    critical_counts[name] = int(count)
if len(critical_counts) != len(critical.splitlines()):
    raise SystemExit("Critical table count output contains duplicate keys.")
payload = {
    "formatVersion": 1,
    "status": "COMPLETE",
    "createdAt": stamp,
    "sourceCommit": commit,
    "migrationRegistrySha256": registry,
    "encryptedArchive": {"sha256": archive, "bytes": int(size), "cipher": "age", "compression": "gzip"},
    "encryptedConfigurationArchive": {"sha256": config_archive, "bytes": int(config_size), "cipher": "age", "compression": "gzip+tar", "sourceRoot": "external protected deployment configuration directory"},
    "mysqlServerVersion": mysql_version,
    "schemas": ["mall4cloud_auth", "mall4cloud_biz", "mall4cloud_leaf", "mall4cloud_multishop", "mall4cloud_nacos", "mall4cloud_order", "mall4cloud_payment", "mall4cloud_platform", "mall4cloud_product", "mall4cloud_rbac", "mall4cloud_seata", "mall4cloud_user"],
    "baseTableCount": int(tables),
    "criticalTableRows": critical_counts,
    "recoverySummaries": summaries.splitlines(),
    "couponTablesDetected": [line for line in coupons.splitlines() if line],
    "validationSqlSha256": {"criticalCounts": critical_sql, "recoverySummaries": summary_sql, "couponInventory": coupon_sql},
    "consistency": {"ddlFrozen": True, "applicationsStopped": True, "seataDrainEvidence": seata, "pendingOrdersRefundsAndOutbox": "Captured as-is; reconcile against provider and outbox before reopening after restore."},
    "excluded": ["MinIO object bytes", "age identity used to decrypt the archives"]
}
pathlib.Path(path).write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
PY
chmod 600 "$tmp_manifest"
publication_started=1
mv -- "$tmp_config_archive" "$config_archive"
mv -- "$tmp_archive" "$archive"
mv -- "$tmp_manifest" "$manifest"
tmp_archive=
tmp_manifest=
tmp_config_archive=
published=1

phase=application-restart
restore_application_services

phase=retention
python3 "$repo_root/infra/backup/backup_safety.py" prune "$backup_root" "$archive" "$retention_days"

completed=1
phase=complete
