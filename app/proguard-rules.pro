# PDFBox-Android reflects over COS/font classes and ships resource bundles.
-keep class com.tom_roush.pdfbox.** { *; }
-keep class com.tom_roush.fontbox.** { *; }
-keep class com.tom_roush.harmony.** { *; }
-dontwarn com.tom_roush.**
-dontwarn org.apache.**
-dontwarn javax.**
-dontwarn java.awt.**

# Tesseract4Android JNI bridge.
-keep class cz.adaptech.tesseract4android.** { *; }
-keepclasseswithmembernames class * { native <methods>; }

# Kotlin coroutines / Compose defaults are handled by consumer rules.
