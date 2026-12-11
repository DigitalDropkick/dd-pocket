#!/usr/bin/env bash
# Real survey, recovery, reporting and import code; mock only the handset boundary.
set -euo pipefail
repo=$(cd -- "$(dirname "$0")/.." && pwd)
tmp=$(mktemp -d)
trap 'rm -r -- "$tmp"' EXIT
export DD_BEACON_FIXTURE="$repo/tests/e2e/beacon_fixture.py"
export HOME="$tmp/home" PATH="$tmp/bin:$PATH" DD_FIXTURE="$tmp"
mkdir -p "$HOME" "$tmp/bin"
cp "$repo/scripts/monscan" "$repo/scripts/dd-pocket-radio-common" "$repo/scripts/wifiup" "$tmp/bin"
for tool in monreport moninventory; do
    printf '#!/bin/bash\nexec bash "%s/scripts/%s" "$@"\n' "$repo" "$tool" > "$tmp/bin/$tool"
done
for tool in iw tcpdump; do printf '#!/bin/sh\nexit 99\n' > "$tmp/bin/$tool"; done
chmod +x "$tmp/bin/"*
cat > "$tmp/hardware-fixture" <<'MOCK'
# The watcher runs the same mock hardware as its collector.
dd_check_recovery_path(){ [[ ${DD_TEST_HANDSET:-0} == 0 ]] || { echo unexpected >> "$DD_FIXTURE/peer-probes"; return 1; }; }
sleep(){ if [[ "$1" == 0.1 || ${BASH_SOURCE[0]} == "$0" ]]; then command sleep "$@"; fi; }
dd_root_capture(){ dd_root "$@"; }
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
            if [[ "$DD_RESULT" == noap || ( -f "$DD_FIXTURE/surveyed" && "$DD_RESULT" == lost ) ]]; then echo 'Not connected.'
            else echo 'Connected to 02:00:00:00:00:01 (on wlan0)'; fi ;;
        'ip -o addr show dev wlan0 scope global')
            if [[ "$DD_RESULT" == noap || "$DD_RESULT" == assoc ]]; then :
            elif [[ ! -f "$DD_FIXTURE/surveyed" || "$DD_RESULT" == ok || "$DD_RESULT" == interrupt ]]; then echo '3: wlan0 inet 192.0.2.2/24 scope global wlan0'
            elif [[ "$DD_RESULT" == tentative ]]; then echo '3: wlan0 inet6 2001:db8::1/64 scope global tentative'; fi ;;
        *'dev wlan0 set freq '*) echo "${1##* }" > "$DD_FIXTURE/frequency" ;;
        *'type mgt subtype beacon'*)
            freq=$(cat "$DD_FIXTURE/frequency")
            python3 "$DD_BEACON_FIXTURE" "$freq"
            if [[ "$DD_RESULT" == interrupt ]]; then : > "$DD_FIXTURE/dwelling"; command sleep 0.3; fi
            return 124 ;;
        *) echo "Unexpected hardware query" >&2; return 1 ;;
    esac
}
MOCK
sed -i '/^if \[\[ "\${BASH_SOURCE\[0\]}" == "\$0" \]\]; then/i source "$DD_FIXTURE/hardware-fixture"' "$tmp/bin/dd-pocket-radio-common"
for DD_RESULT in lost tentative ok; do
    export DD_RESULT
    # Simulate an operator resolving the previous failed receipt before the next isolated case.
    rm -f -- "$tmp/surveyed" "$tmp/enables" "$HOME/.local/state/dd-pocket/active-guard"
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
export DD_TEST_HANDSET=1
for DD_RESULT in ok noap assoc lost; do
    export DD_RESULT
    rm -f -- "$tmp/surveyed" "$tmp/enables"
    echo 0 > "$tmp/mode"; echo enabled > "$tmp/android"
    if bash "$tmp/bin/monscan" --authorized --handset-beacons --profile quick --site fixture > "$tmp/console" 2>&1; then rc=0; else rc=$?; fi
    survey=$(sed -n 's/^Survey directory: //p' "$tmp/console")
    python3 - "$survey" "$DD_RESULT" "$rc" <<'PY'
import json,sys
from pathlib import Path
p=Path(sys.argv[1]); case=sys.argv[2]; receipt=json.loads((p/'recovery.json').read_text())
target={'ok':'connected','noap':'managed','assoc':'associated','lost':'connected'}[case]
assert receipt['recovery_target']==target and receipt['internet']=='not_tested'
assert (receipt['outcome']=='verified')==(case!='lost')==(sys.argv[3]=='0')
assert receipt['association']==('unverified' if case in ('noap','lost') else 'verified')
assert receipt['global_ip']==('verified' if case=='ok' else 'unverified')
assert len(json.loads((p/'inventory.json').read_text())['coverage'])==2
PY
    if [[ "$DD_RESULT" != lost ]]; then grep -q 'Survey ID:' "$tmp/console"; fi
