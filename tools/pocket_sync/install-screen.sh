#!/usr/bin/env bash
set -euo pipefail
umask 077
cd -- "$(dirname -- "$0")"
lib="$HOME/.local/lib/dd-pocket-field"
units="$HOME/.config/systemd/user"
bindir="$HOME/.local/bin"
link="$bindir/pocket-field-server"
unit=dd-pocket-field.service
files=(screen/server.py screen/screen.js screen/screen.css screen/index.html screen/phone_activity.py pocket_sync.py pocket_records.py)
version=$(sha256sum "${files[@]}" | sha256sum | cut -d' ' -f1)
dest="$lib/$version"
mkdir -p "$dest" "$units" "$bindir"
if [[ -e "$link" || -L "$link" ]]; then
    current=$(readlink "$link") || { echo "Unmanaged field viewer command." >&2; exit 1; }
    [[ "$current" == "$lib/"*/server.py ]] || { echo "Unexpected field viewer target." >&2; exit 1; }
fi
if [[ -e "$units/$unit" ]]; then cmp -- "$unit" "$units/$unit"; fi
for file in "${files[@]}"; do
    target="$dest/${file#screen/}"
    if [[ -e "$target" ]]; then cmp -- "$file" "$target"; else install -m 0600 -- "$file" "$target"; fi
done
chmod 0700 "$dest/server.py"
tmp=$(mktemp -d -- "$bindir/.pocket-view-install.XXXXXXXX")
trap '[[ ! -L "$tmp/link" ]] || unlink "$tmp/link"; rmdir "$tmp"' EXIT
ln -s -- "$dest/server.py" "$tmp/link"
mv -Tf -- "$tmp/link" "$link"
if [[ ! -e "$units/$unit" ]]; then install -m 0600 -- "$unit" "$units/$unit"; fi
systemctl --user daemon-reload
