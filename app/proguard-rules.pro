# The prebuilt OpenCV and Tesseract JNI bridges look up classes and members by name.
-keep class org.opencv.core.** { *; }
-keep class org.opencv.imgproc.** { *; }
-keep class org.opencv.android.** { *; }
-keep class com.googlecode.tesseract.android.** { *; }
-keep class com.googlecode.leptonica.android.** { *; }

# PDFBox registers Bouncy Castle lazily. JCA resolves implementations from provider names.
-keep class org.bouncycastle.jce.provider.BouncyCastleProvider { *; }
-keep class org.bouncycastle.jcajce.provider.** { *; }
-keep class org.bouncycastle.jce.provider.** { *; }

# The optional PDFBox JPX decoder checks for its adapter before use. docᵀᴹ
# preserves existing JPX streams where possible and does not encode JPEG 2000.
-dontwarn com.gemalto.jp2.JP2Decoder
-dontwarn com.gemalto.jp2.JP2Encoder

# Bouncy Castle's LDAP certificate stores use Java SE JNDI. The offline PDF
# operations do not request those stores, and Android does not provide JNDI.
-dontwarn javax.naming.NamingEnumeration
-dontwarn javax.naming.NamingException
-dontwarn javax.naming.directory.Attribute
-dontwarn javax.naming.directory.Attributes
-dontwarn javax.naming.directory.DirContext
-dontwarn javax.naming.directory.InitialDirContext
-dontwarn javax.naming.directory.SearchControls
-dontwarn javax.naming.directory.SearchResult
