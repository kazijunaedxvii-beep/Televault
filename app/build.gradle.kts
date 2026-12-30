import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.secrets)
  alias(libs.plugins.google.services)
  alias(libs.plugins.hilt.android)
}

android {
  namespace = "com.example"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.aistudio.televault.kjqmwx"
    minSdk = 26
    targetSdk = 36
    versionCode = 5
    versionName = "1.4.0"

    val nowUtc = ZonedDateTime.now(ZoneOffset.UTC)
    val buildTimestampUtc = nowUtc.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'"))
    val buildIdTag = "TV-1.4.0-b5-" + nowUtc.format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))
    buildConfigField("String", "BUILD_TIMESTAMP", "\"$buildTimestampUtc\"")
    buildConfigField("String", "BUILD_ID", "\"$buildIdTag\"")

    val envFile = rootProject.file(".env")
    val envUpdateUrl = if (envFile.exists()) {
      envFile.readLines()
        .asSequence()
        .map { it.trim() }
        .firstOrNull { it.startsWith("APP_UPDATE_URL=") && !it.startsWith("#") }
        ?.substringAfter("APP_UPDATE_URL=")
        ?.trim()
        ?.removeSurrounding("\"")
        ?.removeSurrounding("'")
        .orEmpty()
    } else ""
    val appUpdateUrl = (System.getenv("APP_UPDATE_URL")?.trim()?.takeIf { it.isNotEmpty() } ?: envUpdateUrl)
      .replace("\\", "\\\\")
      .replace("\"", "\\\"")
    buildConfigField("String", "APP_UPDATE_URL", "\"$appUpdateUrl\"")

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    ndk {
      abiFilters.addAll(setOf("arm64-v8a", "x86_64"))
    }
  }

  // Do not remove or modify these signingConfigs. They are necessary for building, installing,
  // and updating Android apps in AI Studio.
  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword = System.getenv("STORE_PASSWORD")
      keyAlias = "upload"
      keyPassword = System.getenv("KEY_PASSWORD")
    }
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isCrunchPngs = true
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      // Changed to built-in "debug" signing config so no external keystore file is needed
      signingConfig = signingConfigs.getByName("debug")
    }
    debug {
      isMinifyEnabled = false
      isShrinkResources = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      signingConfig = signingConfigs.getByName("debug")
    }
  }
  packaging {
    jniLibs {
      useLegacyPackaging = true
    }
  }
  androidResources {
    noCompress += listOf("tflite", "traineddata")
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  testOptions {
    unitTests {
      isIncludeAndroidResources = true
      all {
        val offlineRobolectricDir = file("/home/appuser/.m2/repository/org/robolectric/android-all-instrumented/16-robolectric-13921718-i7")
        if (offlineRobolectricDir.exists()) {
          it.systemProperty("robolectric.offline", "true")
          it.systemProperty("robolectric.dependency.dir", offlineRobolectricDir.absolutePath)
        }
        it.testLogging {
          events("failed")
          exceptionFormat = TestExceptionFormat.FULL
          showExceptions = true
          showCauses = true
          showStackTraces = true
        }
      }
    }
  }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  ignoreList.add("FIREBASE_APPCHECK_DEBUG_TOKEN")
  ignoreList.add("APP_UPDATE_URL")
}

googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN }

dependencies {
  implementation(platform(libs.androidx.compose.bom))
  implementation(platform(libs.firebase.bom))
  implementation(libs.firebase.ai)
  implementation(libs.firebase.appcheck.recaptcha)
  implementation(libs.firebase.appcheck.debug)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.core.splashscreen)
  implementation(libs.androidx.biometric)
  implementation(libs.androidx.exifinterface)
  implementation(libs.androidx.fragment)
  implementation(libs.okhttp)
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.documentfile)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  implementation(libs.androidx.room.paging)
  implementation(libs.androidx.paging.runtime.ktx)
  implementation(libs.androidx.paging.compose)
  implementation(libs.coil.compose)
  implementation(libs.coil.video)
  implementation(libs.coil.gif)
  implementation(libs.hilt.android)
  implementation(libs.androidx.hilt.navigation.compose)
  implementation(libs.androidx.hilt.work)
  implementation(libs.androidx.work.runtime.ktx)
  implementation(libs.androidx.media3.exoplayer)
  implementation(libs.androidx.media3.session)
  implementation(libs.androidx.media3.ui)
  implementation(libs.kotlinx.serialization.json)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.tdlib.android.core)
  implementation(libs.haze)
  implementation(libs.mlkit.face.detection)
  implementation(libs.mlkit.text.recognition)
  implementation(libs.mlkit.image.labeling)
  implementation(libs.tesseract4android)
  implementation(libs.litert)
  implementation(libs.androidx.palette.ktx)
  implementation(libs.play.services.cast.framework)
  implementation(libs.androidx.mediarouter)

  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.androidx.work.testing)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  "ksp"(libs.androidx.room.compiler)
  "ksp"(libs.hilt.compiler)
  "ksp"(libs.androidx.hilt.compiler)
}
