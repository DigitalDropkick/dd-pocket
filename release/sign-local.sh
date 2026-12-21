#!/usr/bin/env bash
# Run manually on the owner's signing workstation. No network or handset commands.
set -euo pipefail
umask 077
if (( $# != 4 )); then
    echo "Usage: sign-local.sh UNSIGNED_APK REVIEWED_SHA256 PUBLIC_CERT_SHA256 NEW_SIGNED_APK" >&2
    exit 2
fi
unsigned=$1 expected=$2 cert=$3 dest=$4
case "${DD_POCKET_SIGN_PACKAGE:-com.digitaldropkick.pocket.internal}" in
    com.digitaldropkick.pocket.internal) code=69 ;;
    com.digitaldropkick.pocket.sweep) code=12 ;;
    *) echo 'Unsupported application identity' >&2; exit 2 ;;
esac
[[ -t 0 && -t 1 ]] || { echo 'Run interactively in a private local terminal.' >&2; exit 1; }
[[ -n "$dest" && ! -e "$dest" && ! -L "$dest" ]] || { echo 'Choose a new output filename.' >&2; exit 1; }
bin=${ANDROID_BUILD_TOOLS:-${ANDROID_HOME:?Set ANDROID_HOME or ANDROID_BUILD_TOOLS}/build-tools/34.0.0}
verify=$(cd -- "$(dirname -- "$0")" && pwd)/verify-apk.sh
stage=$(mktemp -d -- "$(dirname -- "$dest")/.dd-pocket-sign-XXXXXXXX")
cleanup(){ rm -f -- "$stage/input.apk" "$stage/signed.apk"; rmdir -- "$stage"; }
trap cleanup EXIT
cp -- "$unsigned" "$stage/input.apk"
bash "$verify" unsigned "$stage/input.apk" "$expected" "$code"
[[ "$cert" =~ ^[[:xdigit:]]{64}$ ]] || { echo 'Expected the public certificate SHA-256 as 64 hex digits.' >&2; exit 1; }
owner_default_keystore="${HOME}/.local/share/dd-pocket-signing/dd-pocket-release.p12"
read -r -p "Owner keystore path [$owner_default_keystore]: " owner_keystore
owner_keystore=${owner_keystore:-$owner_default_keystore}
read -r -p "Owner key alias [dd-pocket]: " owner_alias
owner_alias=${owner_alias:-dd-pocket}
"$bin/apksigner" sign --ks "$owner_keystore" --ks-key-alias "$owner_alias" \
    --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true \
    --v4-signing-enabled false --out "$stage/signed.apk" "$stage/input.apk"
bash "$verify" signed "$stage/signed.apk" "$cert" "$code" "$stage/input.apk"
ln -- "$stage/signed.apk" "$dest"
echo "Verified signed APK: $dest"
