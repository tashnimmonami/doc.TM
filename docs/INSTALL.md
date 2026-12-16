# Install docᵀᴹ

The v0.1.0 public APK is pending release approval. For local testing, see [Build and verify](BUILD.md).

A published release will provide `doctm-v0.1.0.apk`, `SHA256SUMS` and the release signing certificate’s SHA-256 fingerprint in the GitHub release notes. Use the project’s GitHub Releases page for these files. Android 8.0 (API 26) or later is required. [GitHub Releases](https://github.com/tashnimmonami/doc.TM/releases)

1. Download the APK and matching `SHA256SUMS` into one folder. From that folder, run `sha256sum -c SHA256SUMS` on Linux or `shasum -a 256 -c SHA256SUMS` on macOS. On Windows, run `Get-FileHash .\doctm-v0.1.0.apk -Algorithm SHA256` in PowerShell and compare the value with the one listed for that APK.
2. With Android Build Tools installed, run `apksigner verify --print-certs doctm-v0.1.0.apk`. Compare the printed signer certificate SHA-256 with the fingerprint in the release notes. If the checksum, signature or fingerprint differs, obtain a fresh copy from the project release page.
3. Open the APK on your Android device. If Android prompts for permission to install unknown apps, grant it to the app opening the APK and follow the installation prompts. You can revoke that permission after installation. With ADB and an authorized test device, you can also use `adb install -r doctm-v0.1.0.apk`.
4. Open docᵀᴹ. Grant camera permission if you want to capture pages. The gallery import option uses Android’s file picker.

If Android reports a signing conflict with an existing development build of docᵀᴹ, save any needed outputs first. Uninstalling that build removes its local settings and in-progress work. Then install the release APK. Updates normally require the same signing identity and a current or higher version code. [Android APK verification](https://developer.android.com/tools/apksigner)
