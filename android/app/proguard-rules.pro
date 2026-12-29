-keepattributes *Annotation*
-keep class com.alssaedy.teledrive.data.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**
-keep class org.schabi.newpipe.extractor.** { *; }
-dontwarn org.schabi.newpipe.extractor.**
-keep class org.mozilla.javascript.** { *; }
-dontwarn org.mozilla.javascript.**
-dontwarn org.mozilla.classfile.**
-dontwarn org.jsoup.**
-dontwarn com.grack.nanojson.**
-dontwarn javax.annotation.**
-keepclassmembers class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# PDFBox-Android (keep resource loaders/fonts while allowing R8 to aggressively shrink unused code)
-keep class com.tom_roush.pdfbox.android.** { *; }
-dontwarn com.tom_roush.pdfbox.**
-dontwarn com.tom_roush.fontbox.**
-dontwarn com.tom_roush.harmony.**
-dontwarn java.awt.**
-dontwarn javax.imageio.**
