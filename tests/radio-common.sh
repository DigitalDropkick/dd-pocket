#!/usr/bin/env bash
# Run from any directory: bash tests/radio-common.sh
# No root, network calls, or physical radio changes.
set -euo pipefail
here=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
helper="$here/../scripts/dd-pocket-radio-common"
bash -n "$helper"
source "$helper"

export HOME
HOME=$(mktemp -d)
trap 'rm -rf -- "$HOME"' EXIT
sleep() { :; }
iw() { :; }
mock_mode=0
mock_fail_mode=0
mock_ready=1
dd_root() {
    case "$1" in
        'cat /sys/module/wlan/parameters/con_mode') echo "$mock_mode" ;;
        'ip link set wlan0 down') : ;;
        'echo 0 > /sys/module/wlan/parameters/con_mode')
            if (( mock_fail_mode )); then return 1; fi
            mock_mode=0 ;;
        *'svc wifi enable') : ;;
        *'cmd wifi status') echo "Wifi is enabled" ;;
        'iw dev wlan0 link')
            if (( mock_ready )); then echo 'Connected to 02:00:00:00:00:01 (on wlan0)'; else echo 'Not connected.'; fi ;;
        'iw dev wlan0 info')
            echo 'type managed'
            echo 'txpower 0.00 dBm'
            if (( mock_ready )); then echo 'ssid MockLab'; fi ;;
        'ip -o addr show dev wlan0 scope global')
            if (( mock_ready )); then echo '3: wlan0 inet 192.0.2.2/24 scope global wlan0'; fi ;;
        *) echo "Unexpected mock request: $1" >&2; return 1 ;;
    esac
}

dd_lock
# Close the inherited descriptor in the competing process, then attempt a new lock.
if (exec 9>&-; dd_lock); then
    echo "FAIL: competing lock acquired" >&2
    exit 1
fi
exec 9>&-
(dd_lock)
echo "PASS: exclusive lock and release"

mock_mode=4
dd_restore
[[ "$mock_mode" == 0 ]]
echo "PASS: monitor to managed restoration"

mock_mode=4
mock_fail_mode=1
if dd_restore; then echo "FAIL: mode write error accepted" >&2; exit 1; fi
mock_fail_mode=0
mock_mode=0
echo "PASS: restoration write failure"

mock_ready=0
if dd_restore; then echo "FAIL: unassociated interface accepted" >&2; exit 1; fi
mkdir -p "$HOME/fifth"
if dd_restore "$HOME/fifth"; then exit 1; fi
python3 - "$HOME/fifth/recovery.json" <<'PY'
import json, sys
doc=json.load(open(sys.argv[1]))
assert [doc[k] for k in ('outcome','driver','android_wifi','association','global_ip','internet')] == [
    'unverified','verified','verified','unverified','unverified','not_tested']
assert doc['tx_power_dbm'] == 0 and len(doc['polls']) == 15
assert '02:00:' not in str(doc) and 'MockLab' not in str(doc)
PY
if [[ -n "${DD_TEST_RECEIPT:-}" ]]; then cp -- "$HOME/fifth/recovery.json" "$DD_TEST_RECEIPT"; fi
# A new native pass must fail before an enable request or radio change.
dd_root_original=$(declare -f dd_root)
eval "${dd_root_original/dd_root/dd_mock_read}"
dd_root() {
    case "$1" in *'svc wifi enable'*|*'ip link set'*) echo mutation >> "$HOME/unexpected"; return 1 ;; esac
    dd_mock_read "$@"
}
if (dd_begin require-managed); then exit 1; fi
[[ ! -e "$HOME/unexpected" ]]
eval "$dd_root_original"
mock_ready=1
echo "PASS: fifth-survey reproduction, bounded polls, zero reported transmit power, redacted stages"

set +e
(dd_restore() { return 0; }; trap dd_cleanup EXIT; exit 7)
rc=$?
[[ "$rc" == 7 ]] || exit 1
(dd_restore() { return 1; }; trap dd_cleanup EXIT; exit 0)
rc=$?
[[ "$rc" == 1 ]] || exit 1
set -e
echo "PASS: cleanup exit status"

echo "All radio-common mock tests passed."
