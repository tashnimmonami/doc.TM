# Architecture

The single Android application module uses Compose, Navigation Compose, lifecycle-scoped ViewModels, StateFlow and Preferences DataStore. The tool registry maps available operations to categories and keeps future capabilities out of search.

`data` owns picker contracts, bounded stream copies, destination checks and private cache sessions. `processing` validates image signatures and dimensions, calculates geometry, applies EXIF orientation, encodes measured results and creates PDFs. `ui` owns presentation, navigation state and job coordination. Engines accept private files and data classes so test fixtures can run without Compose.

A tool destination owns its session. Inputs and results survive configuration changes in the ViewModel. Leaving the destination closes the session after pending work finishes or cancels. The next launch prunes interrupted sessions. Process death discards unsaved work. One in-flight job per tool prevents overlapping changes. Tools run decoding and encoding off the main thread.

PDF creation from images uses Android PdfDocument and samples image pages sequentially. Page-size presets include original proportions, A4, A5, Letter and Legal. Imported PDF viewing and raster export use Android PdfRenderer in a non-exported isolated service. The service receives seekable file descriptors for private staged input and individual outputs. It opens one page at a time and retains at most one renderer. The app loads visible thumbnails on demand and bounds its thumbnail cache.

PDFBox-Android parses and copies drawing streams and page resources for PDF edits. It uses bounded scratch storage in the app process and writes a new document. ZIP outputs are packaged after each constituent output has been produced and validated by its writer. Cancelling a job leaves the staged input available and removes the working outputs. PDF parsing and native rendering can finish their current operation before cancellation takes effect.
