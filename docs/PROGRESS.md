# Development progress

Phase 1 adds the native project, original dark home design, adaptive icon, tool navigation and search, settings and private file sessions. The build also includes image resize, crop presets, rotation, mirroring, JPG/PNG/WebP conversion, image compression, metadata removal and multi-image PDF creation.

Camera scanning and existing PDF editing were pending at this milestone. Form Ready and OCR remain pending. The visual references were missing from the text attachment. The project license remains pending owner approval. See [Roadmap](ROADMAP.md).

## Validation on 15 December 2026

- The Gradle Wrapper built the debug and Android test APKs with JDK 17 and Android SDK 36. All five host unit tests passed.
- The debug APK’s permission dump contained only the app’s signature-scoped dynamic receiver permission. The merged manifest and installed package are also covered by the privacy checks.
- The initial commit review checked staged filenames and common credential patterns. Representative private paths, build outputs and signing material were checked with `git check-ignore`.
- A fresh installation launched in airplane mode on the API 36 emulator with Wi-Fi off. All seven instrumentation tests passed, covering navigation, search, image dimensions, source preservation, EXIF handling, malformed input, impossible compression targets, PDF order and installed permissions.
- Comparisons to the missing visual references, API 26 testing, TalkBack, large-file and low-memory testing, and release validation remain pending.

## Phase 2 image toolkit

