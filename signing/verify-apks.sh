#!/usr/bin/env bash
# Verify that every APK passed to this script is signed by the stable project key.
set -euo pipefail

if [[ $# -eq 0 ]]; then
    echo "Usage: $0 APK [APK ...]" >&2
    exit 2
fi

root_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
keystore="$root_dir/signing/debug.keystore"
expected="$(keytool -list -v -keystore "$keystore" -storepass android -alias androiddebugkey \
    | awk -F': ' '/SHA256:/{print $2; exit}' | tr -d ':' | tr 'A-F' 'a-f')"
if [[ -z "$expected" ]]; then
    echo "Could not read the project signing certificate" >&2
    exit 1
fi

apksigner="$(command -v apksigner || true)"
android_home="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [[ -z "$android_home" && -f "$root_dir/local.properties" ]]; then
    android_home="$(sed -n 's/^sdk\.dir=//p' "$root_dir/local.properties" | head -n 1)"
fi
if [[ -z "$apksigner" && -n "$android_home" && -d "$android_home/build-tools" ]]; then
    apksigner="$(find "$android_home/build-tools" -type f -name apksigner | sort -V | tail -n 1)"
fi
if [[ -z "$apksigner" ]]; then
    echo "apksigner was not found in the Android SDK" >&2
    exit 1
fi

for apk in "$@"; do
    digest="$("$apksigner" verify --print-certs "$apk" \
        | awk '/certificate SHA-256 digest:/{print $NF; exit}' \
        | tr -d ':' | tr 'A-F' 'a-f')"
    if [[ "$digest" != "$expected" ]]; then
        echo "$apk is not signed by signing/debug.keystore" >&2
        exit 1
    fi
    echo "Signature OK: $apk"
done

echo "Verified $# APK(s) against signing/debug.keystore"
