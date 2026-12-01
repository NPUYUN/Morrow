#!/bin/sh
set -eu

sample="$(mktemp)"
result="$(mktemp)"
trap 'rm -f "$sample" "$result"' EXIT HUP INT TERM

# VERSION includes the loaded signature database number (version/date). A listening
# daemon without a database is not healthy even if a built-in pattern happens to match.
version="$(printf 'nVERSION\n' | nc -w 3 127.0.0.1 3310 2>/dev/null || true)"
if ! printf '%s' "$version" | grep -Eq 'ClamAV [^/]+/[1-9][0-9]*/'; then
    echo 'ClamD has not loaded a non-empty signature database.' >&2
    exit 1
fi

# EICAR is a harmless anti-malware test pattern, not live malware.
printf '%s' 'X5O!P%@AP[4\PZX54(P^)7CC)7}$EICAR-STANDARD-ANTIVIRUS-TEST-FILE!$H+H*' > "$sample"

set +e
clamdscan --config-file=/etc/clamav/clamdscan.conf --stream --no-summary "$sample" > "$result" 2>&1
scan_status=$?
set -e

# clamdscan exits 1 only for a detected file. Requiring the expected signature proves
# both that the daemon is serving scans and that its signature database is loaded.
if [ "$scan_status" -ne 1 ] || ! grep -Eiq 'Eicar.*FOUND' "$result"; then
    cat "$result" >&2
    exit 1
fi
