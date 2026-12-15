# Build

Use JDK 17, Android SDK Platform 36 and Android SDK Build Tools 36.0.0. Configure `ANDROID_HOME` or set the SDK path in local `local.properties`. The committed Gradle 8.13 wrapper pins the distribution checksum. The dependency catalog records versions.

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest
./gradlew :app:connectedDebugAndroidTest
"$ANDROID_HOME/build-tools/36.0.0/aapt2" dump permissions app/build/outputs/apk/debug/app-debug.apk
```

The build fetches dependencies from Google Maven, Maven Central and the Gradle plugin portal. The installed app runs locally. Debug signing uses the development machine’s debug key. Public APK distribution requires a separate owner-managed release signing setup and an approved project license.
