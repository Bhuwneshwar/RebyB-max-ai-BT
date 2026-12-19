# Keep Vosk and JNA native bindings intact for release builds
-keep class org.vosk.** { *; }
-dontwarn org.vosk.**

-keep class com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.Structure { *; }
-dontwarn com.sun.jna.**

-keep class com.k2fsa.sherpa.onnx.** { *; }
-dontwarn com.k2fsa.sherpa.onnx.**

-keep class com.github.csukuangfj.piper.phonemize.** { *; }
-dontwarn com.github.csukuangfj.piper.phonemize.**

-keepattributes Signature,InnerClasses,EnclosingMethod
