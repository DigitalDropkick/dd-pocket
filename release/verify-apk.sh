#!/usr/bin/env bash
# Public artifacts only. This verifier never opens a keystore.
set -euo pipefail
usage() { echo 'Usage: verify-apk.sh unsigned APK EXPECTED_SHA256 VERSION_CODE | signed APK EXPECTED_CERT_SHA256 VERSION_CODE REVIEWED_UNSIGNED_APK' >&2; exit 2; }
(( $# >= 4 )) || usage
mode=$1 apk=$2 pin=${3,,} code=$4
[[ $pin =~ ^[0-9a-f]{64}$ && $code =~ ^[1-9][0-9]*$ && -f $apk ]] || usage
[[ $mode == unsigned && $# == 4 || $mode == signed && $# == 5 ]] || usage
bin=${ANDROID_BUILD_TOOLS:-${ANDROID_HOME:?Set ANDROID_HOME or ANDROID_BUILD_TOOLS}/build-tools/34.0.0}
"$bin/zipalign" -c 4 "$apk"
pkg=${DD_POCKET_SIGN_PACKAGE:-com.digitaldropkick.pocket.internal}
case "$pkg" in com.digitaldropkick.pocket.internal|com.digitaldropkick.pocket.sweep) ;; *) echo "Unsupported application identity" >&2; exit 2;; esac
badging=$("$bin/aapt" dump badging "$apk")
[[ ${badging%%$'\n'*} == "package: name='$pkg' versionCode='$code' "* ]] || { echo "Unexpected package or version code" >&2; exit 1; }
if grep -q '^application-debuggable' <<< "$badging"; then echo 'Debuggable APK' >&2; exit 1; fi
python3 - "$mode" "$apk" "${5:-}" <<'PY'
import sys, zipfile
mode, apk, reference = sys.argv[1:]
def entries(z):
    names = z.namelist()
    if len(names) != len(set(names)) or z.testzip() is not None:
        raise SystemExit("Invalid or duplicate ZIP entries")
    return set(names)
with zipfile.ZipFile(apk) as candidate:
    names = entries(candidate)
    if mode == "signed":
        with zipfile.ZipFile(reference) as reviewed:
            if entries(reviewed) != names or any(reviewed.read(n) != candidate.read(n) for n in names):
                raise SystemExit("Signed APK contents differ from reviewed unsigned APK")
    else:
        if any(n.upper().startswith("META-INF/") and n.upper().endswith((".RSA",".DSA",".EC",".SF")) for n in names):
            raise SystemExit("JAR signature material present")
        with open(apk, "rb") as stream:
            stream.seek(candidate.start_dir - 16)
            if stream.read(16) == b"APK Sig Block 42":
                raise SystemExit("APK signing block already present")
PY
if [[ $mode == unsigned ]]; then
    actual=$(sha256sum < "$apk")
    [[ ${actual%% *} == "$pin" ]] || { echo 'Unsigned artifact hash mismatch' >&2; exit 1; }
    if "$bin/apksigner" verify "$apk" >/dev/null 2>&1; then echo 'APK already signed' >&2; exit 1; fi
else
    result=$("$bin/apksigner" verify --verbose --print-certs "$apk")
    grep -Eq '^Verified using v[23] scheme .*: true$' <<< "$result" || { echo 'Modern signature required' >&2; exit 1; }
    certs=$(sed -nE 's/^Signer #[0-9]+ certificate SHA-256 digest: ([[:xdigit:]]+)$/\1/p' <<< "$result")
    [[ ${certs,,} == "$pin" ]] || { echo 'Unexpected signing certificate or signer count' >&2; exit 1; }
fi
echo "Verified $mode $pkg APK, version code $code."
sha256sum -- "$apk"
