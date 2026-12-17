# QA28 shrink: keep reflection / JNI / serialization surfaces
-keep class app.iduanju.** { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class com.wang.harlon.quickjs.** { *; }
-keep class dev.wang.harlon.quickjs.** { *; }
-keep class org.jellyfin.** { *; }
-keep class androidx.media3.** { *; }
-keepattributes Signature, InnerClasses, EnclosingMethod, *Annotation*
-dontwarn org.mozilla.javascript.**
-dontwarn com.wang.harlon.quickjs.**
