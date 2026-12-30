package com.example.search.index

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.StatFs
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

sealed interface TessDataStatus {
    data object Missing : TessDataStatus
    data class Installed(val sizeBytes: Long, val sourceLabel: String) : TessDataStatus
    data class Downloading(val progressPercent: Int) : TessDataStatus
    data class Error(val message: String) : TessDataStatus
}

/**
 * Manages the offline Tesseract Bangla language pack (`tessdata/ben.traineddata`) without
 * bloating the APK with an unverified binary. Supports:
 * 1) Automatic copy if `assets/tessdata/ben.traineddata` is bundled at build time.
 * 2) Offline import via Android Storage Access Framework (`OpenDocument`).
 * 3) Optional user-initiated Wi-Fi download of official `tessdata_fast` `ben.traineddata`.
 */
@Singleton
class BanglaTessDataManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient
) {
    private val tessDataDir: File
        get() = File(context.filesDir, "tessdata")

    val benTrainedDataFile: File
        get() = File(tessDataDir, BEN_FILE_NAME)

    val dataPathForTesseract: String
        get() = context.filesDir.absolutePath

    private val _status = MutableStateFlow<TessDataStatus>(TessDataStatus.Missing)
    val status: StateFlow<TessDataStatus> = _status.asStateFlow()

    init {
        refreshStatus()
    }

    fun isInstalled(): Boolean {
        val f = benTrainedDataFile
        return f.exists() && f.isFile && f.length() >= MIN_VALID_BYTES
    }

    fun refreshStatus(): TessDataStatus {
        val installed = isInstalled()
        val next = when {
            installed -> TessDataStatus.Installed(
                sizeBytes = benTrainedDataFile.length(),
                sourceLabel = "Offline ready"
            )
            hasBundledAsset() -> TessDataStatus.Missing
            else -> TessDataStatus.Missing
        }
        _status.value = next
        return next
    }

    private fun hasBundledAsset(): Boolean {
        return runCatching {
            context.assets.open("tessdata/$BEN_FILE_NAME").use { true }
        }.getOrDefault(false)
    }

    /**
     * Copies `assets/tessdata/ben.traineddata` into `filesDir/tessdata/` if present in the APK
     * and not already installed. Never throws.
     */
    suspend fun ensureBundledAssetCopied(): Boolean = withContext(Dispatchers.IO) {
        if (isInstalled()) {
            _status.value = TessDataStatus.Installed(benTrainedDataFile.length(), "Offline ready")
            return@withContext true
        }
        if (!hasBundledAsset()) return@withContext false
        if (!hasEnoughStorage(MIN_FREE_STORAGE_BYTES)) {
            _status.value = TessDataStatus.Error("Low storage: free at least 25 MB to extract Bangla OCR data.")
            return@withContext false
        }
        runCatching {
            tessDataDir.mkdirs()
            val tmp = File(tessDataDir, "$BEN_FILE_NAME.tmp")
            context.assets.open("tessdata/$BEN_FILE_NAME").use { input ->
                FileOutputStream(tmp).use { output ->
                    input.copyTo(output, bufferSize = 16 * 1024)
                }
            }
            if (tmp.length() < MIN_VALID_BYTES) {
                tmp.delete()
                return@runCatching false
            }
            if (benTrainedDataFile.exists()) benTrainedDataFile.delete()
            val ok = tmp.renameTo(benTrainedDataFile)
            if (!ok) {
                tmp.copyTo(benTrainedDataFile, overwrite = true)
                tmp.delete()
            }
            _status.value = TessDataStatus.Installed(benTrainedDataFile.length(), "Bundled offline")
            true
        }.getOrDefault(false)
    }

    /**
     * Imports a user-selected `ben.traineddata` file via SAF without modifying the source.
     */
    suspend fun importFromUri(uri: Uri): Result<Long> = withContext(Dispatchers.IO) {
        if (!hasEnoughStorage(MIN_FREE_STORAGE_BYTES)) {
            val msg = "Low storage: free at least 25 MB before importing Bangla OCR data."
            _status.value = TessDataStatus.Error(msg)
            return@withContext Result.failure(IllegalStateException(msg))
        }
        val tmp = File(tessDataDir, "$BEN_FILE_NAME.tmp")
        try {
            tessDataDir.mkdirs()
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("Cannot open selected file.")
            var totalBytes = 0L
            input.use { src ->
                FileOutputStream(tmp).use { dst ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = src.read(buffer)
                        if (read < 0) break
                        dst.write(buffer, 0, read)
                        totalBytes += read
                        if (totalBytes > MAX_VALID_BYTES) {
                            throw IllegalArgumentException("File is too large to be a valid ben.traineddata model.")
                        }
                    }
                }
            }
            if (totalBytes < MIN_VALID_BYTES) {
                tmp.delete()
                throw IllegalArgumentException("Selected file is too small to be a valid ben.traineddata model.")
            }
            if (benTrainedDataFile.exists()) benTrainedDataFile.delete()
            if (!tmp.renameTo(benTrainedDataFile)) {
                tmp.copyTo(benTrainedDataFile, overwrite = true)
                tmp.delete()
            }
            _status.value = TessDataStatus.Installed(totalBytes, "Imported offline")
            Result.success(totalBytes)
        } catch (ce: CancellationException) {
            tmp.delete()
            refreshStatus()
            throw ce
        } catch (t: Throwable) {
            tmp.delete()
            val msg = t.message?.takeIf { it.isNotBlank() } ?: "Failed to import Bangla OCR data."
            _status.value = TessDataStatus.Error(msg)
            Result.failure(t)
        }
    }

    /**
     * Downloads official `tessdata_fast` Bangla model (`ben.traineddata`) strictly on user tap.
     * Refuses to run without Wi-Fi when [requireWifi] is true or when free storage is low.
     */
    suspend fun downloadFastModel(requireWifi: Boolean = true): Result<Long> = withContext(Dispatchers.IO) {
        if (!hasEnoughStorage(MIN_FREE_STORAGE_BYTES)) {
            val msg = "Low storage: free at least 25 MB to download Bangla OCR data."
            _status.value = TessDataStatus.Error(msg)
            return@withContext Result.failure(IllegalStateException(msg))
        }
        if (requireWifi && !isConnectedOnWifi()) {
            val msg = "No Wi-Fi connection. Connect to Wi-Fi or import ben.traineddata manually."
            _status.value = TessDataStatus.Error(msg)
            return@withContext Result.failure(IllegalStateException(msg))
        }
        if (!isNetworkAvailable()) {
            val msg = "No internet connection. Connect to Wi-Fi or import ben.traineddata manually."
            _status.value = TessDataStatus.Error(msg)
            return@withContext Result.failure(IllegalStateException(msg))
        }

        _status.value = TessDataStatus.Downloading(0)
        val tmp = File(tessDataDir, "$BEN_FILE_NAME.tmp")
        try {
            tessDataDir.mkdirs()
            val request = Request.Builder()
                .url(OFFICIAL_TESSDATA_FAST_BEN_URL)
                .build()
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("Download failed (HTTP ${response.code}).")
                }
                val body = response.body ?: throw IllegalStateException("Empty download response.")
                val contentLength = body.contentLength()
                var downloaded = 0L
                var lastReported = -1
                body.byteStream().use { src ->
                    FileOutputStream(tmp).use { dst ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = src.read(buffer)
                            if (read < 0) break
                            dst.write(buffer, 0, read)
                            downloaded += read
                            if (contentLength > 0L) {
                                val pct = ((downloaded * 100L) / contentLength).toInt().coerceIn(0, 100)
                                if (pct != lastReported) {
                                    lastReported = pct
                                    _status.value = TessDataStatus.Downloading(pct)
                                }
                            }
                        }
                    }
                }
                if (downloaded < MIN_VALID_BYTES) {
                    tmp.delete()
                    throw IllegalStateException("Downloaded Bangla OCR file was incomplete.")
                }
                if (benTrainedDataFile.exists()) benTrainedDataFile.delete()
                if (!tmp.renameTo(benTrainedDataFile)) {
                    tmp.copyTo(benTrainedDataFile, overwrite = true)
                    tmp.delete()
                }
                _status.value = TessDataStatus.Installed(downloaded, "Downloaded (tessdata_fast)")
                Result.success(downloaded)
            }
        } catch (ce: CancellationException) {
            tmp.delete()
            refreshStatus()
            throw ce
        } catch (t: Throwable) {
            tmp.delete()
            val msg = t.message?.takeIf { it.isNotBlank() } ?: "Could not download Bangla OCR data."
            _status.value = TessDataStatus.Error(msg)
            Result.failure(t)
        }
    }

    fun removeInstalledModel() {
        runCatching { benTrainedDataFile.delete() }
        _status.value = TessDataStatus.Missing
    }

    fun hasEnoughStorage(minBytes: Long = MIN_FREE_STORAGE_BYTES): Boolean {
        return runCatching {
            val stat = StatFs(context.filesDir.absolutePath)
            stat.availableBytes >= minBytes
        }.getOrDefault(false)
    }

    private fun isConnectedOnWifi(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    private fun isNetworkAvailable(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    companion object {
        const val BEN_FILE_NAME = "ben.traineddata"
        const val MIN_VALID_BYTES = 500L * 1024L // ~500 KB minimum sanity floor
        const val MAX_VALID_BYTES = 64L * 1024L * 1024L
        const val MIN_FREE_STORAGE_BYTES = 25L * 1024L * 1024L
        const val OFFICIAL_TESSDATA_FAST_BEN_URL =
            "https://github.com/tesseract-ocr/tessdata_fast/raw/main/ben.traineddata"
    }
}
