-keepattributes *Annotation*
-keep class com.alssaedy.teledrive.data.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**
-keepclassmembers class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
