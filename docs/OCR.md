# Offline OCR and searchable PDFs

## Engine review

- Tesseract4Android 4.9.0 packages Tesseract 5.5.1 and Leptonica 1.85.0. The Apache 2.0 wrapper supports Android API 21 and later and includes native code for the app’s four ABIs. Its hOCR entry point supports progress and cancellation, and its result iterator supplies word bounds. The app pins the JitPack artifact and limits that repository to this module. [Tesseract4Android release](https://github.com/adaptech-cz/Tesseract4Android/releases/tag/4.9.0) · [Android wrapper and license](https://github.com/adaptech-cz/Tesseract4Android/tree/4.9.0)
- The wrapper also bundles older Leptonica and libpng code. Published issues include bugs in Leptonica’s stream import and libpng’s decoding paths. The app supplies only bounded, decoded grayscale pixels to OCR. Its Android image path handles encoded photos, and the existing isolated PDF renderer rasterizes PDF pages. Tesseract initializes with packaged models after a SHA-256 check. These input restrictions reduce exposure. Native OCR still runs in the app process. [Leptonica advisory](https://bugzilla.redhat.com/show_bug.cgi?id=2598984) · [libpng advisories](https://github.com/pnggroup/libpng/security/advisories)
- ML Kit provides bundled Latin and Devanagari recognition for Android. Its terms cover a proprietary SDK and models. Google documents local image and result processing as well as SDK service and metrics traffic. This app uses the open-source engine to avoid that SDK traffic and keep the recognition boundary auditable. [Bundled ML Kit recognition](https://developers.google.com/ml-kit/vision/text-recognition/v2/android) · [ML Kit terms and privacy](https://developers.google.com/ml-kit/terms)
- PaddleOCR PP-OCRv5 Mobile has English and Devanagari models and documents an Android deployment path. The Apache 2.0 project is a viable offline alternative. The mobile pipeline adds a detector, recognizer and native inference runtime that would each require version, ABI and redistribution review. [PaddleOCR license](https://github.com/PaddlePaddle/PaddleOCR/blob/main/LICENSE) · [Android deployment](https://github.com/PaddlePaddle/PaddleOCR/blob/main/docs/version3.x/inference_deployment/cross_platform/android_deployment.en.md) · [Supported languages](https://github.com/PaddlePaddle/PaddleOCR/blob/main/docs/version3.x/algorithm/PP-OCRv5/PP-OCRv5_multi_languages.en.md)

## Bundled files

| File | SHA-256 |
| --- | --- |
| Tesseract4Android 4.9.0 AAR | `bce5d6413a1a5ae3d7240033fbbc851ba3217d0a08d9769400e17a077f42cb2a` |
| English traineddata | `7d4322bd2a7749724879683fc3912cb542f19906c83bcc1a52132556427170b2` |
| Hindi traineddata | `4c73ffc59d497c186b19d1e90f5d721d678ea6b2e277b719bee4e2af12271825` |
| Noto Sans Regular | `b85c38ecea8a7cfb39c24e395a4007474fa5a4fc864f6ee33309eb4948d232d5` |
| Noto Sans Devanagari Regular | `385e78e6359a9d88a0f243d53b1209d7548361ba2194e2b9ec779bcaa7e8949d` |

Both Apache 2.0 models come from the same pinned tessdata_fast commit. The static fonts come from a pinned Noto commit and carry the SIL Open Font License. The APK contains all four assets. [Model sources](https://github.com/tesseract-ocr/tessdata_fast/tree/87416418657359cb625c412a48b6e1d6d41c29bd) · [Font sources](https://github.com/notofonts/noto-fonts/tree/ffebf8c1ee449e544955a7e813c54f9b73848eac/hinted/ttf) · [Third-party notices](../THIRD_PARTY_NOTICES.md)

## Operation and accuracy

- Choose English, Hindi or both. OCR uses upright, printed text as its intended input. The app converts rendered pixels to grayscale and can stretch contrast before recognition. Small type, blur, skew, low contrast, unusual fonts, mixed scripts and multi-column layouts can cause character or reading-order errors. Review the text before using it. Handwriting recognition and table reconstruction have no dedicated implementation or validation.
- Recognized text is editable by page in memory. The copy action copies one page. TXT exports include edits and preserve page sequence with blank lines between pages. The searchable PDF uses the original recognized words and positions, so editing the review text does not change that PDF. The invisible layer stores Unicode text, with question marks for recognized glyphs outside the bundled fonts’ coverage.
- For a scanned PDF, the app renders one page at a time and appends invisible text to the existing page. It keeps the visible PDF content, crop, rotation and page size. Pages that already have selectable text retain it without an added OCR layer. This page-level rule can leave image regions on partly searchable pages without OCR. Signed PDFs can be read and exported as TXT, but the app omits a rewritten PDF to preserve the source signature.
- The OCR workspace accepts one source, up to 100 PDF pages, 64 MiB per PDF or 48 MiB per image. OCR rasters are capped at 2400 pixels on their longest side. The app checks page geometry and text extraction before enabling searchable PDF save. A native recognition call can take time to reach its cancellation callback.
- Models, rendered pages and intermediate files use the private session cache. The app has no network permission. Copying puts text on the Android clipboard, and Save uses the system’s local-only document picker. The app marks clipboard content sensitive and disables editor personalization and text classification. User-selected keyboards, clipboard recipients and document providers are separate Android components.
