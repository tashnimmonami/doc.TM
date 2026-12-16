# docᵀᴹ

docᵀᴹ is a native Android toolkit for working with documents and images on your device. It requires Android 8.0 (API 26) or later. The project is in development.

The current build resizes, center-crops, rotates, mirrors, converts and compresses static JPG, PNG and WebP images. It can remove imported EXIF and GPS metadata by re-encoding an image, and assemble ordered image pages into a PDF. The scanner captures pages with CameraX or imports document photos, then corrects perspective, enhances pages and exports JPG, PNG or PDF. Tool screens offer previews and explicit save or share controls.

The app uses Android’s file picker and requests no internet or storage permissions. See [Privacy](docs/PRIVACY.md) for how document providers and sharing work.

## Build

Install JDK 17 and Android SDK Platform 36 with Build Tools 36.0.0, then run:

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

The debug APK is at `app/build/outputs/apk/debug/app-debug.apk`. See [Build](docs/BUILD.md) and [Testing](docs/TESTING.md) for device checks.

- [Product specification](docs/PRODUCT_SPEC.md)
- [Design system](docs/DESIGN_SYSTEM.md)
- [Architecture](docs/ARCHITECTURE.md)
- [Roadmap](docs/ROADMAP.md)
- [Development progress](docs/PROGRESS.md)

GPL-3.0 is proposed for the project, pending owner approval and dependency compatibility review. Bundled assets and libraries retain their respective licenses. See [Third-party notices](THIRD_PARTY_NOTICES.md).
