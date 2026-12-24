// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
  alias(libs.plugins.android.application) apply false
  alias(libs.plugins.kotlin.compose) apply false
  alias(libs.plugins.kotlin.serialization) apply false
  alias(libs.plugins.google.devtools.ksp) apply false
  alias(libs.plugins.secrets) apply false
  alias(libs.plugins.google.services) apply false
  alias(libs.plugins.hilt.android) apply false
}

val copyApkToBuildOutputs by tasks.registering(Copy::class) {
  dependsOn(":app:assembleDebug")
  from(layout.projectDirectory.file("app/build/outputs/apk/debug/app-debug.apk"))
  into(layout.projectDirectory.dir(".build-outputs"))
}

val copyApkToDownload by tasks.registering(Copy::class) {
  dependsOn(":app:assembleDebug")
  from(layout.projectDirectory.file("app/build/outputs/apk/debug/app-debug.apk"))
  into(layout.projectDirectory.dir("APK_DOWNLOAD"))
}

tasks.register("exportDebugApks") {
  dependsOn(copyApkToBuildOutputs, copyApkToDownload)
}
