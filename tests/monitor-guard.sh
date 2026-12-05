#!/usr/bin/env bash
# Synthetic routing and detached owner-exit tests. Never use the handset or real networks.
set -eu
repo=$(cd -- "$(dirname -- "$0")/.." && pwd)
tmp=$(mktemp -d)
trap 'rm -r -- "$tmp"' EXIT
export HOME="$tmp/home"
mkdir -p "$HOME/.config/dd-pocket" "$tmp/bin"
cp "$repo/scripts/dd-pocket-radio-common" "$repo/scripts/wifiup" "$tmp/bin/"
common="$tmp/bin/dd-pocket-radio-common"
source "$common"
calls="$tmp/calls"
dd_root() {
    case "$1" in
        'ip -4 route get 192.0.2.8 oif bt-pan') echo "192.0.2.8 dev ${interface:-bt-pan}" ;;
        'ip -4 -o addr show dev bt-pan scope global') echo "4: bt-pan inet ${localaddr:-192.0.2.3}/24 scope global" ;;
        '/system/bin/ping -I bt-pan -c 1 -W 2 192.0.2.8') echo ping >> "$calls"; [[ ${reachable:-1} == 1 ]] ;;
        *) return 1 ;;
    esac
}
if dd_check_recovery_path; then exit 1; fi
for row in 'wlan0 192.0.2.8' 'bt-pan 127.0.0.1' 'bt-pan 192.0.2.8;anything'; do
    echo "$row" > "$HOME/.config/dd-pocket/recovery-peer"
    if dd_check_recovery_path; then exit 1; fi
done
echo 'bt-pan 192.0.2.8' > "$HOME/.config/dd-pocket/recovery-peer"
if interface=wlan0 dd_check_recovery_path || localaddr=192.0.2.8 dd_check_recovery_path; then exit 1; fi
[[ ! -f "$calls" ]]
if reachable=0 dd_check_recovery_path; then exit 1; fi
dd_check_recovery_path
chmod -x "$tmp/bin/wifiup"
if dd_check_recovery_path; then exit 1; fi
chmod +x "$tmp/bin/wifiup"
# Insert only a fake physical restoration boundary into the fixture copy, before its watch entrypoint.
sed -i '/^if \[\[ "\${BASH_SOURCE\[0\]}" == "\$0" \]\]; then/i dd_restore(){ echo recovered >> "$HOME/restores"; dd_guard_clear; }' "$common"
bash -c 'source "$1"; dd_lock; dd_guard_arm; dd_guard_clear' bash "$common"
sleep 2.2
[[ ! -f "$HOME/restores" ]]
bash -c 'source "$1"; dd_lock; dd_guard_arm; exit 9' bash "$common" || [[ $? == 9 ]]
for ((i=0;i<50;i++)); do [[ -s "$HOME/restores" ]] && break; sleep .1; done
[[ $(cat "$HOME/restores") == recovered ]]
[[ ! -e "$HOME/.local/state/dd-pocket/active-guard" ]]
echo 'PASS alternate route, peer, local executable, graceful disarm and detached recovery after owner exit'
