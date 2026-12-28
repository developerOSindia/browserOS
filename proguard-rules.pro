# Keep Media3, LlamaCpp JNI, and WebView bridges safe under R8 release shrinking
-keep class org.nehuatl.llamacpp.** { *; }
-keep class io.github.ljcamargo.** { *; }
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-dontwarn kotlin.**
-dontwarn androidx.media3.**
