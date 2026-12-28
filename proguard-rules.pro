# Keep Media3, LlamaCpp JNI, and WebView bridges safe under R8 release shrinking
-keep class org.nehuatl.llamacpp.** { *; }
-keep class io.github.ljcamargo.** { *; }
-keep class androidx.media3.exoplayer.** { *; }
-keep class androidx.media3.extractor.** { *; }
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
-dontwarn kotlin.**
-dontwarn androidx.media3.**
