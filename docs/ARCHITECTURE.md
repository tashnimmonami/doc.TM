# Architecture

The single Android application module uses Compose, Navigation Compose, lifecycle-scoped ViewModels, StateFlow and Preferences DataStore. The tool registry maps available operations to categories and keeps future capabilities out of search.

`data` owns picker contracts, bounded stream copies, destination checks and private cache sessions. `processing` validates image signatures and dimensions, calculates geometry, applies EXIF orientation, encodes measured results and creates PDFs. `ui` owns presentation, navigation state and job coordination. Engines accept private files and data classes so test fixtures can run without Compose.

A tool destination owns its session. Inputs and results survive configuration changes in the ViewModel. Leaving the destination closes the session after pending work finishes or cancels. The next launch prunes interrupted sessions. Process death discards unsaved work. One in-flight job per tool prevents overlapping changes. Tools run decoding and encoding off the main thread.

PDF creation uses Android PdfDocument and opens only its own output with PdfRenderer to measure the page count and generate a first-page preview. Source images are sampled, pages are prepared sequentially, and the pixel budget limits PDF image retention. A future PDF viewer for untrusted inputs requires a separate review of renderer isolation.
