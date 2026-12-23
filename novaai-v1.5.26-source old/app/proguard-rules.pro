# Nova AI release rules
-keepattributes Signature, InnerClasses, EnclosingMethod
-keepattributes *Annotation*
# Room
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-keep @androidx.room.Entity class *
-dontwarn androidx.room.paging.**
# Firebase / Credential Manager (reflection-ভিত্তিক অংশ)
-keep class com.google.firebase.** { *; }
-keep class com.google.android.libraries.identity.** { *; }
-dontwarn com.google.firebase.**
# TensorFlow Lite JNI
-keep class org.tensorflow.lite.** { *; }

-keep class ai.onnxruntime.** { *; }
