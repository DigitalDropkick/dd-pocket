#!/usr/bin/env bash
# Real survey, recovery, reporting and import code; mock only the handset boundary.
set -euo pipefail
repo=$(cd -- "$(dirname "$0")/.." && pwd)
tmp=$(mktemp -d)
trap 'rm -r -- "$tmp"' EXIT
export HOME="$tmp/home" PATH="$tmp/bin:$PATH" DD_FIXTURE="$tmp"
mkdir -p "$HOME" "$tmp/bin"
cp "$repo/scripts/monscan" "$repo/scripts/dd-pocket-radio-common" "$tmp/bin"
for tool in monreport moninventory; do
    printf '#!/bin/bash\nexec bash "%s/scripts/%s" "$@"\n' "$repo" "$tool" > "$tmp/bin/$tool"
done
for tool in iw tcpdump; do printf '#!/bin/sh\nexit 99\n' > "$tmp/bin/$tool"; done
chmod +x "$tmp/bin/"*
cat >> "$tmp/bin/dd-pocket-radio-common" <<'MOCK'
# Detached guard lifecycle and bound peer are tested separately in monitor-guard.sh.
dd_check_recovery_path(){ :; }
dd_guard_arm(){ :; }
sleep(){ :; }
dd_root(){
    local mode freq
    mode=$(cat "$DD_FIXTURE/mode")
    case "$1" in
        'cat /sys/module/wlan/parameters/con_mode') echo "$mode" ;;
        *'svc wifi disable') echo disabled > "$DD_FIXTURE/android"; touch "$DD_FIXTURE/surveyed" ;;
        *'svc wifi enable') echo enabled > "$DD_FIXTURE/android"; echo enable >> "$DD_FIXTURE/enables" ;;
        *'cmd wifi status') echo "Wifi is $(cat "$DD_FIXTURE/android")" ;;
        'ip link set wlan0 '* ) : ;;
        'echo 4 > '*) echo 4 > "$DD_FIXTURE/mode" ;;
        'echo 0 > '*) echo 0 > "$DD_FIXTURE/mode" ;;
        *'dev wlan0 info') if [[ "$mode" == 4 ]]; then echo 'type monitor'; else echo 'type managed'; fi; echo 'txpower 0.00 dBm' ;;
        *'dev wlan0 link')
            if [[ -f "$DD_FIXTURE/surveyed" && "$DD_RESULT" == lost ]]; then echo 'Not connected.'
            else echo 'Connected to 02:00:00:00:00:01 (on wlan0)'; fi ;;
        'ip -o addr show dev wlan0 scope global')
            if [[ ! -f "$DD_FIXTURE/surveyed" || "$DD_RESULT" == ok ]]; then echo '3: wlan0 inet 192.0.2.2/24 scope global wlan0'
            elif [[ "$DD_RESULT" == tentative ]]; then echo '3: wlan0 inet6 2001:db8::1/64 scope global tentative'; fi ;;
        *'dev wlan0 set freq '*) echo "${1##* }" > "$DD_FIXTURE/frequency" ;;
        *'type mgt subtype beacon'*)
            freq=$(cat "$DD_FIXTURE/frequency")
            echo "12:00:00 $freq MHz -47dBm signal BSSID:02:00:00:00:00:01 Beacon (Fixture) ESS"
            return 124 ;;
        *) echo "Unexpected hardware query" >&2; return 1 ;;
    esac
}
MOCK
for DD_RESULT in lost tentative ok; do
    export DD_RESULT
    rm -f -- "$tmp/surveyed" "$tmp/enables"
    echo 0 > "$tmp/mode"; echo enabled > "$tmp/android"
    if bash "$tmp/bin/monscan" --authorized --site fixture > "$tmp/console" 2>&1; then rc=0; else rc=$?; fi
    survey=$(sed -n 's/^Survey directory: //p' "$tmp/console")
    python3 - "$survey" "$rc" <<'PY'
import json,os,sys
from pathlib import Path
survey=Path(sys.argv[1]); case=os.environ["DD_RESULT"]
health=json.loads((survey/"recovery.json").read_text())
assert health==json.loads((Path.home()/"DD-Pocket-Reports/instrument-health.json").read_text())
data=json.loads((survey/"inventory.json").read_text())
assert len(data["coverage"])==sum(e["valid_beacons"] for e in data["coverage"])==12
assert health["driver"]==health["android_wifi"]=="verified" and health["tx_power_dbm"]==0
assert health["internet"]=="not_tested" and health["enable_request"]=="accepted"
assert health["driver_mode"]==0 and health["interface_type"]=="managed"
assert health["association"]==("unverified" if case=="lost" else "verified")
assert health["global_ip"]==("verified" if case=="ok" else "unverified")
assert len(health["polls"])==(1 if case=="ok" else 15)
assert (case=="ok")== (sys.argv[2]=="0")== (Path.home()/".local/share/dd-pocket/inventory.sqlite3").exists()
assert (Path(os.environ["DD_FIXTURE"])/"enables").read_text()=="enable\n"
PY
    if [[ "$DD_RESULT" != ok ]]; then
        if bash "$repo/scripts/moninventory" import fixture "$survey" > "$tmp/refused" 2>&1; then exit 1; fi
        grep -q 'Recovery unverified' "$tmp/refused"
    fi
done
echo "PASS: complete listening with failed association, tentative IP and recovered control; partial reports retained and import gated"
