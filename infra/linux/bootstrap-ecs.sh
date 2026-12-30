#!/usr/bin/env bash
# Run as root on a dedicated Ubuntu 22.04 x86_64 test instance.
set -Eeuo pipefail
umask 077
export DEBIAN_FRONTEND=noninteractive PYTHONDONTWRITEBYTECODE=1 LANG=C.UTF-8
export POWERSHELL_TELEMETRY_OPTOUT=1 PIP_DISABLE_PIP_VERSION_CHECK=1
unset DOCKER_CONTEXT DOCKER_HOST COMPOSE_FILE COMPOSE_PROJECT_NAME
kit=$(cd "$(dirname "$0")" && pwd -P)
cd "$kit"
mode=${1:-deploy}
die() { echo "$1" >&2; exit 1; }
record_exit() {
  code=$?
  if [[ $mode == deploy ]]; then
    printf 'bootstrap_exit=%s\n' "$code" > /root/morrow-ecs.exit
  fi
}
[[ $(id -u) == 0 && $(uname -m) == x86_64 ]] || die 'Requires Ubuntu amd64 root'
. /etc/os-release
[[ $ID == ubuntu && $VERSION_ID == 22.04 ]] || die 'Expected Ubuntu 22.04'
case "$mode" in
  rehearse) [[ -e /.dockerenv && ! -e /var/run/docker.sock ]] || die 'Use a disposable isolated container';;
  deploy) [[ ! -e /.dockerenv && -d /run/systemd/system ]] || die 'Expected an independent systemd host';;
  *) die 'Invalid mode';;
esac
exec 9>/run/morrow-ecs.lock
flock -n 9 || die 'Another deployment is running'
if [[ $mode == deploy ]]; then
  echo 'bootstrap_exit=running' > /root/morrow-ecs.exit
  trap record_exit EXIT
fi
sha256sum --check --strict --quiet SHA256SUMS
release=$(cat RELEASE)
[[ $release =~ ^[0-9a-f]{7,40}-[0-9a-f]{12}$ ]] || die 'Invalid release name'
base=/opt/morrow
conf=/etc/morrow
runtime=/srv/morrow/runtime
root=$base/releases/$release
support=$base/support/$release
project=morrow-ecs-test
export PATH="$base/venv/bin:$PATH"
if [[ -e $conf/ecs-release ]]; then
  [[ $(cat "$conf/ecs-release") == "$release" ]] || die 'Different release found. Use the upgrade workflow.'
else
  [[ ! -e $conf && ! -e $runtime && ! -e $base ]] || die 'Unmanaged Morrow installation present'
  if [[ $mode == deploy ]]; then
    [[ ! -e /var/lib/docker && ! -e /var/lib/containerd ]] || die 'Existing Docker data, inspect first'
    [[ $(df -Pm /opt | awk 'END{print $4}') -ge 30000 ]] || die 'Need at least 30 GiB free'
    [[ $(awk '/^MemTotal:/{print $2}' /proc/meminfo) -gt 16000000 ]] || die 'Check memory capacity'
    [[ -z $(ss -H -lnt | awk '$4 ~ /:(518[012]|8000|900[01]|9200|910[01234568]|911[234]|13306|6379|8848|984[89]|3310|9876|10909|10911|10912|11111|7091|8091)$/') ]] || die 'A required port is busy'
  fi
  install -d -m 700 "$conf"
  echo "$release" > "$conf/ecs-release"
fi
install -d -m 700 "$base" "$base/releases" "$base/support" "$runtime" "$support"
stage() { echo "$1" | tee "$conf/ecs-stage"; }
trap 'echo "Failure at line $LINENO during $(cat "$conf/ecs-stage")" >&2' ERR
stage unpack
if [[ ! -f $support/.unpacked ]]; then
  tar -xf support.tar -C "$support" --no-same-owner --same-permissions
  touch "$support/.unpacked"
fi
if [[ ! -d $root ]]; then
  mkdir -p "$root.pending"
  tar -xf release.tar -C "$root.pending" --no-same-owner --same-permissions
  # The parent stays private. Non-root workers need traversal inside each bind mount.
  find "$root.pending" -type d -exec chmod 0755 {} +
  mv "$root.pending" "$root"
