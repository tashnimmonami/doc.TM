# Privacy

docᵀᴹ performs processing on-device. The app manifest removes internet and network-state permissions during manifest merging. The packaged app must also be checked before distribution. The app has no account, analytics, ads, cloud clients or automatic history. Android backup and device-transfer rules exclude persisted application files.

The app asks Android’s Storage Access Framework for read access to selected source files and write access to a new save destination. It requests local-only providers. A provider or receiving app may have its own cloud behavior. Explicit Share uses a short-lived URI grant for the selected generated output only. Recipients can copy shared files. Keep a shared result open until the recipient has finished reading it.

Private cache holds temporary sources and results. Replacing a source, retrying, discarding or leaving the tool releases the associated files. Startup and the Settings action prune inactive sessions. Android can also evict cache files. Saved copies remain at the destination selected by the user.

The app keeps only an optional display name and tool defaults in local preferences. Re-encoding image pixels does not copy imported EXIF or GPS tags. Visible content remains in the resulting image.

Opening the scanner camera requests Android camera permission. The app processes preview frames in memory and keeps captured photos only in its private working session. Importing existing photos through the system picker works with camera permission denied.

OCR reads bundled models and processes rendered pixels offline. Recognized text and edits stay in memory and working PDFs stay in private cache until the user saves. TXT and PDF use the local-only system picker. Clipboard copying is user-initiated and marks the clip sensitive. Android keyboards and apps that receive clipboard text have their own privacy behavior.
