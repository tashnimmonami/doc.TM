# Testing

Unit tests cover resize geometry, crop ratios, format recognition and cache cleanup. Android tests cover output size and format, EXIF orientation and metadata removal, PDF order, malformed images, impossible size limits and installed permissions.

Use an API 26 or newer device or emulator. Start with a fresh install in airplane mode. Use synthetic static JPG, PNG and WebP samples. Exercise the system picker, source preview, tool options, cancellation, output preview, explicit Save, Share and Discard. Check exported files, original checksums and temporary file cleanup. Review the merged manifest and the permissions of the actual APK.

For release readiness, test API 26 hardware or an emulator, low-memory conditions, large files, landscape, tablets, enlarged fonts and TalkBack. Record the device, API level and test outcomes in [Progress](PROGRESS.md).
