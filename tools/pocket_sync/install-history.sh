#!/usr/bin/env bash
# Optional second projection of the existing private station timer. This unit never owns a radio.
set -euo pipefail
umask 077
cd -- "$(dirname -- "${BASH_SOURCE[0]}")"
units="$HOME/.config/systemd/user/dd-pocket-sync.service.d"
root="$HOME/.local/share/dd-pocket-history-releases"
files=(history_pull.py history_store.py review_projection.py radio_id.py radio_index.py reanalyze.py run_evidence.py sweep_audit.py sweep_native.py sweep_repeat.py delivery_windows.py home_signals.py
       pocket_records.py pocket_sync.py preview.py screen/phone_activity.py)
version=$(sha256sum "${files[@]}" | sha256sum | cut -d' ' -f1)
release="$root/$version"
mkdir -p -- "$release/screen" "$units"
for file in "${files[@]}"; do
    if [[ -e "$release/$file" ]]; then cmp -- "$file" "$release/$file"; else install -m 0600 "$file" "$release/$file"; fi
done
drop="$units/50-pocket-history.conf"
tmp=$(mktemp -d "$root/.activate-XXXXXXXX")
trap 'test ! -L "$tmp/link" || unlink "$tmp/link"; test ! -f "$tmp/unit" || unlink "$tmp/unit"; rmdir "$tmp"' EXIT
printf '%s\n' '[Service]' 'ExecStartPost=/usr/bin/python3 %h/.local/share/dd-pocket-history-releases/current/history_pull.py' > "$tmp/unit"
if [[ -e "$drop" ]]; then cmp -- "$tmp/unit" "$drop"; else install -m 0600 "$tmp/unit" "$drop"; fi
if [[ -e "$root/current" && ! -L "$root/current" ]]; then echo 'The activation path is occupied.' >&2; exit 1; fi
ln -s -- "$release" "$tmp/link"; mv -Tf -- "$tmp/link" "$root/current"
systemctl --user daemon-reload
systemctl --user is-active dd-pocket-sync.timer
printf 'Enabled history projection %s\n' "$version"
