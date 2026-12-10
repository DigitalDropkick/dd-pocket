#!/usr/bin/env bash
# This script runs only from a reviewed, staged Acer owner kit.
set -euo pipefail
umask 077
cd -- "$(dirname -- "${BASH_SOURCE[0]}")"
export ANDROID_BUILD_TOOLS="$PWD/tools"
sha256sum --check SHA256SUMS
pin=$(cat installed-public-cert.sha256)
printf 'Press Enter for the displayed keystore path and dd-pocket alias for each APK. Enter passwords privately.\n'
sign_one() {
    local name=$1 code=$2 package=$3 in="$1-unsigned.apk" out="$1-signed.apk" sum
    export DD_POCKET_SIGN_PACKAGE="$package"
    sum=$(awk -v f="$in" '$2 == f {print $1}' SHA256SUMS)
    [[ $sum =~ ^[0-9a-f]{64}$ ]]
    if [[ -f $out ]]; then
        bash ./verify-apk.sh signed "$out" "$pin" "$code" "$in"
    elif [[ $package == com.digitaldropkick.pocket.internal && -f ../DD-Pocket-Sweep-Owner-Kit/$out ]]; then
        bash ./verify-apk.sh signed "../DD-Pocket-Sweep-Owner-Kit/$out" "$pin" "$code" "$in"
        cp -n -- "../DD-Pocket-Sweep-Owner-Kit/$out" "$out"
        bash ./verify-apk.sh signed "$out" "$pin" "$code" "$in"
    else
        bash ./sign-local.sh "$in" "$sum" "$pin" "$out"
    fi
}
sign_one DD-Pocket-0.6.0-rc4.29 42 com.digitaldropkick.pocket.internal
sign_one Pocket-Sweep-0.1.1 2 com.digitaldropkick.pocket.sweep
