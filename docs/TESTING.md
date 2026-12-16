# Testing

Unit tests cover resize geometry, crop ratios, format recognition and cache cleanup. Android tests cover output size and format, EXIF orientation and metadata removal, PDF order, malformed images, impossible size limits and installed permissions.

Use an API 26 or newer device or emulator. Start with a fresh install in airplane mode. Use synthetic static JPG, PNG and WebP samples. Exercise the system picker, source preview, tool options, cancellation, output preview, explicit Save, Share and Discard. Check exported files, original checksums and temporary file cleanup. Review the merged manifest and the permissions of the actual APK.

For release readiness, test API 26 hardware or an emulator, low-memory conditions, large files, landscape, tablets, enlarged fonts and TalkBack. Record the device, API level and test outcomes in [Progress](PROGRESS.md).

The [Phase 9 audit](RELEASE_AUDIT.md) records environment and verification limits. Run the production navigation and boundary tests as part of the fresh-install suite. Inspect the actual debug and release manifests, verify ZIP alignment and inspect 64-bit ELF load segments before testing on a 16 KiB Android target.

## v0.1.0 feature coverage

| Scope | Local automation |
| --- | --- |
| All tool routes, favorites, information screens and privacy boundaries | `HomeNavigationTest`, `ProductionNavigationTest`, `ProductionBoundaryTest`, `OfflineWorkflowTest` |
| Image editing, conversion, metadata and Form Ready | `ImageToolkitTest`, `TargetCompressionTest`, `TargetRequirementsTest`, `GeometryTest` |
| PDF viewing, ordering, export, compression and advanced operations | `PdfToolkitTest`, `TargetCompressionTest`, `AdvancedPdfTest` |
| Scanning and English/Hindi searchable PDFs | `ScannerTest`, `ScanGeometryTest`, `OcrToolkitTest` |
| TXT and Markdown, conversion matrix, workflow chains and reusable settings | `PhaseEightTest` |

The instrumentation suite targets debug. Exercise the optimized release APK through its normal UI and system picker after signing, with coverage focused on native scanner and OCR entry points, PDF encryption, file export and source fidelity. Use the [versioned checklist](releases/v0.1.0-checklist.md) for the physical-device and signed package matrix.

For a 16 KiB x86_64 emulator, install the SDK package `system-images;android-36;google_apis_ps16k;x86_64` and create an AVD from that image. Confirm that `adb -s <serial> shell getconf PAGE_SIZE` returns `16384`, then run the offline test helper from the [build guide](BUILD.md). Record the emulator results separately from physical ARM checks. [Android page-size testing](https://developer.android.com/guide/practices/page-sizes#test)