done
[[ -f "$HOME/.local/state/dd-pocket/active-guard" && ! -e "$tmp/peer-probes" ]]
rm -- "$HOME/.local/state/dd-pocket/active-guard"
# Exercise the real custom scheduler and independent guard with accelerated RF timing.
cp "$repo/scripts/dd_beacon_dwell.py" "$repo/scripts/dd_beacon.py" "$repo/scripts/dd_wifi_frames.py" "$tmp/bin/"
mv "$tmp/bin/dd_beacon_dwell.py" "$tmp/bin/measured-dwell.py"
cat > "$tmp/bin/dd_beacon_dwell.py" <<'PYDWELL'
import json, os, subprocess, sys
from pathlib import Path
if sys.argv[1] == "plan":
    sys.exit(subprocess.call([sys.executable, str(Path(__file__).with_name("measured-dwell.py")), *sys.argv[1:]]))
folder, freq, seconds = Path(sys.argv[2]), int(sys.argv[3]), int(sys.argv[4])
assert seconds == 180
state_dir = Path.home()/".local/state/dd-pocket"
guard = (state_dir/"active-guard").read_text().strip()
assert (state_dir/guard/"dwell-deadline").read_text().strip()=="2460"
(folder/f"{freq}.log").write_text(f"1700000000.123 {freq} MHz -47dBm signal BSSID:02:00:00:00:00:01 Beacon (Fixture) ESS\n")
(folder/f"{freq}.dwell.json").write_text(json.dumps(dict(frequency_mhz=freq,state="complete",requested_seconds=seconds,listening_ms=180000)))
PYDWELL
export DD_RESULT=ok
rm -f -- "$tmp/surveyed"
echo 0 > "$tmp/mode"; echo enabled > "$tmp/android"
bash "$tmp/bin/monscan" --authorized --handset-beacons --profile custom-180-180-180-180-180-180-180-180-180-180-180-180 --site fixture > "$tmp/custom-console" 2>&1
survey=$(sed -n 's/^Survey directory: //p' "$tmp/custom-console")
python3 - "$survey" <<'PYCOVER'
import json,sys
from pathlib import Path
p=Path(sys.argv[1]); rows=json.loads((p/'inventory.json').read_text())['coverage']
assert len(rows)==12 and sum(r['valid_beacons'] for r in rows)==12
assert sum(r['listening_ms'] for r in rows)==2160000
assert all(r['dwell_state']=='complete' and r['requested_seconds']==180 for r in rows)
assert json.loads((p/'recovery.json').read_text())['outcome']=='verified'
PYCOVER
[[ ! -e "$tmp/peer-probes" && ! -e "$HOME/.local/state/dd-pocket/active-guard" ]]
export DD_RESULT=interrupt
for sig in TERM KILL; do
    rm -f -- "$tmp/dwelling" "$tmp/surveyed" "$tmp/enables"
    echo 0 > "$tmp/mode"; echo enabled > "$tmp/android"
    bash "$tmp/bin/monscan" --authorized --handset-beacons --profile dual-15 > "$tmp/console" 2>&1 &
    owner=$!
    for ((i=0;i<100;i++)); do [[ -e "$tmp/dwelling" ]] && break; sleep .05; done
    [[ -e "$tmp/dwelling" ]] || exit 1
    kill -s "$sig" "$owner"; wait "$owner" || :
    survey=$(sed -n 's/^Survey directory: //p' "$tmp/console")
    for ((i=0;i<180;i++)); do [[ -f "$survey/recovery.json" && ! -e "$HOME/.local/state/dd-pocket/active-guard" ]] && break; sleep .05; done
    [[ $(cat "$tmp/mode") == 0 && $(cat "$tmp/android") == enabled && ! -e "$tmp/peer-probes" ]]
    python3 -c 'import json,sys; r=json.load(open(sys.argv[1])); assert r["recovery_target"]=="connected" and r["outcome"]=="verified"' "$survey/recovery.json"
done
# Accelerate only the disposable copy. Freeze the collector during a dwell to exercise the
# detached deadline, including escalation after the normal restoration grace expires.
sed -i 's/deadline=\$((SECONDS+300))/deadline=$((SECONDS+4))/; s/grace=\$((SECONDS+90))/grace=$((SECONDS+2))/' "$tmp/bin/dd-pocket-radio-common"
rm -f -- "$tmp/dwelling" "$tmp/surveyed" "$tmp/enables"
bash "$tmp/bin/monscan" --authorized --handset-beacons --profile dual-15 > "$tmp/console" 2>&1 &
owner=$!
for ((i=0;i<100;i++)); do [[ -e "$tmp/dwelling" ]] && break; sleep .05; done
[[ -e "$tmp/dwelling" ]] || exit 1
kill -STOP "$owner"
survey=$(sed -n 's/^Survey directory: //p' "$tmp/console")
for ((i=0;i<300;i++)); do [[ -f "$survey/recovery.json" && ! -e "$HOME/.local/state/dd-pocket/active-guard" ]] && break; sleep .05; done
if [[ ! -f "$survey/recovery.json" ]]; then kill -CONT "$owner" || :; kill -TERM "$owner" || :; wait "$owner" || :; exit 1; fi
wait "$owner" || :
[[ $(cat "$tmp/mode") == 0 && ! -e "$tmp/peer-probes" ]]
python3 -c 'import json,sys; assert json.load(open(sys.argv[1]))["outcome"]=="verified"' "$survey/recovery.json"
echo "PASS: handset sweeps without peer probes, connected and unassociated targets, partial and killed-worker recovery"
echo "PASS: complete listening with failed association, tentative IP and recovered control; partial reports retained and import gated"
