#!/usr/bin/env bash
set -euo pipefail

if [[ $# -ne 2 ]]; then
    echo "Usage: $0 path/to/universal-unsigned.apk output-directory" >&2
    exit 2
fi

universal=$1
output=$2
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
zipalign="$sdk/build-tools/36.0.0/zipalign"
script_dir=$(cd -- "$(dirname -- "$0")" && pwd)
if [[ -z "$sdk" || ! -x "$zipalign" ]] || ! command -v zip >/dev/null; then
    echo "Set ANDROID_HOME to an SDK with Build Tools 36.0.0 and install Info-ZIP." >&2
    exit 2
fi

"$script_dir/verify-apk.sh" unsigned "$universal"
mkdir -p -- "$output"
output=$(cd -- "$output" && pwd)
temporary=$(mktemp -d "$output/.abi-apks.XXXXXX")
trap 'rm -rf -- "$temporary"' EXIT

stem=$(basename -- "$universal" .apk)
stem=${stem%-unsigned}
abis=(arm64-v8a armeabi-v7a x86_64 x86)
for abi in "${abis[@]}"; do
    remove=()
    for other in "${abis[@]}"; do
        if [[ "$other" != "$abi" ]]; then
            remove+=("lib/$other/*")
        fi
    done

    filtered="$temporary/filtered.apk"
    apk="$temporary/$stem-$abi-unsigned.apk"
    cp -- "$universal" "$filtered"
    zip -q -d "$filtered" "${remove[@]}"
    "$zipalign" -P 16 4 "$filtered" "$apk"
    "$script_dir/verify-apk.sh" unsigned "$apk" "$abi"
done

mv -- "$temporary/"*-unsigned.apk "$output/"