fi
cd "$support"
if [[ ! -e $conf/dependencies-ready ]]; then
  stage dependencies
  mkdir -p "$support/empty-lists/partial"
  # Skip any newer system package. Do not remove or downgrade OS packages.
  debs=()
  for file in "$support"/*.deb "$support"/apt/*.deb; do
    pkg=$(dpkg-deb --field "$file" Package)
    installed=$(dpkg-query -W -f='${Version}' "$pkg" 2>/dev/null || true)
    if [[ -n $installed ]] && dpkg --compare-versions "$installed" gt "$(dpkg-deb --field "$file" Version)"; then continue; fi
    debs+=("$file")
  done
  apt-get -o DPkg::Lock::Timeout=180 -o Dir::State::lists="$support/empty-lists" install -y --no-remove --no-install-recommends "${debs[@]}"
  python3 -m venv "$base/venv"
  python -m pip install --no-index --find-links="$support/wheels" -r "$root/infra/local/requirements.txt"
  python -c 'import bcrypt,cryptography'
  pwsh --version
  docker compose version
  touch "$conf/dependencies-ready"
fi
cd "$root"
stage verify
python infra/linux/manage.py verify
java_tag=$(python infra/linux/ecs_runtime.py image-tag)
export MORROW_PREBUILT_JAVA_ID
MORROW_PREBUILT_JAVA_ID=$(cat "$support/java.id")
[[ $MORROW_PREBUILT_JAVA_ID =~ ^sha256:[0-9a-f]{64}$ ]] || die 'Unrecognized image'
if [[ $mode == deploy ]]; then
  stage engine
  if (( $(sysctl -n vm.max_map_count) < 262144 )); then
    printf 'vm.max_map_count=262144\n' > /etc/sysctl.d/90-morrow-ecs.conf
    sysctl -p /etc/sysctl.d/90-morrow-ecs.conf
  fi
  systemctl enable --now docker
  docker info >/dev/null
  if [[ ! -e $conf/images-ready ]]; then
    docker load --input "$kit/middleware.tar"
    docker load --input "$kit/java.tar"
    touch "$conf/images-ready"
  fi
  while read -r digest name; do
    [[ "$(docker image inspect "$name" --format '{{.Id}}')" == "$digest" ]] || die "Unexpected image ID for $name"
  done < "$support/images.lock"
  docker tag "$(cat "$support/java.name")" "$java_tag"
  # A bridge address avoids exposing RocketMQ to the VPC or the EIP.
  bridge=$(docker network inspect bridge -f '{{(index .IPAM.Config 0).Gateway}}')
else
  bridge=172.17.0.1
fi
stage configure
envfile=$conf/runtime.env
python infra/linux/ecs_runtime.py configure --bridge "$bridge"
args=(--env "$envfile" --runtime "$runtime")
compose=(docker compose --env-file "$envfile" -p "$project" -f infra/local/docker-compose.yml)
export MORROW_RUNTIME_ROOT="$runtime" MORROW_DEPLOYMENT_RUNTIME_ROOT="$runtime" MORROW_ENV_FILE="$envfile" MORROW_RELEASE_ROOT="$root"
export MORROW_ROCKETMQ_BIND_IP="$bridge" MORROW_SEATA_ADVERTISED_IP=127.0.0.1 MORROW_ROCKETMQ_CONFIG="$runtime/rocketmq/broker.conf" MORROW_JAVA_IMAGE="$java_tag"
export MORROW_COMPOSE_PROJECT="$project"
full=("${compose[@]}" -f infra/linux/apps.compose.yml --profile app)
"${full[@]}" config --quiet
[[ $("${full[@]}" config --services | wc -l) == 23 ]] || die 'Missing services'
if [[ $mode == rehearse ]]; then
  stage rehearsal
  pwsh -NoProfile -File infra/local/scripts/prepare.ps1
  python infra/linux/ecs_runtime.py configure --bridge "$bridge"
  python -c 'import sys; sys.path.insert(0,"infra/linux"); import demo_cloud as d; cfg=d.read_settings(d.Path("/etc/morrow/runtime.env")); d.render(cfg,d.fixtures(cfg),"http://127.0.0.1:19000/mall4cloud/test.jpg"); print("Synthetic profile rendered")'
  test -s "$runtime/mysql-init/90-private-nacos.sql"
  test "$(stat -c %a "$envfile")" = 600
  test "$(stat -c %a "$runtime")" = 700
  test "$(stat -c %a frontend/morrow-consumer/dist/assets)" = 755
  test "$(stat -c %a backend/mall4cloud-order/target/mall4cloud-order.jar)" = 644
  for sql in database/migrations/*.sql; do cmp "$sql" "$runtime/mysql-seed/migrations/$(basename "$sql")"; done
  stage OFFLINE_PASS
  exit 0
fi
while read -r image; do docker image inspect "$image" >/dev/null; done < <("${full[@]}" config --images)
if [[ ! -e $conf/initialized ]]; then
  stage signatures
  "${compose[@]}" run -T --rm --no-deps --pull never --user 0:0 --entrypoint sh \
    -v "$support/signatures:/seed:ro" clamav -ec '
    cd /var/lib/clamav
    if [ ! -s main.cvd ] && [ ! -s main.cld ]; then
      for db in bytecode.cvd daily.cld main.cvd; do
        cp -n "/seed/$db" "$db"
        chown clamav:clamav "$db"
        chmod 0644 "$db"
      done
    fi'
  stage initialize
  python infra/linux/manage.py init "${args[@]}"
  sed -i -e 's|127.0.0.1:518|127.0.0.1:1518|g' "$conf/LOCAL-ACCESS.md"
  chmod 600 "$conf/LOCAL-ACCESS.md"
  touch "$conf/initialized"
fi
stage start
python infra/linux/manage.py start "${args[@]}"
python infra/linux/ecs_runtime.py check
stage catalog
python infra/linux/demo_cloud.py "${args[@]}" | tee "$runtime/catalog.json"
stage smoke
python infra/linux/smoke_cloud.py --concurrency 2 --requests 12 | tee "$runtime/smoke.json"
stage quote
python infra/linux/ecs_runtime.py quote | tee "$runtime/quote.json"
stage PASS
