# Build, verify and sign

Use JDK 17, Android SDK Platform 36, Build Tools 36.0.0, platform-tools, Bash and Python 3. Set `JAVA_HOME` to the JDK and add its `bin` directory to `PATH`. Set `ANDROID_HOME` to the SDK directory and add its `platform-tools` directory to `PATH`. Android Studio can also set the SDK path in local `local.properties`. The Gradle 8.13 wrapper pins the distribution checksum. Dependency resolution uses Google Maven, Maven Central, the Gradle Plugin Portal and JitPack for the pinned OCR wrapper.

Run these commands from the repository root.

```sh
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest \
  :app:testReleaseUnitTest :app:assembleRelease :app:lintRelease
scripts/verify-apk.sh signed app/build/outputs/apk/debug/app-debug.apk
scripts/verify-apk.sh unsigned app/build/outputs/apk/release/app-release-unsigned.apk
adb devices
scripts/test-offline.sh emulator-5554
```

Use a dedicated, unlocked API 36 emulator with no personal data and substitute its serial. The helper changes its network settings and installs the app and test APKs. On a physical test device, follow the [test plan](TESTING.md). Android Studio’s Run action or `adb install -r app/build/outputs/apk/debug/app-debug.apk` followed by `adb shell am start -n org.doctm/.MainActivity` opens the native app for local preview.

The Android verification workflow builds the APKs, checks package contents and runs host and offline device tests. Its workflow artifacts are for verification. The release build applies R8 optimization and resource shrinking. Its universal APK packages OpenCV and OCR for `arm64-v8a`, `armeabi-v7a`, `x86_64` and `x86`. The audit checks 16 KiB ZIP alignment and all packaged 64-bit ELF load segments. Runtime testing on a 16 KiB target is a separate release gate. Retain the R8 mapping in `app/build/outputs/mapping/release/mapping.txt` with the exact candidate build. [Android page-size guidance](https://developer.android.com/guide/practices/page-sizes)

## Smaller APKs by device architecture

With Info-ZIP installed, run the ABI packaging helper on the unsigned universal build. It removes the other architectures’ libraries from each APK and verifies the resulting packages after alignment. Each standalone APK includes both offline OCR languages and the same tools. [Android ABI APKs](https://developer.android.com/build/configure-apk-splits) · [APK alignment](https://developer.android.com/tools/zipalign)

```sh
./gradlew :app:assembleRelease
scripts/build-abi-apks.sh app/build/outputs/apk/release/app-release-unsigned.apk out/abi-apks
scripts/verify-apk.sh unsigned out/abi-apks/app-release-arm64-v8a-unsigned.apk arm64-v8a
```

Use `adb shell getprop ro.product.cpu.abilist` to check a connected device and choose the first supported ABI listed. When signing an ABI-specific APK, use its filename as the `zipalign` input in the steps below, include the ABI in the output filename and pass the ABI as the last argument to `verify-apk.sh`. Use the same app signing identity across all APKs.

## Owner-managed APK signing

The Gradle release build produces an unsigned APK. Use the owner-approved app signing keystore and alias on a trusted machine after reviewing the candidate commit. Keep the keystore and backups outside this checkout with restricted access. Enter its passwords at the signing tool’s terminal prompts. Preserve the signing identity securely for updates and record its public SHA-256 certificate fingerprint separately. If the project has no approved key yet, key provisioning requires explicit owner authorization. [Android app signing](https://developer.android.com/studio/publish/app-signing)

Set the keystore path and alias for your existing authorized key. Build the candidate using the commands above before running these commands from the checkout root.

```sh
export DOCTM_RELEASE_KEYSTORE=/absolute/path/outside/the/checkout/doctm-release.jks
export DOCTM_RELEASE_KEY_ALIAS=your-approved-key-alias

(
  set -eu
  export PATH="$JAVA_HOME/bin:$PATH"
  build_tools="$ANDROID_HOME/build-tools/36.0.0"
  apk_dir=out/releases/v0.1.0
  mkdir -p "$apk_dir"

  "$build_tools/zipalign" -f -P 16 4 \
    app/build/outputs/apk/release/app-release-unsigned.apk \
    "$apk_dir/doctm-v0.1.0-aligned-unsigned.apk"

  "$build_tools/apksigner" sign --ks "$DOCTM_RELEASE_KEYSTORE" \
    --ks-key-alias "$DOCTM_RELEASE_KEY_ALIAS" \
    --out "$apk_dir/doctm-v0.1.0.apk" "$apk_dir/doctm-v0.1.0-aligned-unsigned.apk"

  scripts/verify-apk.sh signed "$apk_dir/doctm-v0.1.0.apk"
)
```

Compare the printed signer certificate SHA-256 with the independently recorded production fingerprint. Test fresh installation and the signed binary on the [release matrix](releases/v0.1.0-checklist.md). The release is the exact verified signed file. Signing changes the APK bytes, so generate the published checksum after signing.

```sh
(
  set -eu
  cd out/releases/v0.1.0
  sha256sum doctm-v0.1.0.apk > SHA256SUMS
  sha256sum -c SHA256SUMS
)
```

On macOS, use `shasum -a 256 doctm-v0.1.0.apk > SHA256SUMS` and `shasum -a 256 -c SHA256SUMS`. Keep the checksum, public signing fingerprint and candidate commit together for review. [zipalign](https://developer.android.com/tools/zipalign) · [apksigner](https://developer.android.com/tools/apksigner)
