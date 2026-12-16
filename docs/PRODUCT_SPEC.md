# Product specification

docᵀᴹ is a free, offline-first Android document and image toolkit. Use dark native Compose surfaces, a lowercase pink doc wordmark and raised electric-lime TM. The home screen opens six categories directly and supports an optional local display name. Settings, search, About, Privacy and third-party licenses remain available without an account.

Every processing tool should select or capture local files, preview input, accept processing options, show measurable progress when available, report measured output and give users explicit save, share and discard actions. Preserve inputs. Use app-private temporary storage with cleanup on completion, cancellation or a subsequent launch after interruption.

The core image editor accepts static JPG, PNG and WebP. Image exports are JPG, PNG and WebP. Images-to-PDF supports ordered pages, A4, A5, Letter, Legal or image proportions and a margin setting. For PNG and WebP, the app preserves transparency. JPG and PDF use white behind transparent areas. Crop with centered presets or trim each edge in the live preview. Resize by width, height or percentage to preserve proportions, or unlock the aspect ratio for exact dimensions. Batch resizing and compression accept up to 30 images with shared settings and let users export each result or all results as a ZIP.

Existing PDFs can be viewed, combined, split, and exported as pages or images. The page organizer supports extraction, deletion, duplication, rotation and drag-to-reorder. Page edits preserve drawing streams and create a new PDF. Encrypted input is outside Phase 3.

The scanner supports CameraX preview, manual capture and optional automatic capture when document edges remain steady. Users can import local photos, edit corners, rotate and enhance pages, reorder a multi-page scan and preview before exporting JPG, PNG or PDF. Multi-page image exports can be saved individually or together as a ZIP. The camera is optional for imported photos.

Image compression and Form Ready accept inclusive minimum and maximum file sizes, exact pixel dimensions and custom aspect ratios. Form Ready includes starting settings for photos, signatures and documents. It can export a document photo as a one-page PDF or prepare an existing PDF. Users can save named requirements locally and see before-and-after previews, measured bytes, dimensions and the percentage change.

PDF compression starts with lossless optimization that preserves page content and selectable text. Users may allow lossy page rasterization when the size limits require it. Each export must pass the requested checks before the app offers Save or Share. If the available settings cannot meet the requested bounds, the app reports the conflict.

The OCR workspace recognizes printed English and Hindi from images and scanned PDFs with bundled models. Users can edit recognized text, copy it, or save a UTF-8 TXT file. Searchable PDFs add invisible OCR text while preserving existing PDF page drawings and geometry. Recognition accuracy and output behavior are documented in [Offline OCR](OCR.md).

Advanced PDF tools support comments, text watermarks, page numbers, handwritten marks, compatible AcroForms, crop and canvas resizing, flattening, metadata inspection and removal, AES-256 protection and owner-authorized password removal. [Advanced PDF and privacy](ADVANCED_PDF.md) describes supported inputs and output behavior.

The catalog supports search and optional local favorites. Offline conversions add UTF-8 text and Markdown to PDF, plus BMP and GIF first-frame input for batch image conversion. Users can process multiple files, combine PDFs, scan assignments, prepare photos and signatures, and save reusable settings for compatible chains of OCR, metadata removal and compression. Intermediates stay in private cache and only completed runs offer Save or Share. See [Offline conversions and workflows](CONVERSIONS_WORKFLOWS.md) for compatibility and Office conversion research. Special formats and redaction require validated fidelity and safety before implementation.
