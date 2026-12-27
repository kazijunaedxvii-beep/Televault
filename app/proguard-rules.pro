# Keep line numbers & annotations for crash diagnostics, Room, Hilt, and Serialization
-dontobfuscate
-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod

# Keep TDLib JNI and generated schema classes (loaded via native FindClass)
-keep class org.drinkless.tdlib.** { *; }
-keepclassmembers class org.drinkless.tdlib.** { *; }
-dontwarn org.drinkless.tdlib.**

# Keep Kotlinx Serialization models & Navigation Compose type-safe routes
-keep @kotlinx.serialization.Serializable class com.example.** { *; }
-keepclassmembers @kotlinx.serialization.Serializable class com.example.** { *; }
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.example.**$$serializer { *; }
-keepclassmembers class com.example.** {
    *** Companion;
}
-keepclasseswithmembers class com.example.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep WorkManager HiltWorker subclasses
-keep class * extends androidx.work.ListenableWorker { *; }
-keep class * extends androidx.work.CoroutineWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep @androidx.hilt.work.HiltWorker class * { *; }
-keep class com.example.backup.** { *; }
-keep class com.example.people.** { *; }

# Keep bundled ML Kit Face Detection & internal Firebase registrars
-keep class com.google.mlkit.** { *; }
-dontwarn com.google.mlkit.**
-keep class com.google.android.gms.internal.mlkit_vision_face.** { *; }
-dontwarn com.google.android.gms.internal.mlkit_vision_face.**
-keep class com.google.android.gms.internal.mlkit_vision_face_bundled.** { *; }
-dontwarn com.google.android.gms.internal.mlkit_vision_face_bundled.**
-keep class com.google.android.gms.vision.** { *; }
-dontwarn com.google.android.gms.vision.**
-keep class com.google.android.odml.** { *; }
-dontwarn com.google.android.odml.**
-keepclassmembers class * {
    @com.google.mlkit.** <methods>;
}
-keep class * implements com.google.firebase.components.ComponentRegistrar {
    public <init>();
}

# Keep LiteRT / TensorFlow Lite JNI Interpreter classes
-keep class com.google.ai.edge.litert.** { *; }
-dontwarn com.google.ai.edge.litert.**
-keep class org.tensorflow.lite.** { *; }
-keepclassmembers class org.tensorflow.lite.** { *; }
-dontwarn org.tensorflow.lite.**
