# Phase 9 production-readiness audit

Audit scope covers the native Android implementation through Phase 8. The distribution decision remains blocked on the release criteria below. A development-signed debug APK and an unsigned release APK serve local verification.

## Screen and tool coverage

| Area | Audit coverage |
| --- | --- |
| Home, catalog, search and favorites | Category folders, search results, heading and focus semantics, persistent favorite identifiers, offline indicators and navigation |
| Settings, Privacy, About and licenses | Display name, output preferences, cache cleanup, disclosures, version and bundled notices |
| Resize, crop/rotate/flip, convert, compress, image metadata removal and Form Ready | Orientation, geometry and alpha, deterministic formats and dimensions, batch order and ZIP, metadata removal, measurable bounds and impossible targets |
| Images to PDF, PDF view, page organizer, PDF to images and PDF compression | Page order, size and text fidelity, rendering isolation, rotation, splitting, extraction and bounded compression |
| Document scanner and Scan assignments | Camera and gallery entry, camera permission denial and fallback, OpenCV edge correction and enhancements, ordered output and the assignment chain |
| OCR and searchable PDF | Packaged English and Hindi models, Hindi extraction, retention of visible layout and selectable text, incremental work, cancellation and edited TXT |
| Advanced PDF and privacy | Note annotation, watermark, numbering, supported forms, flattening, drawn signature, crop and resize, metadata and AES-256 revision 6 with owner removal |
| TXT to PDF, Markdown to PDF, batch image conversion and workflows | UTF-8 layout and extraction, enabled image combinations, compatibility limits, private intermediates and reusable recipes |

The authoritative home and wordmark images are absent. The home was assessed against the written [design system](DESIGN_SYSTEM.md) and [reference status](design/references/README.md). The folder art, palette, type families and wordmark retain the established design. The “Open Source” badge was removed because project licensing is pending.

## Changes made during the audit

- Added heading semantics to destination titles and the home hero, expanded touch targets on Settings and license controls, made switch rows interactive, and exposed expand/collapse state for notices. Long notices load off the UI thread and are paginated.
- Cached and batched the home background dots and relaxed the fixed-height home toolbar. Startup cleanup runs once per app process when it succeeds. Camera analysis reuses its luminance buffer.
- Draft PDF annotation and watermark text stays out of activity saved state. Android 13 and later suppress task-switcher screenshots. The existing OCR editor disables saved text, text classification, personalized IME learning, autofill and compatible content capture. Copy explicitly marks the clipboard entry sensitive.
- Import staging checks space, refuses an existing staging destination and deletes its partial file on failure or cancellation. Sharing uses one read-only intent builder and the private export root.
- Cancelling an isolated PDF render drops the client binding. The service releases its cached renderer and worker thread during teardown.
- Removed unused Compose preview/tooling and test-manifest dependencies. Updated About and exposed bundled OpenCV native notices.
- Corrected lint's minimum-API findings. The OCR editor guards its API 30 content-capture controls, and the base theme uses the navigation-bar appearance set by the activity. Removed two unused strings.

## Privacy and failure-mode review

