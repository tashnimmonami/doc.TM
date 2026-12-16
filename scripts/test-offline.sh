#!/usr/bin/env bash
set -euo pipefail

if [[ $# -ne 1 || "$1" != emulator-* ]]; then
    echo "Usage: $0 emulator-SERIAL (dedicated, unlocked test emulator)" >&2
    exit 2
fi
adb=(adb -s "$1")
"${adb[@]}" shell cmd connectivity airplane-mode enable
"${adb[@]}" shell svc wifi disable
"${adb[@]}" shell svc data disable
# Set the emulator's global mobile-data default as well as its active subscription.
"${adb[@]}" shell settings put global mobile_data 0
setting() { "${adb[@]}" shell settings get global "$1" | tr -d '\r'; }
for _ in {1..20}; do
    if [[ "$(setting airplane_mode_on)" == 1 && "$(setting wifi_on)" == 0 && "$(setting mobile_data)" == 0 ]]; then
        break
    fi
    sleep 1
done
if [[ "$(setting airplane_mode_on)" != 1 || "$(setting wifi_on)" != 0 || "$(setting mobile_data)" != 0 ]]; then
    echo "The emulator could not be placed fully offline." >&2
    exit 1
fi
android_user=$("${adb[@]}" shell am get-current-user | tr -d '\r')
if [[ ! "$android_user" =~ ^[0-9]+$ ]]; then
    echo "Could not determine the active emulator user." >&2
    exit 1
fi
"${adb[@]}" install --user "$android_user" -r app/build/outputs/apk/debug/app-debug.apk
"${adb[@]}" install --user "$android_user" -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
output=$(mktemp)
trap 'rm -f "$output"' EXIT
"${adb[@]}" shell am instrument -w -r --user "$android_user" org.doctm.test/androidx.test.runner.AndroidJUnitRunner | tee "$output"
grep -Eq '^OK \([1-9][0-9]* tests\)' "$output"
