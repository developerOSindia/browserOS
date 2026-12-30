# Keep LlamaCpp JNI runtime safe under R8 release shrinking (Media3 ships consumer rules)
-keep class org.nehuatl.llamacpp.** { *; }
-keep class io.github.ljcamargo.** { *; }
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
-dontwarn kotlin.**
