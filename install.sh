#!/data/data/com.termux/files/usr/bin/bash
# DD Pocket installer — intentionally does not invoke root or change radio state.
set -euo pipefail
umask 077

usage() {
    echo "Usage: bash install.sh [--check|--apply]"
    echo "Default: --check (no changes). --apply backs up and installs the listed utilities."
}

case "${1:---check}" in
    --check) action=check ;;
    --apply) action=apply ;;
    -h|--help) usage; exit 0 ;;
    *) usage >&2; exit 2 ;;
esac
(( $# <= 1 )) || { usage >&2; exit 2; }
(( EUID != 0 )) || { echo "Run as the normal Termux user, not root." >&2; exit 1; }
: "${PREFIX:?Run inside Termux with PREFIX set}"
: "${HOME:?HOME is not set}"
repo=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
bin="$PREFIX/bin"
[[ -d "$bin" && -w "$bin" ]] || { echo "Termux bin directory unavailable." >&2; exit 1; }
tools=(dd-pocket-radio-common wifiup montest monlab monnet monbt apkinstall apkmenu monscan monreport moninventory monpcap monobserve monbaseline moncollect monreview dd-lora dd-lora-usb dd_rf_store.py dd_beacon.py dd_beacon_dwell.py dd_wifi_frames.py dd_wifi_prefixes.tsv.gz dd_wifi_hold.py dd_linkcheck.py dd-pocket-monitor dd-pocket-results fieldkit dd-pocket-backend)

echo "DD Pocket — source preflight"
for name in "${tools[@]}"; do
    src="$repo/scripts/$name"
    dst="$bin/$name"
    [[ -f "$src" && ! -L "$src" ]] || { echo "Missing or unsafe source: $name" >&2; exit 1; }
    if [[ -e "$dst" || -L "$dst" ]]; then
        [[ -f "$dst" && ! -L "$dst" ]] || { echo "Unsafe destination: $dst" >&2; exit 1; }
    fi
    case "$name" in
        moncollect|monreview|dd-lora|dd-lora-usb|dd_rf_store.py|dd_beacon.py|dd_beacon_dwell.py|dd_wifi_frames.py|dd_wifi_hold.py|dd_linkcheck.py|dd-pocket-monitor|dd-pocket-results) python -c 'import sys; compile(open(sys.argv[1], "rb").read(), sys.argv[1], "exec")' "$src" ;;
        dd_wifi_prefixes.tsv.gz) python -c 'import gzip,sys; assert gzip.open(sys.argv[1], "rb").read()' "$src" ;;
        *) bash -n "$src" ;;
    esac
    echo "Syntax OK: $name"
done

config="$HOME/.config/dd-pocket/lab.conf"
if [[ -r "$config" ]]; then
    bash -n "$config"
    echo "Local laboratory configuration present (contents not displayed)."
else
    echo "Warning: local laboratory configuration missing; monlab and monbt will refuse to run."
fi
for dep in su iw tcpdump timeout curl jq termux-wifi-scaninfo flock python; do
    command -v "$dep" >/dev/null 2>&1 || echo "Warning: runtime dependency not found: $dep"
done

if [[ "$action" == check ]]; then
    echo "Preflight passed. No files changed. Use --apply to install."
    exit 0
fi

source "$repo/scripts/dd-pocket-radio-common"
dd_lock || exit 1

# Prepare every backup and replacement before touching installed utilities.
mkdir -p -- "$HOME/dd-pocket-backups"
backup=$(mktemp -d "$HOME/dd-pocket-backups/install-$(date +%Y%m%d-%H%M%S)-XXXXXX")
stage=$(mktemp -d "$bin/.dd-pocket-stage.XXXXXX")
changed=()
committed=0
cleanup() {
    rc=$?
    trap - EXIT
    if (( ! committed && ${#changed[@]} > 0 )); then
        echo "Installation interrupted or failed; restoring changed files." >&2
        for name in "${changed[@]}"; do
            if [[ -f "$backup/$name" ]]; then
                if ! cp -p -- "$backup/$name" "$stage/$name.restore" ||
                   ! mv -fT -- "$stage/$name.restore" "$bin/$name"; then
                    echo "Manual restoration needed: $name (backup: $backup)" >&2
                    rc=1
                fi
            else
                rm -f -- "$bin/$name" || rc=1
            fi
        done
    fi
    rm -rf -- "$stage" || rc=1
    echo "Backup retained: $backup"
    exit "$rc"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

for name in "${tools[@]}"; do
    if [[ -f "$bin/$name" ]]; then
        cp -p -- "$bin/$name" "$backup/$name"
    else
        printf "%s\n" "$name" >> "$backup/previously-absent.txt"
    fi
    mode=0755
    [[ "$name" != dd_wifi_prefixes.tsv.gz ]] || mode=0644
    install -m "$mode" -- "$repo/scripts/$name" "$stage/$name"
done

for name in "${tools[@]}"; do
    changed+=("$name")
    mv -fT -- "$stage/$name" "$bin/$name"
    cmp -s -- "$repo/scripts/$name" "$bin/$name"
    echo "Installed: $name"
done
status=$(bash "$bin/dd-pocket-backend" status)
[[ "$status" == "dd-pocket-backend-v1 $(bash "$repo/scripts/dd-pocket-backend" source-id)" ]] || {
    echo "Post-install fingerprint mismatch; restoring backups." >&2; exit 1; }
committed=1
# This optional snapshot never enables Android/Termux access. Dashboard reads via a user-selected SAF tree.
if ! python - "${status#* }" <<'RECEIPT'
import datetime, json, os, sys, tempfile
from pathlib import Path
folder = Path.home() / "DD-Pocket-Reports"
folder.mkdir(mode=0o700, exist_ok=True)
if folder.is_symlink():
    raise SystemExit(1)
props = Path.home() / ".termux/termux.properties"
try:
    lines = props.read_text().splitlines() if props.exists() else []
    values = [line.split("=", 1)[1].strip().lower() for line in lines
              if "=" in line and line.split("=", 1)[0].strip() == "allow-external-apps"]
    policy = {("true",): "enabled", ("false",): "disabled", (): "default_disabled"}.get(tuple(values), "unknown")
except (OSError, UnicodeError):
    policy = "unknown"
snapshot = {"schema":"dd-pocket-backend-install-v1", "fingerprint":sys.argv[1],
            "installed_utc":datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
            "external_policy":policy}
with tempfile.NamedTemporaryFile("w", dir=folder, delete=False) as output:
    json.dump(snapshot, output)
    output.flush()
    os.fsync(output.fileno())
os.replace(output.name, folder / "backend-install.json")
RECEIPT
then echo "Installer receipt unavailable; local status still verifies the installed files." >&2; fi
echo "$status"
echo "Installation complete. Existing captures and local configuration were not modified."
echo "Run fieldkit for the menu. For normal Wi-Fi recovery, use wifiup."
