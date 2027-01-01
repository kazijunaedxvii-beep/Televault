package com.example

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.ui.graphics.Color
import com.example.core.util.HashUtils
import com.example.database.PhotoAlbumEntity
import com.example.database.VirtualFolderEntity
import com.example.storage.CloudMetadataCodec
import com.example.storage.FileMetadataPayload
import com.example.ui.theme.FolderColorPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream

class CloudMetadataCodecAndHashTest {

    @Test
    fun `file caption metadata encodes and decodes cleanly`() {
        val payload = FileMetadataPayload(
            internalId = "id-123",
            originalFilename = "contract_final.pdf",
            mimeType = "application/pdf",
            fileSize = 204800L,
            sha256Hash = "deadbeef",
            uploadTimestamp = 1796749900000L,
            folderId = "folder-1",
            folderName = "Legal",
            albumId = null,
            albumName = null
        )
        val caption = CloudMetadataCodec.encodeFileCaption(payload)
        val decoded = CloudMetadataCodec.decodeFileCaption(caption)
        assertNotNull(decoded)
        assertEquals(payload, decoded)
    }

    @Test
    fun `index manifest encodes and decodes folders, albums, and folder colorId`() {
        val folders = listOf(
            VirtualFolderEntity("f1", "Documents", null, 100L, "#0E5DF5", colorId = "green"),
            VirtualFolderEntity("f2", "Tax", "f1", 200L, "#00A3C4", colorId = null)
        )
        val albums = listOf(
            PhotoAlbumEntity("a1", "Family", "file-9", 300L)
        )
        val encoded = CloudMetadataCodec.encodeIndexMessage(folders, albums)
        val snapshot = CloudMetadataCodec.decodeIndexMessage(encoded)
        assertNotNull(snapshot)
        assertEquals(2, snapshot?.folders?.size)
        assertEquals("green", snapshot?.folders?.get(0)?.colorId)
        assertEquals("Tax", snapshot?.folders?.get(1)?.name)
        assertEquals("f1", snapshot?.folders?.get(1)?.parentFolderId)
        assertNull(snapshot?.folders?.get(1)?.colorId)
        assertEquals(1, snapshot?.albums?.size)
        assertEquals("Family", snapshot?.albums?.first()?.name)
        assertNull(CloudMetadataCodec.decodeIndexMessage("regular message"))
    }

    @Test
    fun `folder color palette resolves all 12 semantic ids and theme defaults`() {
        assertEquals(12, FolderColorPalette.allOptions.size)
        assertEquals("teal", FolderColorPalette.normalizeId("  TEAL "))
        assertNull(FolderColorPalette.normalizeId("unknown"))
        assertNull(FolderColorPalette.normalizeId(null))

        val defaultAccent = Color(0xFF3366FF)
        assertEquals(defaultAccent, FolderColorPalette.resolveIconColor(null, defaultAccent, isDarkTheme = true))
        assertEquals(defaultAccent, FolderColorPalette.resolveIconColor("unknown", defaultAccent, isDarkTheme = false))
        assertEquals(
            FolderColorPalette.fromId("blue")?.darkThemeColor,
            FolderColorPalette.resolveIconColor("blue", defaultAccent, isDarkTheme = true)
        )
        assertEquals(
            FolderColorPalette.fromId("blue")?.lightThemeColor,
            FolderColorPalette.resolveIconColor("blue", defaultAccent, isDarkTheme = false)
        )
        assertEquals(Icons.Outlined.Folder, FolderColorPalette.resolveFolderIcon(null))
        assertEquals(Icons.Default.Folder, FolderColorPalette.resolveFolderIcon("orange"))
    }

    @Test
    fun `sha256 hashing and formatting produce expected outputs`() {
        val hash = HashUtils.sha256(ByteArrayInputStream("TeleVault".toByteArray()))
        assertEquals(64, hash.length)
        assertEquals("1.5 MB", HashUtils.formatBytes((1.5 * 1024 * 1024).toLong()))
        assertEquals("1:05", HashUtils.formatDuration(65))
    }
}
