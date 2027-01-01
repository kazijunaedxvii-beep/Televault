package com.example.gallery

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat

enum class GalleryPermissionState {
    FULL_GRANTED,
    PARTIAL_GRANTED,
    DENIED
}

object GalleryPermissionHelper {

    fun requiredGalleryPermissions(sdkInt: Int = Build.VERSION.SDK_INT): Array<String> = when {
        sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
        )
        sdkInt >= Build.VERSION_CODES.TIRAMISU -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO
        )
        else -> arrayOf(
            Manifest.permission.READ_EXTERNAL_STORAGE
        )
    }

    fun evaluatePermissionState(
        sdkInt: Int = Build.VERSION.SDK_INT,
        isPermissionGranted: (String) -> Boolean
    ): GalleryPermissionState {
        return if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
            val hasImages = isPermissionGranted(Manifest.permission.READ_MEDIA_IMAGES)
            val hasVideos = isPermissionGranted(Manifest.permission.READ_MEDIA_VIDEO)
            val hasVisualSelected = sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                isPermissionGranted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)

            when {
                hasImages && hasVideos -> GalleryPermissionState.FULL_GRANTED
                hasVisualSelected || hasImages || hasVideos -> GalleryPermissionState.PARTIAL_GRANTED
                else -> GalleryPermissionState.DENIED
            }
        } else {
            if (isPermissionGranted(Manifest.permission.READ_EXTERNAL_STORAGE)) {
                GalleryPermissionState.FULL_GRANTED
            } else {
                GalleryPermissionState.DENIED
            }
        }
    }

    fun checkPermissionState(context: Context): GalleryPermissionState {
        return evaluatePermissionState(Build.VERSION.SDK_INT) { permission ->
            runCatching {
                ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false)
        }
    }

    fun hasAnyMediaAccess(state: GalleryPermissionState): Boolean =
        state == GalleryPermissionState.FULL_GRANTED || state == GalleryPermissionState.PARTIAL_GRANTED

    fun canQueryImages(
        context: Context,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): Boolean = canQueryImages(sdkInt) { perm ->
        runCatching {
            ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }

    fun canQueryImages(
        sdkInt: Int,
        isPermissionGranted: (String) -> Boolean
    ): Boolean = when {
        sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ->
            isPermissionGranted(Manifest.permission.READ_MEDIA_IMAGES) ||
                isPermissionGranted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        sdkInt >= Build.VERSION_CODES.TIRAMISU ->
            isPermissionGranted(Manifest.permission.READ_MEDIA_IMAGES)
        else -> isPermissionGranted(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    fun canQueryVideos(
        context: Context,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): Boolean = canQueryVideos(sdkInt) { perm ->
        runCatching {
            ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }

    fun canQueryVideos(
        sdkInt: Int,
        isPermissionGranted: (String) -> Boolean
    ): Boolean = when {
        sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ->
            isPermissionGranted(Manifest.permission.READ_MEDIA_VIDEO) ||
                isPermissionGranted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        sdkInt >= Build.VERSION_CODES.TIRAMISU ->
            isPermissionGranted(Manifest.permission.READ_MEDIA_VIDEO)
        else -> isPermissionGranted(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    fun hasAudioAccess(
        context: Context,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): Boolean = hasAudioAccess(sdkInt) { perm ->
        runCatching {
            ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }

    fun hasAudioAccess(
        sdkInt: Int,
        isPermissionGranted: (String) -> Boolean
    ): Boolean = when {
        sdkInt >= Build.VERSION_CODES.TIRAMISU ->
            isPermissionGranted(Manifest.permission.READ_MEDIA_AUDIO)
        else -> isPermissionGranted(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    fun requiredAutoBackupPermissions(sdkInt: Int = Build.VERSION.SDK_INT): Array<String> = when {
        sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_AUDIO,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
        )
        sdkInt >= Build.VERSION_CODES.TIRAMISU -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_AUDIO
        )
        else -> arrayOf(
            Manifest.permission.READ_EXTERNAL_STORAGE
        )
    }

    fun hasFullAutoBackupMediaAccess(context: Context): Boolean {
        return checkPermissionState(context) == GalleryPermissionState.FULL_GRANTED &&
            hasAudioAccess(context)
    }

    fun openAppSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }
}
