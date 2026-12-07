#!/usr/bin/env bash
# Install the station-side commands and units as the owning user. Configuration is owner-local.
set -euo pipefail
umask 077
here=$(cd -- "$(dirname -- "$0")" && pwd)
lib="$HOME/.local/lib/dd-pocket-sync"
units="$HOME/.config/systemd/user"
mkdir -p "$lib" "$HOME/.local/bin" "$units"
cd "$here"
version=$(sha256sum pocket_sync.py pocket_records.py restore_legacy.py | sha256sum | cut -d' ' -f1)
dest="$lib/$version"
link="$HOME/.local/bin/pocket-sync"
if [[ -e "$link" || -L "$link" ]]; then
    current=$(readlink "$link") || { echo "An unmanaged pocket-sync command already exists." >&2; exit 1; }
    [[ "$current" == "$lib/"*/pocket_sync.py ]] || { echo "Unexpected pocket-sync command target." >&2; exit 1; }
fi
for unit in dd-pocket-sync.service dd-pocket-sync.timer; do
    if [[ -e "$units/$unit" ]] && ! cmp -s "$unit" "$units/$unit"; then
        echo "Existing $unit differs. Review and save it before replacement." >&2; exit 1
    fi
done
mkdir -p "$dest"
for module in pocket_sync.py pocket_records.py restore_legacy.py; do
    if [[ -e "$dest/$module" ]]; then cmp -- "$module" "$dest/$module"
    else install -m 0700 -- "$module" "$dest/$module"; fi
done
tmp=$(mktemp -d -- "$HOME/.local/bin/.pocket-install.XXXXXXXX")
trap '[[ ! -L "$tmp/link" ]] || unlink "$tmp/link"; rmdir "$tmp"' EXIT
ln -s -- "$dest/pocket_sync.py" "$tmp/link"
mv -Tf -- "$tmp/link" "$link"
for unit in dd-pocket-sync.service dd-pocket-sync.timer; do
    if [[ ! -e "$units/$unit" ]]; then install -m 0600 -- "$unit" "$units/$unit"; fi
done
systemctl --user daemon-reload
printf 'Installed %s\n' "$link"
