package com.example.people.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Rect
import android.net.Uri
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import com.example.people.domain.FaceEmbeddingMath
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import kotlin.coroutines.resume
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class DetectedAlignedFace(
    val aligned112: Bitmap,
    val avatarCropPath: String?,
    val boxLeftNorm: Float,
    val boxTopNorm: Float,
    val boxRightNorm: Float,
    val boxBottomNorm: Float
)

/**
 * Bundled on-device ML Kit face detector with EXIF-aware downsampled decoding,
 * eye-line face alignment, safe 112x112 cropping, and local avatar JPEG saving.
 */
class FaceDetectionService(
    private val context: Context
) : Closeable {

    private val detector: FaceDetector by lazy {
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
            .setMinFaceSize(0.05f)
            .build()
        FaceDetection.getClient(options)
    }

    private val cropsDir: File
        get() = File(context.filesDir, CROPS_DIR_NAME).also { if (!it.exists()) it.mkdirs() }

    /**
     * Decodes a photo (from local content URI or already-cached cloud thumbnail file),
     * detects faces with ML Kit, returns aligned 112x112 crops and saved 160x160 local avatars.
     */
    suspend fun detectAndCropFaces(
        photoKey: String,
        localUriString: String?,
        cachedCloudThumbPath: String?
    ): Result<List<DetectedAlignedFace>> {
        val bitmap = try {
            decodeSampledOrientedBitmap(localUriString, cachedCloudThumbPath)
        } catch (oom: OutOfMemoryError) {
            Log.w(TAG, "OOM decoding photo $photoKey", oom)
            return Result.failure(oom)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed decoding photo $photoKey", t)
            return Result.failure(t)
        } ?: return Result.success(emptyList())

        try {
            val faces = detectFacesSuspend(bitmap).getOrElse { err ->
                return Result.failure(err)
            }
            if (faces.isEmpty()) return Result.success(emptyList())

            val width = bitmap.width.toFloat().coerceAtLeast(1f)
            val height = bitmap.height.toFloat().coerceAtLeast(1f)
            val out = ArrayList<DetectedAlignedFace>(faces.size)
            val safeKey = sanitizeFilename(photoKey)

            for ((idx, face) in faces.take(MAX_FACES_PER_PHOTO).withIndex()) {
                val box = face.boundingBox
                if (box.width() < MIN_FACE_PIXEL_SIZE || box.height() < MIN_FACE_PIXEL_SIZE) continue
                val aligned112 = try {
                    cropAndAlignFace(bitmap, face, FaceEmbeddingMath.INPUT_SIZE, marginFraction = 0.20f)
                } catch (oom: OutOfMemoryError) {
                    Log.w(TAG, "OOM cropping face $idx of $photoKey", oom)
                    continue
                } catch (_: Throwable) {
                    continue
                }

                val avatarPath = try {
                    val avatarBitmap = cropAndAlignFace(bitmap, face, AVATAR_CROP_SIZE, marginFraction = 0.35f)
                    try {
                        saveAvatarJpeg(avatarBitmap, "${safeKey}_f${idx}.jpg")
                    } finally {
                        avatarBitmap.recycle()
                    }
                } catch (_: Throwable) {
                    null
                }

                out.add(
                    DetectedAlignedFace(
                        aligned112 = aligned112,
                        avatarCropPath = avatarPath,
                        boxLeftNorm = (box.left / width).coerceIn(0f, 1f),
                        boxTopNorm = (box.top / height).coerceIn(0f, 1f),
                        boxRightNorm = (box.right / width).coerceIn(0f, 1f),
                        boxBottomNorm = (box.bottom / height).coerceIn(0f, 1f)
                    )
                )
            }
            return Result.success(out)
        } catch (t: Throwable) {
            return Result.failure(t)
        } finally {
            bitmap.recycle()
        }
    }

    private suspend fun detectFacesSuspend(bitmap: Bitmap): Result<List<Face>> =
        suspendCancellableCoroutine { cont ->
            val image = InputImage.fromBitmap(bitmap, 0)
            detector.process(image)
                .addOnSuccessListener { faces ->
                    if (cont.isActive) cont.resume(Result.success(faces ?: emptyList()))
                }
                .addOnFailureListener { e ->
                    Log.w(TAG, "ML Kit face detection failed", e)
                    if (cont.isActive) cont.resume(Result.failure(e))
                }
        }

    private fun decodeSampledOrientedBitmap(
        localUriString: String?,
        cachedCloudThumbPath: String?
    ): Bitmap? {
        val orientation = readExifOrientation(localUriString, cachedCloudThumbPath)
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        openSourceStream(localUriString, cachedCloudThumbPath)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOpts)
        } ?: return null

        val srcW = boundsOpts.outWidth
        val srcH = boundsOpts.outHeight
        if (srcW <= 0 || srcH <= 0) return null

        var sampleSize = 1
        while (max(srcW / sampleSize, srcH / sampleSize) > MAX_DECODE_DIMENSION_PX) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = openSourceStream(localUriString, cachedCloudThumbPath)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: return null

        val rotated = applyExifOrientation(decoded, orientation)
        if (rotated !== decoded) decoded.recycle()
        return rotated
    }

    private fun openSourceStream(localUriString: String?, cachedCloudThumbPath: String?): InputStream? {
        if (!localUriString.isNullOrBlank()) {
            return try {
                context.contentResolver.openInputStream(Uri.parse(localUriString))
            } catch (_: SecurityException) {
                null
            } catch (_: Throwable) {
                null
            }
        }
        if (!cachedCloudThumbPath.isNullOrBlank()) {
            val file = File(cachedCloudThumbPath)
            if (file.exists() && file.isFile && file.length() > 0L) {
                return try {
                    file.inputStream()
                } catch (_: Throwable) {
                    null
                }
            }
        }
        return null
    }

    private fun readExifOrientation(localUriString: String?, cachedCloudThumbPath: String?): Int {
        return try {
            openSourceStream(localUriString, cachedCloudThumbPath)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: Throwable) {
            ExifInterface.ORIENTATION_NORMAL
        }
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun cropAndAlignFace(
        source: Bitmap,
        face: Face,
        outputSize: Int,
        marginFraction: Float
    ): Bitmap {
        val box: Rect = face.boundingBox
        val cx = box.exactCenterX()
        val cy = box.exactCenterY()
        val side = max(box.width(), box.height()).toFloat() * (1f + marginFraction * 2f)
        val safeSide = side.coerceAtLeast(16f)

        val leftEye = face.getLandmark(FaceLandmark.LEFT_EYE)?.position
        val rightEye = face.getLandmark(FaceLandmark.RIGHT_EYE)?.position
        val angleDeg = if (leftEye != null && rightEye != null) {
            val dx = (rightEye.x - leftEye.x).toDouble()
            val dy = (rightEye.y - leftEye.y).toDouble()
            val raw = Math.toDegrees(atan2(dy, dx)).toFloat()
            // Normalize eye tilt to [-45, 45] so left/right ordering differences never flip upside down.
            when {
                raw > 90f -> raw - 180f
                raw < -90f -> raw + 180f
                else -> raw
            }.coerceIn(-45f, 45f)
        } else {
            face.headEulerAngleZ.coerceIn(-45f, 45f)
        }

        val scale = outputSize.toFloat() / safeSide
        val matrix = Matrix().apply {
            postTranslate(-cx, -cy)
            postRotate(-angleDeg)
            postScale(scale, scale)
            postTranslate(outputSize / 2f, outputSize / 2f)
        }

        val out = Bitmap.createBitmap(outputSize, outputSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG or android.graphics.Paint.ANTI_ALIAS_FLAG)
        canvas.drawBitmap(source, matrix, paint)
        return out
    }

    private fun saveAvatarJpeg(bitmap: Bitmap, fileName: String): String? {
        val outFile = File(cropsDir, fileName)
        return try {
            FileOutputStream(outFile).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 84, fos)
            }
            outFile.absolutePath
        } catch (_: Throwable) {
            null
        }
    }

    fun deleteCropFile(path: String?) {
        if (path.isNullOrBlank()) return
        runCatching {
            val file = File(path)
            if (file.exists() && file.absolutePath.startsWith(cropsDir.absolutePath)) {
                file.delete()
            }
        }
    }

    private fun sanitizeFilename(raw: String): String {
        val cleaned = raw.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return if (cleaned.length <= 96) cleaned else cleaned.hashCode().toUInt().toString(16) + "_" + cleaned.takeLast(48)
    }

    override fun close() {
        runCatching { detector.close() }
    }

    companion object {
        private const val TAG = "FaceDetectionService"
        private const val CROPS_DIR_NAME = "people_crops"
        private const val MAX_DECODE_DIMENSION_PX = 1024
        private const val MIN_FACE_PIXEL_SIZE = 16
        private const val AVATAR_CROP_SIZE = 160
        private const val MAX_FACES_PER_PHOTO = 12
    }
}
