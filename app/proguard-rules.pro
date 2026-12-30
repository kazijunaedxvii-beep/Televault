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

# Keep ML Kit Text Recognition (Latin) bundled classes
-keep class com.google.mlkit.vision.text.** { *; }
-dontwarn com.google.mlkit.vision.text.**
-keep class com.google.android.gms.internal.mlkit_vision_text_common.** { *; }
-dontwarn com.google.android.gms.internal.mlkit_vision_text_common.**
-keep class com.google.android.gms.internal.mlkit_vision_text_bundled_common.** { *; }
-dontwarn com.google.android.gms.internal.mlkit_vision_text_bundled_common.**

# Keep Tesseract4Android & Leptonica JNI classes
-keep class com.googlecode.tesseract.android.** { *; }
-keepclassmembers class com.googlecode.tesseract.android.** { *; }
-dontwarn com.googlecode.tesseract.android.**
-keep class com.googlecode.leptonica.android.** { *; }
-keepclassmembers class com.googlecode.leptonica.android.** { *; }
-dontwarn com.googlecode.leptonica.android.**
-keep class com.example.search.index.** { *; }

# Keep ML Kit Image Labeling (bundled on-device model)
-keep class com.google.mlkit.vision.label.** { *; }
-dontwarn com.google.mlkit.vision.label.**
-keep class com.google.android.gms.internal.mlkit_vision_label.** { *; }
-dontwarn com.google.android.gms.internal.mlkit_vision_label.**
-keep class com.google.android.gms.internal.mlkit_vision_label_common.** { *; }
-dontwarn com.google.android.gms.internal.mlkit_vision_label_common.**
-keep class com.google.android.gms.internal.mlkit_vision_label_bundled_common.** { *; }
-dontwarn com.google.android.gms.internal.mlkit_vision_label_bundled_common.**

# Keep Google Takeout import worker, entities, and sidecar matcher
-keep class com.example.takeout.** { *; }

# Keep Google Cast SDK, MediaRouter, OptionsProvider, and local Cast server
-keep class com.example.cast.** { *; }
-keep class com.google.android.gms.cast.** { *; }
-dontwarn com.google.android.gms.cast.**
-keep class androidx.mediarouter.** { *; }
-dontwarn androidx.mediarouter.**
-keep class * implements com.google.android.gms.cast.framework.OptionsProvider {
    public <init>();
}
