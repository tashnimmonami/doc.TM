# Offline conversions and workflows

The Convert catalog includes UTF-8 TXT to PDF, UTF-8 Markdown to PDF, and batch image conversion. A run outputs one PDF or image per source. With multiple results, the workspace also offers a ZIP. All outputs require an explicit save or share action.

| Input | Output | Supported behavior |
| --- | --- | --- |
| UTF-8 TXT | A4 PDF | Optional UTF-8 byte-order mark, wrapped monospaced text and pagination |
| UTF-8 Markdown | A4 PDF | CommonMark headings, paragraphs, emphasis, ordered and bullet lists, quotes, horizontal rules, code and inline link labels with their addresses as text. Image alt text is printed. HTML is printed as inert source. External links and images never load. Markdown extensions such as GFM tables are outside this converter. |
| Static JPEG, PNG or WebP, BMP or GIF | JPEG, PNG or WebP | JPEG uses a white matte for transparency. GIF conversion takes the first frame, including for animations. Android's bitmap decoder selects compatible BMP and GIF variants. |
| Static JPEG, PNG or WebP | PDF | The existing Images to PDF tool places images on ordered pages. |
| PDF | JPEG, PNG or WebP | The existing PDF to images tool renders selected pages through Android PdfRenderer in the isolated service. |

Text and Markdown files have a 256 KiB per-file input limit and a 160-page per-result limit. Image workflows accept up to 30 inputs, each up to 48 MiB. The BMP and GIF decoder path also caps dimensions at 8,192 pixels per side and 12 megapixels before decoding. PDFs are limited to eight files, 64 MiB each and 128 MiB combined. Combined PDFs are limited to 250 pages, and searchable results use the OCR limit of 100 pages per PDF. Batch output is capped at 192 MiB plus ZIP overhead.

Extracted text from Android-generated PDFs can use Unicode ligature characters where the display font joins letters. Unicode compatibility normalization expands those characters for plain-text comparisons.

## Reusable workflows

- **Scan assignments** uses the camera or gallery and the existing page correction and reordering screen. The searchable export adds OCR, removes PDF metadata and runs lossless compression. Select English, Hindi or both. The regular scanner exports are also available.
- **Combine PDF pages** uses the displayed file order. Its page-only copy retains page graphics and selectable text and omits interactive annotations, forms, bookmarks and attachments. Searchable text, metadata removal and compression can run on the combined PDF automatically.
- **Process PDFs separately** applies a shared sequence to each file. The order is searchable text, metadata removal, then compression. Searchable runs use only lossless compression. Other runs can explicitly allow rasterizing pages if lossless optimization cannot reach the maximum bytes. A failed file or impossible limit discards the unfinished batch. Signed or encrypted PDFs require individual review.
- **Application photographs** and **Signature images** center-crop the imported photos or signature images to match requested dimensions, resize, and encode to JPG, PNG or WebP without copying source metadata. Dimensions and maximum bytes can be customized. A signature image is a picture, with no cryptographic identity verification.

The workflow screen can save up to 24 named recipes. The catalog can store favorite tool identifiers. These settings contain no documents, recognized text, file locations or passwords. All staged files, OCR data, previews and intermediates stay in private cache. Intermediate products are deleted when the run succeeds, fails or is cancelled. Available results and staged inputs stay in the active workspace until discarded or replaced. After an interrupted process, startup cleanup removes inactive working files.

## Dependency and Office evaluation

Markdown uses commonmark-java 0.33.0 (BSD 2-Clause). The Maven Central JAR matched SHA-256 `9f92ba931b9318d091f3491291858eb61b518b0b554cb79520cf645d55c3b533`. The app uses only the parser and walks its syntax tree with bounded block and inline nesting. Android lays out styled text and writes the PDF. The app includes neither a Markdown browser nor JavaScript, a resource resolver, or an HTML renderer. [Upstream library and license](https://github.com/commonmark/commonmark-java) · [Maven Central artifact](https://central.sonatype.com/artifact/org.commonmark/commonmark/0.33.0) · [Android bitmap format support](https://developer.android.com/media/platform/supported-formats)

Office conversion remains unavailable. LibreOfficeKit is a viable full-layout engine and the Android Viewer already demonstrates on-device rendering. Integration would add a native office suite and require ABI and minimum-API validation, font and layout fidelity checks across word-processing, spreadsheet and presentation formats, maintenance and licensing review, and isolation of untrusted documents and active content. Apache POI can read and write Office structures but does not supply a production Android renderer for full document layout. Extracting text or rendering a partial substitute would lose important layout and formatting. No Office format is advertised or silently converted. [LibreOffice Android architecture](https://docs.libreoffice.org/android.html) · [LibreOffice Viewer capabilities](https://blog.documentfoundation.org/blog/2023/11/24/libreoffice-viewer-app-for-android/) · [Apache POI overview](https://poi.apache.org/)
