# Keep Vosk and JNA native bindings intact for release builds
-keep class org.vosk.** { *; }
-dontwarn org.vosk.**

-keep class com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.Structure { *; }
-dontwarn com.sun.jna.**

-keepattributes Signature,InnerClasses,EnclosingMethod