- Android SAF requests local-only providers with URI-based access. Private staging decouples processing from provider lifetimes. Saves are explicit, reject matching source URIs or document IDs and refuse nonempty destinations. A failed write can leave a partial user-selected file. Providers control atomicity and copying outside the app.
- FileProvider serves the private results root. The chooser sends one URI as the stream and clip with a temporary read grant. There is no write, prefix or persistable permission. Recipients may preserve a copy.
- Tool sessions own staged inputs, temporary renders, intermediates and results. Discard, replacement and navigation close associated work. Startup and Settings prune orphan sessions. Process death loses unsaved work. Deletion on managed flash storage provides no forensic erasure.
- Passwords stay in memory for the operation. New protection uses AES-256 revision 6. Owner authorization is verified separately from reader permissions. Signature warnings cover detected signature dictionaries or DocMDP and do not validate certificates. Handwritten marks provide no cryptographic identity. Cropping and metadata removal can leave information outside their stated scope. Permanent redaction remains disabled.
- Application source has no explicit document/password logs. Runtime evidence below covers observed diagnostics. Another app, keyboard, document provider or operating system service follows its own privacy policies.
- Input sizes and pixels are bounded. PDF rendering runs in an isolated process with file descriptors and a timeout. PDFBox remains in the app process with mixed memory and scratch limits. The app does not run PDF scripts or extract attachments. PDF readers can handle active content which existing PDF structure retains in a copy.
- Android backup is disabled and both XML rule formats exclude credential and device-protected storage. Verification covers app policy and packaged rules. OEM device migration was outside the available test environment. [Android backup behavior](https://developer.android.com/identity/data/autobackup)

## Dependencies under review

| Runtime area | Version or source | Assessment |
| --- | --- | --- |
| UI, lifecycle, storage and startup | AndroidX Compose BOM 2025.10.01, Activity 1.11.0, Core 1.17.0, Lifecycle 2.9.4, Navigation 2.9.5, DataStore 1.1.7, Kotlin 2.2.21 and coroutines 1.10.2 | Native UI, URI boundaries, Preferences DataStore and coroutine ownership. AndroidX Startup, Lifecycle, Emoji and ProfileInstaller initialization are transitive. ProfileInstaller's exported receiver is restricted by Android's DUMP permission. |
| Image handling and PDF rendering | Android BitmapFactory, PdfDocument and PdfRenderer, AndroidX EXIF 1.4.2 | Sample and dimension limits, isolated PDF rendering. Platform codec and PDFium security depend on the Android system patch level. |
| Camera and scanning | CameraX 1.5.3 and OpenCV 4.12.0 | Camera is opt-in. OpenCV receives bounded pixels, not imported encoded files. Frame, worker and native Mat ownership were reviewed. |
| OCR and fonts | Tesseract4Android 4.9.0, Tesseract 5.5.1, Leptonica and native image libraries, pinned tessdata_fast and Noto assets | Feeds bounded bitmap pixels to an on-device engine. Native recognizer is scoped per job. English and Hindi data are bundled. |
| PDF structure and cryptography | PDFBox-Android 2.0.27.0 and Bouncy Castle 1.87 jdk15to18 provider, PKIX and utility | The Android port trails Apache upstream. The 2026 Apache path-traversal advisories concern an embedded-file extraction example outside the packaged AAR and app workflow. Parser maintenance and adversarial testing remain release work. [Apache PDFBox security advisories](https://pdfbox.apache.org/security.html) · [PDFBox Android releases](https://github.com/TomRoush/PdfBox-Android/releases) |
| Markdown | commonmark-java 0.33.0, BSD 2-Clause | Walks a bounded syntax tree and renders through Android text layout. HTML is literal and the app never fetches images or links. |
| Brand fonts | Space Grotesk, Manrope and JetBrains Mono | SIL Open Font License files are bundled with the app. |

See [Third-party notices](../THIRD_PARTY_NOTICES.md) for licenses and upstream sources. The project license still requires the owner’s decision.

The bundled OCR wrapper uses Tesseract 5.5.1 and libpng 1.6.48. Later upstream releases address model-parser and PNG-library security issues. docᵀᴹ checksum-verifies its built-in models and never accepts imported models or encoded image streams through the OCR JNI interface. The reviewed Leptonica advisory concerns JPEG 2000 decoding, which the OCR input path does not call. These constraints reduce the reachable attack surface. They do not make the older native binaries current. [Tesseract4Android releases](https://github.com/adaptech-cz/Tesseract4Android/releases) · [Tesseract fixes](https://github.com/tesseract-ocr/tesseract/releases/tag/5.5.4) · [libpng security notes](https://libpng.com/pub/png/libpng.html) · [Leptonica advisory](https://ubuntu.com/security/notices/USN-9219-1)

## Verified results

- Verification ran on 16–17 December 2026. The final unsigned release build and full release lint completed. The first completed lint scan reported three errors. After the API-level fixes, the final report showed **0 errors, 23 warnings and 7 hints**. Remaining warnings include plural resources, compatibility and style suggestions, the themed-icon asset, and an unused TLS path inside the Bouncy Castle dependency. The app has no network permission or TLS call sites. The lint report is generated at `app/build/reports/lint-results-release.html`.
- Host JDK 17 and Android SDK 36 built the debug app and Android test packages. All 11 host and 53 Android tests passed. The Android run used a new, unlocked emulator user with fresh app data, airplane mode enabled, Wi-Fi and mobile data off. The API 36 x86_64 emulator used 4 KiB kernel pages. The navigation test opened all 19 advertised tools, and the fixture tests exercised the supported processing families. The test session cache held no files after teardown.
- The installed permission allowlist contained camera and AndroidX's signature-scoped dynamic receiver permission. The separate test package requested REORDER_TASKS for instrumentation. Verified the non-exported providers and services, the launcher activity and the DUMP-protected AndroidX receiver. The share test verified one read-only URI, refused a staged source, refused a same-source destination and verified failed staging cleanup. The packaged legacy backup rules contain nine exclusions. The cloud-backup and device-transfer rules contain nine each. [Android FileProvider grants](https://developer.android.com/reference/androidx/core/content/FileProvider)
- The debug APK signature passed. The debug and unsigned release APKs and their merged manifests had the expected permission allowlist, backup exclusions and private FileProvider configuration. Both packages passed 16 KiB ZIP alignment. The 64-bit ELF load segments met 16 KiB alignment in both. Twelve 32-bit library entries use 4 KiB alignment. Android's NDK guidance limits flexible page-size support to the 64-bit ABIs. [Android page-size guidance](https://developer.android.com/guide/practices/page-sizes) · [NDK maintainer guide](https://android.googlesource.com/platform/ndk/+/master/docs/BuildSystemMaintainers.md)
- Resolved release runtime dependencies were reviewed from Gradle's version tree. OSV returned no Maven advisory matches for 143 queried coordinates. It does not verify the native libraries packaged inside AARs. The dependency findings above incorporate separate upstream checks.
- Logcat for the instrumentation app process contained dependency font diagnostics and stack traces from intentionally rejected operations. Searches for synthetic document, OCR, metadata, password and private cache path markers found none. These checks do not rule out disclosure by an untested dependency error path.
- At 200% font scale in portrait and at a simulated 1,156 dp tablet width, both navigation checks passed. In a 731 × 411 dp landscape configuration at 200% font scale, the first scanner test failed when it tapped the home folder without scrolling it into view. A manual retry reached both camera and gallery controls. The test now scrolls before tapping, and all three landscape checks passed on rerun. The restored home was visually inspected against the written palette, folder and wordmark specifications. An emulator camera permission denial kept gallery import available.
- A system-picker smoke test imported synthetic Markdown offline and saved a one-page PDF. Poppler extracted the text, including the font's ligature in “Offline.” The fixture stayed byte-identical. Android opened the Sharesheet with a read grant, and a separate caller without a grant was denied access. No receiving app was selected. Relaunch removed a deliberately orphaned cache file.
- Sampled emulator memory was about 78 MiB PSS on the fresh home screen and up to 213 MiB during the instrumented run. Standalone cold launches took 9.9 and 7.3 seconds while the host was compiling or analyzing the release build. Android logged focus-dispatch ANRs during both launches, and the instrumented run also logged frame skips. A captured trace showed the UI thread waiting on RenderThread inside the emulator's EGL pipe. CPU pressure was high during both ANRs. A later 3.3-second cold launch completed the picker smoke test. A production startup benchmark and root-cause confirmation remain open.

## Unresolved risks and release blockers

- Release signing, the project license and distribution approval require the owner.
- The original design images are required to assess authoritative visual parity.
- Cold-start focus-dispatch ANRs prevent a production performance sign-off. They were observed under emulator and host contention. Validate and diagnose launch on physical release hardware before public release.
- Physical camera capture, flash illumination, autofocus, interruption, OEM providers and receivers, device transfer, Android API 26 and low-RAM or low-storage hardware need verification. Emulator accessibility checks do not substitute for a complete TalkBack pass.
- Untrusted-document handling needs a maintained parser baseline and a larger malformed/fidelity corpus. Release also requires a patched OCR/native bundle. Limits and isolated rasterization reduce exposure. The PDFBox structural parser, native OpenCV and native OCR still run in the app process.
- Public release requires verifying a production-signed build and native execution on the supported ABIs, including an actual 16 KiB Android target and ARM camera devices.