- Added one-image and batch resizing with width, height, percentage and unlocked exact dimensions. The editing preview responds to crop presets, per-edge trimming, rotation and horizontal or vertical flipping.
- Batch resize and compression process images sequentially. Each result has its own source comparison, measured format, dimensions and byte count. Save or share individual files or the ZIP. A failed or cancelled run discards partial outputs and keeps the staged inputs available to retry.
- The workflow supports static JPG, PNG and WebP. PNG and WebP retain transparency. JPG uses a white background. Re-encoding omits imported EXIF and GPS data. The importer checks format signatures, container structure, data limits and image dimensions. Save uses the system create-document picker and rejects nonempty destinations.
- Limits include 30 files per selection, 48 MiB per source, 160 MiB across staged sources, 64 megapixels per input and 12 megapixels per output. Encoded image files are limited to 192 MiB per run, with additional private space needed for the optional ZIP. Preview sizes and decode buffers are bounded, and cropping uses region decoding to avoid allocating the entire source.
- HEIF and AVIF remain outside the supported format list because platform codec support depends on Android version and, for some profiles, the device. [Android image format support](https://developer.android.com/media/platform/supported-formats#image-formats)

### Phase 2 validation on 15 December 2026

- The debug and Android test APKs built successfully. Six host unit tests and 14 instrumentation tests passed. Android tests ran on API 36 in airplane mode with Wi-Fi off.
- Synthetic cases exercised distinct batch sizes and ZIP entries, adjustable JPG quality, JPG/PNG/WebP signatures and transparency, EXIF orientation and stripping, a rotated and flipped crop with verified pixel colors, a 20.16-megapixel resize and region crop, truncated input, cancellation cleanup, and preservation of source and existing destination files.
- APK signature verification passed. The packaged permission dump contained no internet or network-state permission.
- Older Android versions, low-memory hardware and further format support remain unverified.
- In a system-picker smoke test, two synthetic PNGs resized to 50% and saved through Android as a ZIP. The archive contained 60 × 40 and 90 × 120 PNGs, both source files remained byte-identical, the ZIP share action opened Android’s chooser, and discarding the session left no files in the app’s session cache.

## Phase 3 basic PDF tools

- Added offline PDF viewing with page thumbnails and zoom, PDF merging and splitting, page extraction, deletion, duplication, rotation and drag reordering, plus PDF-to-JPG/PNG/WebP. Images-to-PDF retains explicit size and margin controls and adds drag ordering. PDF output previews and Android-controlled save and share remain in the tool workflow.
- Imported PDF edits preserve page drawing streams, inherited resources, crop and media boxes, and rotation. Page-only exports omit annotations, forms, bookmarks and attachments. Exporting a signed PDF can invalidate its signatures. Encrypted PDFs, including documents encrypted with an empty user password, are rejected. Annotations may appear differently between the source preview and the page export.
- The PDF workspace accepts up to eight files, 64 MiB per input, 128 MiB total input and 250 pages. Split and image exports allow up to 50 files per run. Encoded results have a 192 MiB aggregate limit, with additional space for private scratch files and ZIP packaging. Image conversion offers 800, 1600 or 2400 pixels on the longest edge.
- Android PdfRenderer is the rendering dependency on API 26 and later. It is maintained through Android system updates and does not implement the full set of structural page edits on the app’s supported API range. Untrusted files are rendered in an isolated service with file-descriptor access. [Android PdfRenderer](https://developer.android.com/reference/android/graphics/pdf/PdfRenderer)
- PDFBox-Android 2.0.27.0 was selected for structural edits. It targets Android and uses Apache 2.0. The Android port trails Apache PDFBox upstream, so the app limits inputs, page counts and scratch space and excludes interactive features and embedded-file extraction. The 2026 Apache advisories listed at review time affect an example extraction tool, which is absent from the selected AAR. The structural parser runs in the app process. Bouncy Castle 1.87 replaces the older transitive versions. [Android port](https://github.com/TomRoush/PdfBox-Android/releases), [Apache security advisories](https://pdfbox.apache.org/security.html), [Bouncy Castle release](https://www.bouncycastle.org/resources/new-release-bouncy-castle-java-1-87/)
- OpenPDF’s upstream documents experimental Android compatibility and its AWT requirement. MuPDF’s Android integration offers structural and rendering features under AGPL or commercial terms, which would affect the project’s pending license choice. The alternative PDFBox fork has a small release history and modifies PDF encryption handling, which is outside this phase. [OpenPDF Android compatibility](https://github.com/LibrePDF/OpenPDF/wiki/Android-support), [MuPDF Android licensing](https://mupdf.readthedocs.io/en/1.28.7/guide/using-with-android.html), [PDFBox fork](https://github.com/idineshgovind/PdfBox-Android)

### Phase 3 validation on 15 December 2026

- The debug and test APKs built successfully. All six host unit tests and 19 instrumentation tests passed. The Android suite ran on the API 36 emulator in airplane mode with Wi-Fi off.
- Synthetic PDF tests covered malformed and encrypted inputs, including empty-user-password encryption, mixed page sizes, a 180-page input, the page-count limit, selectable text after structural editing, page rotation and deletion, image exports through the isolated renderer, split ZIP saving and unchanged input bytes. API 26 compatibility follows the selected APIs and dependency requirements and was not exercised on hardware or an emulator.
- APK signature verification passed. The packaged permission dump contained no internet or network-state permission.
- In a system-picker smoke test, a four-page synthetic PDF with mixed page sizes was opened, its second page was dragged above the first, and the new PDF was saved through Android. The exported page order and dimensions matched the editor, and the original stayed byte-identical.

## Phase 4 offline document scanner

- Added CameraX live preview, edge overlay, manual capture, optional automatic capture and flash modes on cameras with a flash unit. The analyzer samples the shared viewport. The editor checks the saved photo again after EXIF orientation is applied. A missed boundary starts with the full image, and the editor offers draggable handles and corner-position sliders.
- The scanner accepts one or more local JPG, PNG or WebP photos through Android's document picker. Captured and imported pages use the same editing flow. Users can correct perspective, rotate, select color, grayscale, black and white or enhanced contrast, reduce shadows, reorder pages and preview them before export.
- JPG and PNG exports can be saved individually or as an ordered ZIP. PDF export embeds each corrected page as a JPEG and preserves its proportions. Save uses Android's create-document picker. Captures, staged imports and intermediate files are kept in private cache. Cancellation clears incomplete working outputs. Camera permission is requested when opening the camera, and gallery import remains available after denial or camera failure.
- A session holds up to 30 pages, with 48 MiB per source, 160 MiB across sources and a 64-megapixel input limit. Exports have a 2400-pixel longest edge and a 192 MiB aggregate image-output limit. Encoding processes one page at a time. ZIP packaging and PDF scratch storage can require additional private cache space.
- Selected CameraX 1.5.3 and the official OpenCV 4.12.0 Android AAR. The resolved OpenCV AAR matched Maven Central's published SHA-256 `f71846a313388d9da667a59be1e921669fcf792d1ba264b3898253ca789bc3f0`. OpenCV loads locally and the scanner uses its pixel-processing APIs. The APK packages native libraries for arm64-v8a, armeabi-v7a, x86 and x86_64. The Apache 2.0 license and Android native dependency notices are included. [OpenCV Android distribution](https://opencv.org/opencv4android-usage-models/) · [OpenCV artifact](https://central.sonatype.com/artifact/org.opencv/opencv/4.12.0) · [Third-party notices](../THIRD_PARTY_NOTICES.md)

### Phase 4 validation on 16 December 2026

- The debug and Android test APKs built with JDK 17 and Android SDK 36. Eight host unit tests and 24 Android instrumentation tests passed. The Android suite ran on an API 36 x86_64 emulator in airplane mode with Wi-Fi and mobile data disabled.
- Synthetic cases exercised quadrilateral detection in upright and rotated frames, manual corner correction, perspective and 90° rotation, grayscale and adaptive black and white, contrast and shadow reduction, ordered JPG/PNG and PDF exports, source preservation, cancellation cleanup, a 14.4-megapixel input, and the 30-page limit. The installed-permissions test checked both internet and network-state permission.
- The debug APK passed signature and 16 KiB ZIP alignment verification. Its permission dump listed camera and the app's signature-scoped dynamic receiver permission. The merged release manifest also excluded internet and network-state permissions.
- The emulator showed the permission-denial message and kept gallery import available. After granting permission, the live preview streamed, the flash control cycled through all three modes, and a manual capture opened in the corner editor. Automatic-capture timing and edge stability were covered by host tests.
- No physical handset was attached. Physical preview and capture latency, live automatic shutter behavior, edge tracking under glare and motion, flash illumination, focus and exposure, device-specific orientation behavior, and camera interruption and recovery remain unverified. API 26 and low-memory hardware also remain unverified.
- A system-picker smoke test imported two synthetic images, opened the corrected preview, moved the first page later, and saved a two-page PDF through Android. The saved PDF contained the portrait page first and the landscape page second. Both input files stayed byte-identical. The selected export page remained open when the emulator rotated to landscape. Discarding the session left its private cache empty.
- Release APK assembly and lint were stopped under host memory pressure. The debug APK and Android tests were rebuilt and verified separately.
