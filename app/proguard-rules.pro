# ProGuard / R8 rules for PureScale
-keepattributes *Annotation*,SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Strip verbose and debug logs in R8 release builds while retaining warnings and errors.
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

# Preserve native entry point names and JNI reflection callback targets.
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

-keep @androidx.annotation.Keep class com.example.dsp.NativeEngine {
    *;
}

-keepclassmembers class com.example.dsp.NativeEngine {
    <methods>;
}

-keep @androidx.annotation.Keep interface com.example.dsp.NativeEngine$ProgressListener {
    void onProgress(float);
}

-keepclassmembers class * implements com.example.dsp.NativeEngine$ProgressListener {
    void onProgress(float);
}
