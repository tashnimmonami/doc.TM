# Third-party notices

| Asset or component | Upstream | License |
| --- | --- | --- |
| Space Grotesk | [Google Fonts distribution](https://github.com/google/fonts/tree/main/ofl/spacegrotesk) | [SIL OFL 1.1](app/src/main/assets/licenses/space_grotesk.txt) |
| Manrope | [Google Fonts distribution](https://github.com/google/fonts/tree/main/ofl/manrope) | [SIL OFL 1.1](app/src/main/assets/licenses/manrope.txt) |
| JetBrains Mono | [Google Fonts distribution](https://github.com/google/fonts/tree/main/ofl/jetbrainsmono) | [SIL OFL 1.1](app/src/main/assets/licenses/jetbrains_mono.txt) |
| AndroidX, Compose and AndroidX testing | [Android Open Source Project AndroidX](https://cs.android.com/androidx/platform/frameworks/support) | [Apache 2.0](app/src/main/assets/licenses/apache_2.txt) |
| Tesseract4Android 4.9.0, Tesseract 5.5.1 and tessdata_fast | [Android wrapper](https://github.com/adaptech-cz/Tesseract4Android/tree/4.9.0), [models](https://github.com/tesseract-ocr/tessdata_fast/tree/87416418657359cb625c412a48b6e1d6d41c29bd) | [Apache 2.0](app/src/main/assets/licenses/tesseract_android.txt) |
| Leptonica, libpng and IJG libjpeg | [Tesseract4Android native sources](https://github.com/adaptech-cz/Tesseract4Android/tree/4.9.0/tesseract4android/src/main/cpp) | [Native component notices](app/src/main/assets/licenses/ocr_native_notices.txt) |
| Noto Sans and Noto Sans Devanagari | [Noto font distribution](https://github.com/notofonts/noto-fonts/tree/ffebf8c1ee449e544955a7e813c54f9b73848eac/hinted/ttf) | [SIL OFL 1.1](app/src/main/assets/licenses/noto_ocr.txt) |
| OpenCV 4.12.0 Android AAR | [OpenCV Android distribution](https://opencv.org/opencv4android-usage-models/) | [Apache 2.0](app/src/main/assets/licenses/opencv.txt) and [bundled native dependency notices](app/src/main/assets/licenses/opencv_android_notices.txt) |
| Kotlin, kotlinx.coroutines and related compiler tools | [Kotlin](https://github.com/JetBrains/kotlin), [kotlinx.coroutines](https://github.com/Kotlin/kotlinx.coroutines) | [Apache 2.0](app/src/main/assets/licenses/apache_2.txt) |
| Gradle Wrapper and Android Gradle Plugin | [Gradle](https://github.com/gradle/gradle), [Android build tools](https://android.googlesource.com/platform/tools/base/) | [Apache 2.0](app/src/main/assets/licenses/apache_2.txt) |
| PDFBox-Android 2.0.27.0 | [Tom Roush Android port](https://github.com/TomRoush/PdfBox-Android/tree/v2.0.27.0) | [License](app/src/main/assets/licenses/pdfbox_android_license.txt) and [notices](app/src/main/assets/licenses/pdfbox_android_notice.txt) |
| Bouncy Castle 1.87 | [Legion of the Bouncy Castle](https://www.bouncycastle.org/download/bouncy-castle-java/) | [MIT-style license](app/src/main/assets/licenses/bouncy_castle.txt) |
| commonmark-java 0.33.0 | [commonmark-java](https://github.com/commonmark/commonmark-java) | [BSD 2-Clause](app/src/main/assets/licenses/commonmark.txt) |
| Guava ListenableFuture 1.0 and AutoValue Annotations 1.6.3 | [Guava](https://github.com/google/guava), [AutoValue](https://github.com/google/auto/tree/main/value) | [Apache 2.0](app/src/main/assets/licenses/apache_2.txt) |
| Okio 3.4.0 | [Okio 3.4.0](https://github.com/square/okio/tree/parent-3.4.0) | [Apache 2.0](app/src/main/assets/licenses/apache_2.txt) |
| JetBrains Java Annotations 23.0.0 and JSpecify 1.0.0 | [Java Annotations](https://github.com/JetBrains/java-annotations), [JSpecify](https://github.com/jspecify/jspecify) | [Apache 2.0](app/src/main/assets/licenses/apache_2.txt) |
| JUnit 4 (test only) | [JUnit](https://github.com/junit-team/junit4) | [Eclipse Public License 1.0](https://www.eclipse.org/legal/epl-v10.html) |

The three variable font files are bundled unmodified with their upstream copyright and license texts. The launcher icon, folder art and line icons are original project assets. Image codecs and PDF rendering use Android platform APIs. PDF page editing uses PDFBox-Android and its Bouncy Castle dependencies. AndroidX ships native path rendering and DataStore shared-counter libraries for the packaged ABIs. The scanner bundles OpenCV Android and its native dependencies. CameraX is included under AndroidX.

The APK makes the bundled notice texts available under Settings → Open-source licenses. Review the resolved runtime dependency tree and the final signed APK’s notices before publication. The project’s own license is pending owner approval.
