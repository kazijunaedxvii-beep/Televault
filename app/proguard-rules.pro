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

# Keep Firebase ComponentRegistrars (used by Firebase AI Logic / App Check)
-keep class * implements com.google.firebase.components.ComponentRegistrar {
    public <init>();
}

# Keep Room generated database implementations safe under R8
-keep class * extends androidx.room.RoomDatabase
-dontwarn androidx.room.paging.**
-dontwarn androidx.media3.**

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
