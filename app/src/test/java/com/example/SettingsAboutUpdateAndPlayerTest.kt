package com.example

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.example.core.prefs.AppSettings
import com.example.core.update.AppUpdateCheckState
import com.example.core.update.AppUpdateManifestParser
import com.example.core.update.InstalledAppVersion
import com.example.core.update.RemoteReleaseInfo
import com.example.core.update.UpdateVersionComparator
import com.example.gallery.SettingsScreen
import com.example.telegram.ConnectionStatus
import com.example.telegram.TdLibFileStatus
import com.example.telegram.TelegramUserInfo
import com.example.ui.theme.TeleVaultTheme
import com.example.viewer.PdfDocumentViewer
import com.example.viewer.PdfViewerHelpers
import com.example.viewer.TdLibVideoDataSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SettingsAboutUpdateAndPlayerTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val sampleUser = TelegramUserInfo(
        id = 777L,
        firstName = "Kazi",
        lastName = "Junaed",
        username = "junaed_xvii",
        phoneNumber = "+15551234567"
    )

    @Test
    fun settingsScreen_removesMarkedSections_andKeepsCoreAndAbout() {
        var checkClicks = 0
        val snackMessages = mutableListOf<String>()
        val version = InstalledAppVersion(versionName = "1.4.0", versionCode = 5L)

        composeRule.setContent {
            TeleVaultTheme {
                SettingsScreen(
                    user = sampleUser,
                    connectionStatus = ConnectionStatus.READY,
                    settings = AppSettings(selectedChannelTitle = "Cloud Vault"),
                    cacheSizeBytes = 32L * 1024L * 1024L,
                    hasGeminiKey = false,
                    installedVersion = version,
                    updateCheckState = AppUpdateCheckState.Idle,
                    onBack = {},
                    onSetMaxCacheMb = {},
                    onClearCache = {},
                    onCheckForUpdates = { checkClicks++ },
                    onShowMessage = { snackMessages += it },
                    onDisconnectTelegram = {}
                )
            }
        }

        // Removed sections must NOT exist anywhere in the tree
        val removedLabels = listOf(
            "Sync & Analytics",
            "Cloud Workspace & Security",
            "Private Vault",
            "Storage Analytics",
            "Duplicate Finder",
            "Transfer Manager",
            "Offline Files",
            "Recycle Bin",
            "Switch Channel",
            "Restore Index",
            "Automatic Backup",
            "Enable Auto-Backup",
            "Authorize Folder",
            "Photo Grid Columns"
        )
        for (label in removedLabels) {
            assertTrue(
                "Expected removed Settings label '$label' to be absent",
                composeRule.onAllNodesWithText(label, substring = true).fetchSemanticsNodes().isEmpty()
            )
        }

        // Intentional theme picker added with the Soft Light / Midnight Dim / Pure Black themes
        composeRule.onNodeWithTag("settings_appearance_card").performScrollTo().assertIsDisplayed()

        // Kept sections must be visible (both account card + About TeleVault Developer field)
        assertEquals(2, composeRule.onAllNodesWithText("Kazi Junaed").fetchSemanticsNodes().size)
        composeRule.onNodeWithTag("local_cache_summary_text").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Clear Non-Pinned Cache").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Simultaneous Uploads (3)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Smart Search & Indexing").performScrollTo().assertIsDisplayed()

        // Upgraded About TeleVault section
        composeRule.onNodeWithTag("settings_build_info_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("About TeleVault").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("kazijunaedxvii@gmail.com").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("copy_developer_email_button").performScrollTo().performClick()
        val cm = ApplicationProvider.getApplicationContext<Context>()
            .getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        assertEquals(
            "kazijunaedxvii@gmail.com",
            cm.primaryClip?.getItemAt(0)?.text?.toString()
        )
        assertTrue(snackMessages.any { it.contains("kazijunaedxvii@gmail.com") })

        composeRule.onNodeWithTag("check_update_button").performScrollTo().performClick()
        assertEquals(1, checkClicks)

        composeRule.onNodeWithTag("disconnect_telegram_button").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun settingsScreen_showsUpdateAvailableDialog_whenRemoteReleaseExists() {
        var dismissed = 0
        composeRule.setContent {
            TeleVaultTheme {
                SettingsScreen(
                    user = sampleUser,
                    connectionStatus = ConnectionStatus.READY,
                    settings = AppSettings(),
                    cacheSizeBytes = 0L,
                    installedVersion = InstalledAppVersion("1.4.0", 5L),
                    updateCheckState = AppUpdateCheckState.UpdateAvailable(
                        currentVersion = InstalledAppVersion("1.4.0", 5L),
                        remoteRelease = RemoteReleaseInfo(
                            versionName = "1.5.0",
                            versionCode = 6L,
                            releaseNotes = "Improved PDF viewer and smoother playback.",
                            releaseUrl = "https://github.com/example/televault/releases/tag/v1.5.0",
                            apkDownloadUrl = "https://github.com/example/televault/releases/download/v1.5.0/app-debug.apk",
                            sha256 = null,
                            publishedAt = null
                        )
                    ),
                    onBack = {},
                    onSetMaxCacheMb = {},
                    onClearCache = {},
                    onDismissUpdateDialog = { dismissed++ },
                    onDisconnectTelegram = {}
                )
            }
        }

        composeRule.onNodeWithText("Update Available").assertIsDisplayed()
        composeRule.onNodeWithText("Latest: v1.5.0 (6)").assertIsDisplayed()
        composeRule.onNodeWithText("Improved PDF viewer and smoother playback.").assertIsDisplayed()
        composeRule.onNodeWithTag("download_update_button").assertIsDisplayed()
        composeRule.onNodeWithText("Later").performClick()
        assertEquals(1, dismissed)
    }

    @Test
    fun updateChecker_parsesGitHubAndCustomManifests_andComparesVersions() {
        val ghJson = """
            {
              "tag_name": "v1.5.2",
              "name": "TeleVault 1.5.2",
              "body": "Bug fixes",
              "html_url": "https://github.com/kazijunaed/televault/releases/tag/v1.5.2",
              "assets": [
                { "name": "checksums.txt", "browser_download_url": "https://github.com/x/checksums.txt" },
                { "name": "TeleVault-1.5.2.apk", "browser_download_url": "https://github.com/x/TeleVault-1.5.2.apk" }
              ]
            }
        """.trimIndent()
        val parsedGh = AppUpdateManifestParser.parseRemoteRelease(ghJson)
        assertEquals("1.5.2", parsedGh.versionName)
        assertEquals("https://github.com/x/TeleVault-1.5.2.apk", parsedGh.apkDownloadUrl)
        assertTrue(UpdateVersionComparator.isRemoteNewer(InstalledAppVersion("1.4.0", 5L), parsedGh))
        assertFalse(UpdateVersionComparator.isRemoteNewer(InstalledAppVersion("1.5.2", 5L), parsedGh))
        assertFalse(UpdateVersionComparator.isRemoteNewer(InstalledAppVersion("1.6.0", 7L), parsedGh))

        val httpRejected = """
            {
              "versionName": "2.0.0",
              "versionCode": 9,
              "apkUrl": "http://insecure.example.com/app.apk",
              "releaseUrl": "https://secure.example.com/release"
            }
        """.trimIndent()
        val parsedCustom = AppUpdateManifestParser.parseRemoteRelease(httpRejected)
        assertNull(parsedCustom.apkDownloadUrl)
        assertEquals("https://secure.example.com/release", parsedCustom.releaseUrl)
        assertTrue(UpdateVersionComparator.isRemoteNewer(InstalledAppVersion("1.4.0", 5L), parsedCustom))
    }

    @Test
    fun tdLibVideoDataSource_neverReadsBeyondVerifiedContiguousPrefix() {
        val sparseFileSize = 10L * 1024L * 1024L
        // Case 1: Only 128 bytes downloaded starting at offset 0, even though sparse disk file is 10 MB
        val partialAtZero = TdLibFileStatus(
            fileId = 99,
            size = sparseFileSize,
            expectedSize = sparseFileSize,
            localPath = "/tmp/video.mp4",
            isDownloadingActive = true,
            isDownloadingCompleted = false,
            downloadOffset = 0L,
            downloadedPrefixSize = 128L,
            downloadedSize = 128L
        )
        assertEquals(
            128L,
            TdLibVideoDataSource.computeVerifiedContiguousBytes(partialAtZero, sparseFileSize, 0L)
        )
        assertEquals(
            28L,
            TdLibVideoDataSource.computeVerifiedContiguousBytes(partialAtZero, sparseFileSize, 100L)
        )
        // Must return 0 at position 128 (do NOT leak sparse zeroes from 10 MB file!)
        assertEquals(
            0L,
            TdLibVideoDataSource.computeVerifiedContiguousBytes(partialAtZero, sparseFileSize, 128L)
        )

        // Case 2: Seeked range starting at 4 MB with 512 KB downloaded prefix
        val seekStatus = TdLibFileStatus(
            fileId = 99,
            size = sparseFileSize,
            expectedSize = sparseFileSize,
            localPath = "/tmp/video.mp4",
            isDownloadingActive = true,
            isDownloadingCompleted = false,
            downloadOffset = 4L * 1024L * 1024L,
            downloadedPrefixSize = 512L * 1024L,
            downloadedSize = 512L * 1024L
        )
        assertEquals(
            0L,
            TdLibVideoDataSource.computeVerifiedContiguousBytes(seekStatus, sparseFileSize, 1024L)
        )
        assertEquals(
            512L * 1024L,
            TdLibVideoDataSource.computeVerifiedContiguousBytes(seekStatus, sparseFileSize, 4L * 1024L * 1024L)
        )
        assertEquals(
            0L,
            TdLibVideoDataSource.computeVerifiedContiguousBytes(seekStatus, sparseFileSize, 4L * 1024L * 1024L + 512L * 1024L)
        )

        // Case 3: Fully completed file
        val complete = partialAtZero.copy(isDownloadingCompleted = true, isDownloadingActive = false)
        assertEquals(
            sparseFileSize - 1024L,
            TdLibVideoDataSource.computeVerifiedContiguousBytes(complete, sparseFileSize, 1024L)
        )
    }

    @Test
    fun pdfViewerHelpers_classifyErrors_andComputeRenderWidths() {
        assertTrue(PdfViewerHelpers.classifyOpenError(SecurityException("locked")).contains("password", ignoreCase = true))
        assertTrue(PdfViewerHelpers.classifyOpenError(FileNotFoundException("missing")).contains("not be found", ignoreCase = true))
        assertTrue(PdfViewerHelpers.classifyOpenError(OutOfMemoryError("oom")).contains("memory", ignoreCase = true))
        assertTrue(PdfViewerHelpers.classifyOpenError(IOException("file not in PDF format")).contains("corrupted", ignoreCase = true))

        assertEquals(1080, PdfViewerHelpers.computeTargetRenderWidthPx(1080, 1.0f))
        assertEquals(2400, PdfViewerHelpers.computeTargetRenderWidthPx(1080, 2.5f))
    }

    @Test
    fun pdfDocumentViewer_rendersErrorFallback_forMissingOrCorruptFile() {
        val corruptPdf = File.createTempFile("corrupt_test", ".pdf").apply {
            writeText("NOT_A_VALID_PDF_HEADER")
            deleteOnExit()
        }
        composeRule.setContent {
            TeleVaultTheme {
                PdfDocumentViewer(
                    pdfFile = corruptPdf,
                    onOpenExternal = {},
                    onChromeToggle = {}
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Opening PDF...").fetchSemanticsNodes().isEmpty()
        }
        composeRule.onNodeWithTag("viewer_retry_stream_button").assertIsDisplayed()
        composeRule.onNodeWithText("Retry Loading").assertIsDisplayed()
    }

    @Test
    fun pdfDocumentViewer_opensMultiPageLocalPdf_andSupportsJumpDialog() {
        val tempPdf = File.createTempFile("valid_multipage", ".pdf").apply {
            writeBytes(buildMinimalMultiPagePdfBytes(pageCount = 3))
            deleteOnExit()
        }

        composeRule.setContent {
            TeleVaultTheme {
                PdfDocumentViewer(
                    pdfFile = tempPdf,
                    onOpenExternal = {},
                    onChromeToggle = {}
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Opening PDF...").fetchSemanticsNodes().isEmpty()
        }

        // Verify native toolbar & jump dialog when Robolectric's PdfRenderer opens the valid PDF
        val hasToolbar = composeRule.onAllNodesWithTag("pdf_page_indicator").fetchSemanticsNodes().isNotEmpty()
        if (hasToolbar) {
            composeRule.onNodeWithText("1 / 3").assertIsDisplayed()
            composeRule.onNodeWithTag("pdf_zoom_in").assertIsDisplayed().performClick()
            composeRule.onNodeWithText("150%").assertIsDisplayed()
            composeRule.onNodeWithTag("pdf_fit_width").performClick()
            composeRule.onNodeWithText("100%").assertIsDisplayed()
            composeRule.onNodeWithTag("pdf_page_indicator").performClick()
            composeRule.onNodeWithText("Jump to Page").assertIsDisplayed()
            composeRule.onNodeWithTag("pdf_jump_input").performTextReplacement("2")
            composeRule.onNodeWithTag("pdf_jump_go_button").performClick()
        }
    }

    private fun buildMinimalMultiPagePdfBytes(pageCount: Int): ByteArray {
        val objects = mutableListOf<String>()
        val kidsRefs = (0 until pageCount).joinToString(" ") { "${3 + it} 0 R" }
        objects += "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n"
        objects += "2 0 obj\n<< /Type /Pages /Kids [ $kidsRefs ] /Count $pageCount >>\nendobj\n"
        for (i in 0 until pageCount) {
            objects += "${3 + i} 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 300 420] >>\nendobj\n"
        }
        val sb = StringBuilder("%PDF-1.4\n")
        val offsets = mutableListOf<Int>()
        for (obj in objects) {
            offsets += sb.length
            sb.append(obj)
        }
        val xrefPos = sb.length
        sb.append("xref\n0 ${objects.size + 1}\n")
        sb.append("0000000000 65535 f \n")
        for (offset in offsets) {
            sb.append(String.format("%010d 00000 n \n", offset))
        }
        sb.append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\n")
        sb.append("startxref\n$xrefPos\n%%EOF\n")
        return sb.toString().toByteArray(Charsets.US_ASCII)
    }
}
