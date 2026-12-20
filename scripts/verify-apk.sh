#!/usr/bin/env bash
set -euo pipefail

if [[ $# -lt 2 || $# -gt 3 || ( "$1" != signed && "$1" != unsigned ) ]]; then
    echo "Usage: $0 signed|unsigned path/to/app.apk [arm64-v8a|armeabi-v7a|x86_64|x86]" >&2
    exit 2
fi
mode=$1
apk=$2
abi=${3:-}
case "$abi" in
    ""|arm64-v8a|armeabi-v7a|x86_64|x86) ;;
    *) echo "Unsupported ABI: $abi" >&2; exit 2 ;;
esac
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
tools="$sdk/build-tools/36.0.0"
if [[ -z "$sdk" || ! -f "$apk" || ! -x "$tools/aapt" || ! -x "$tools/apksigner" || ! -x "$tools/zipalign" ]]; then
    echo "Set ANDROID_HOME to an SDK with Build Tools 36.0.0 and supply an existing APK." >&2
    exit 2
fi

permissions=$("$tools/aapt" dump permissions "$apk")
printf '%s\n' "$permissions"
requested=$(sed -nE "s/^uses-permission[^:]*: name='([^']*)'.*/\1/p" <<< "$permissions" | LC_ALL=C sort -u)
expected=$'android.permission.CAMERA\norg.doctm.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION'
if [[ "$requested" != "$expected" ]] || ! grep -Fxq 'package: org.doctm' <<< "$permissions"; then
    echo "APK package or permission allowlist differs from the expected release configuration." >&2
    exit 1
fi

badging=$("$tools/aapt" dump badging "$apk")
printf '%s\n' "$badging" | sed -n '/^package:/p; /^sdkVersion:/p; /^targetSdkVersion:/p'
if ! grep -Fxq "sdkVersion:'26'" <<< "$badging" || ! grep -Fxq "targetSdkVersion:'36'" <<< "$badging"; then
    echo "Unexpected minimum or target Android API." >&2
    exit 1
fi
if [[ "$mode" == unsigned ]] && grep -Fxq 'application-debuggable' <<< "$badging"; then
    echo "The unsigned release APK must be non-debuggable." >&2
    exit 1
fi

"$tools/zipalign" -c -P 16 4 "$apk"
if [[ "$mode" == signed ]]; then
    "$tools/apksigner" verify --print-certs "$apk"
elif "$tools/apksigner" verify "$apk" >/dev/null 2>&1; then
    echo "Expected an unsigned APK." >&2
    exit 1
fi

python3 - "$apk" "$abi" <<'PY'
import hashlib
import struct
import sys
from zipfile import ZIP_STORED, ZipFile

abis = {sys.argv[2]} if sys.argv[2] else {"arm64-v8a", "armeabi-v7a", "x86_64", "x86"}
model_digests = {
    "eng": "7d4322bd2a7749724879683fc3912cb542f19906c83bcc1a52132556427170b2",
    "hin": "4c73ffc59d497c186b19d1e90f5d721d678ea6b2e277b719bee4e2af12271825",
}
with ZipFile(sys.argv[1]) as apk:
    libraries = [name for name in apk.namelist() if name.startswith("lib/") and name.endswith(".so")]
    if {name.split("/")[1] for name in libraries} != abis:
        sys.exit("Unexpected native ABI set")
    required_libraries = (
        "libc++_shared.so",
        "libopencv_java4.so",
        "libtesseract.so",
        "libleptonica.so",
        "libjpeg.so",
        "libpngx.so",
    )
    for abi in abis:
        for library in required_libraries:
            if f"lib/{abi}/{library}" not in libraries:
                sys.exit(f"Missing {library} for {abi}")
    for name in libraries:
        if apk.getinfo(name).compress_type != ZIP_STORED:
            sys.exit(f"Expected an uncompressed native library in {name}")
        if name.split("/")[1] not in {"arm64-v8a", "x86_64"}:
            continue
        with apk.open(name) as stream:
            header = stream.read(65536)
        if header[:6] != b"\x7fELF\x02\x01":
            sys.exit(f"Invalid 64-bit Android ELF header in {name}")
        table, = struct.unpack_from("<Q", header, 32)
        entry_size, count = struct.unpack_from("<HH", header, 54)
        offsets = range(table, table + entry_size * count, entry_size)
        alignments = [
            struct.unpack_from("<Q", header, offset + 48)[0]
            for offset in offsets
            if struct.unpack_from("<I", header, offset)[0] == 1
        ]
        if not alignments or min(alignments) < 16384:
            sys.exit(f"ELF load alignment below 16 KiB in {name}")
    for language, expected in model_digests.items():
        path = f"assets/ocr/tessdata/{language}.traineddata"
        if hashlib.sha256(apk.read(path)).hexdigest() != expected:
            sys.exit(f"Unexpected digest for {language} OCR model")
print(f"Verified APK permissions, native ABIs ({', '.join(sorted(abis))}), "
      "ZIP alignment, 64-bit ELF alignment where applicable, and local OCR models.")
PY
