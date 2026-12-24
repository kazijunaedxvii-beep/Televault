package com.example

import com.example.audio.AudioMetadataReader
import com.example.core.display.DisplayModeCandidate
import com.example.core.display.DisplayRefreshRateOptimizer
import com.example.core.util.CloudFileCategory
import com.example.core.util.CloudFileClassifier
import com.example.core.util.CloudHiddenFilter
import com.example.database.CloudFileEntity
import com.example.viewer.DocumentParsers
import com.example.viewer.DocumentViewerKind
import com.example.viewer.WordBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class FeatureEnhancementsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `display refresh rate optimizer picks highest supported refresh rate at matching resolution`() {
        val modes = listOf(
            DisplayModeCandidate(modeId = 1, physicalWidth = 1080, physicalHeight = 2400, refreshRate = 60f),
            DisplayModeCandidate(modeId = 2, physicalWidth = 1080, physicalHeight = 2400, refreshRate = 90f),
            DisplayModeCandidate(modeId = 3, physicalWidth = 1080, physicalHeight = 2400, refreshRate = 120f),
            DisplayModeCandidate(modeId = 4, physicalWidth = 1440, physicalHeight = 3200, refreshRate = 144f)
        )
        val best1080 = DisplayRefreshRateOptimizer.findBestHighRefreshDisplayMode(modes, 1080, 2400)
        assertNotNull(best1080)
        assertEquals(3, best1080?.modeId)
        assertEquals(120f, best1080?.refreshRate)

        val best1440 = DisplayRefreshRateOptimizer.findBestHighRefreshDisplayMode(modes, 1440, 3200)
        assertEquals(4, best1440?.modeId)
        assertEquals(144f, best1440?.refreshRate)

        assertNull(DisplayRefreshRateOptimizer.findBestHighRefreshDisplayMode(emptyList(), 1080, 2400))
    }

    @Test
    fun `audio and document detection handles extensions and mimes accurately`() {
        assertTrue(CloudHiddenFilter.isAudioMimeOrExtension("application/octet-stream", "track.flac"))
        assertTrue(CloudHiddenFilter.isAudioMimeOrExtension(null, "voice.opus"))
        assertTrue(CloudHiddenFilter.isAudioMimeOrExtension("audio/mp4", "song.m4a"))
        assertTrue(CloudHiddenFilter.isAudioMimeOrExtension("audio/mpeg", "song.mp3"))
        assertFalse(CloudHiddenFilter.isAudioMimeOrExtension("application/pdf", "notes.pdf"))

        assertTrue(CloudHiddenFilter.isDocumentMimeOrExtension("application/octet-stream", "report.docx"))
        assertTrue(CloudHiddenFilter.isDocumentMimeOrExtension(null, "sheet.xlsx"))
        assertTrue(CloudHiddenFilter.isDocumentMimeOrExtension(null, "deck.pptx"))
        assertTrue(CloudHiddenFilter.isDocumentMimeOrExtension(null, "book.epub"))
        assertTrue(CloudHiddenFilter.isDocumentMimeOrExtension(null, "notes.rtf"))
        assertTrue(CloudHiddenFilter.isDocumentMimeOrExtension(null, "table.csv"))
        assertFalse(CloudHiddenFilter.isDocumentMimeOrExtension("application/zip", "backup.zip"))

        assertEquals("audio/flac", CloudHiddenFilter.inferMimeType(null, "lossless.flac"))
        assertEquals("audio/opus", CloudHiddenFilter.inferMimeType("application/octet-stream", "voice.opus"))
        assertEquals(
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            CloudHiddenFilter.inferMimeType(null, "paper.docx")
        )
        assertEquals("application/epub+zip", CloudHiddenFilter.inferMimeType(null, "novel.epub"))
    }

    @Test
    fun `others section partition separates Documents and Music without duplicates and hides dotfiles`() {
        val now = 1_700_000_000_000L
        val files = listOf(
            CloudFileEntity("p1", -1L, 1L, 1, null, "photo.jpg", "image/jpeg", 100L, "h1", now),
            CloudFileEntity("v1", -1L, 2L, 2, null, "video.mp4", "video/mp4", 200L, "h2", now),
            CloudFileEntity("d1", -1L, 3L, 3, null, "notes.pdf", "application/pdf", 300L, "h3", now),
            CloudFileEntity("d2", -1L, 4L, 4, null, "budget.xlsx", "application/octet-stream", 400L, "h4", now),
            CloudFileEntity("m1", -1L, 5L, 5, null, "song.mp3", "audio/mpeg", 500L, "h5", now),
            CloudFileEntity("m2", -1L, 6L, 6, null, "track.flac", "application/octet-stream", 600L, "h6", now),
            CloudFileEntity("o1", -1L, 7L, 7, null, "backup.zip", "application/zip", 700L, "h7", now),
            CloudFileEntity("dot", -1L, 8L, 8, null, ".secret.pdf", "application/pdf", 800L, "h8", now),
            CloudFileEntity("d1", -1L, 3L, 3, null, "notes.pdf", "application/pdf", 300L, "h3", now) // duplicate
        )

        assertEquals(CloudFileCategory.PHOTO, CloudFileClassifier.classify(files[0]))
        assertEquals(CloudFileCategory.VIDEO, CloudFileClassifier.classify(files[1]))
        assertEquals(CloudFileCategory.DOCUMENT, CloudFileClassifier.classify(files[2]))
        assertEquals(CloudFileCategory.DOCUMENT, CloudFileClassifier.classify(files[3]))
        assertEquals(CloudFileCategory.MUSIC, CloudFileClassifier.classify(files[4]))
        assertEquals(CloudFileCategory.MUSIC, CloudFileClassifier.classify(files[5]))
        assertEquals(CloudFileCategory.ARCHIVE, CloudFileClassifier.classify(files[6]))

        val partitioned = CloudFileClassifier.partitionOthersSection(files)
        assertEquals(listOf("d1", "d2"), partitioned.documentFiles.map { it.internalId })
        assertEquals(listOf("m1", "m2"), partitioned.musicFiles.map { it.internalId })
        assertEquals(listOf("o1"), partitioned.miscOtherFiles.map { it.internalId })
    }

    @Test
    fun `audio filename parser extracts artist and title when formatted cleanly`() {
        assertEquals("Daft Punk" to "Get Lucky", AudioMetadataReader.parseArtistAndTitleFromFilename("Daft Punk - Get Lucky.mp3"))
        assertEquals("Artist" to "Track Name", AudioMetadataReader.parseArtistAndTitleFromFilename("Artist – Track Name.flac"))
        assertEquals(null to "Recording_001", AudioMetadataReader.parseArtistAndTitleFromFilename("Recording_001.m4a"))
    }

    @Test
    fun `document viewer kind detection and auto preview gating work for all supported types`() {
        assertEquals(DocumentViewerKind.PDF, DocumentParsers.detectViewerKind("application/pdf", "a.pdf"))
        assertEquals(DocumentViewerKind.WORD, DocumentParsers.detectViewerKind(null, "a.docx"))
        assertEquals(DocumentViewerKind.EXCEL, DocumentParsers.detectViewerKind(null, "a.xlsx"))
        assertEquals(DocumentViewerKind.POWERPOINT, DocumentParsers.detectViewerKind(null, "a.pptx"))
        assertEquals(DocumentViewerKind.EPUB, DocumentParsers.detectViewerKind(null, "a.epub"))
        assertEquals(DocumentViewerKind.CSV, DocumentParsers.detectViewerKind(null, "a.csv"))
        assertEquals(DocumentViewerKind.RTF, DocumentParsers.detectViewerKind(null, "a.rtf"))
        assertEquals(DocumentViewerKind.TEXT, DocumentParsers.detectViewerKind("application/json", "config.json"))
        assertEquals(DocumentViewerKind.ZIP, DocumentParsers.detectViewerKind(null, "archive.zip"))
        assertEquals(DocumentViewerKind.UNSUPPORTED, DocumentParsers.detectViewerKind("application/octet-stream", "app.bin"))

        assertTrue(DocumentParsers.isAutoPreviewSupported(DocumentViewerKind.PDF, 10L * 1024 * 1024))
        assertTrue(DocumentParsers.isAutoPreviewSupported(DocumentViewerKind.PDF, 80L * 1024 * 1024))
        assertFalse(DocumentParsers.isAutoPreviewSupported(DocumentViewerKind.WORD, 80L * 1024 * 1024))
        assertTrue(DocumentParsers.isAutoPreviewSupported(DocumentViewerKind.VIDEO, 500L * 1024 * 1024))
        assertFalse(DocumentParsers.isAutoPreviewSupported(DocumentViewerKind.UNSUPPORTED, 1024L))
    }

    @Test
    fun `csv rtf and text parsers extract clean readable data`() {
        val csvFile = tempFolder.newFile("sample.csv").apply {
            writeText("Name,Role,Note\n\"Alice, B.\",Engineer,\"Quotes \"\"ok\"\"\"\nBob,Designer,Simple\n")
        }
        val csv = DocumentParsers.parseCsvRows(csvFile)
        assertFalse(csv.truncated)
        assertEquals(3, csv.rows.size)
        assertEquals(listOf("Alice, B.", "Engineer", "Quotes \"ok\""), csv.rows[1])

        val rtfInput = """{\rtf1\ansi{\fonttbl{\f0 Arial;}}Hello {\b World}\par Second\tab Line}"""
        val rtfStripped = DocumentParsers.stripRtfToPlainText(rtfInput)
        assertEquals("Hello World\nSecond\tLine", rtfStripped)

        val rtfFile = tempFolder.newFile("note.rtf").apply { writeText(rtfInput) }
        assertEquals("Hello World\nSecond\tLine", DocumentParsers.parseRtfPreview(rtfFile).text)

        val txtFile = tempFolder.newFile("readme.md").apply { writeText("Line 1\nLine 2") }
        assertEquals("Line 1\nLine 2", DocumentParsers.parsePlainTextPreview(txtFile).text)
    }

    @Test
    fun `docx xlsx pptx epub and zip parsers decode real zip-xml archives`() {
        // ZIP
        val zipFile = writeZipArchive("test.zip", mapOf(
            "docs/hello.txt" to "Hello from zip",
            "empty/" to ""
        ))
        val zipEntries = DocumentParsers.parseZipEntries(zipFile)
        assertEquals(2, zipEntries.size)
        assertEquals("Hello from zip", DocumentParsers.readZipEntryBytes(zipFile, "docs/hello.txt")?.decodeToString())

        // DOCX
        val docxFile = writeZipArchive("doc.docx", mapOf(
            "word/document.xml" to """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                  <w:body>
                    <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Project Spec</w:t></w:r></w:p>
                    <w:p><w:r><w:t>TeleVault cloud reader works offline.</w:t></w:r></w:p>
                    <w:tbl><w:tr><w:tc><w:p><w:r><w:t>Col A</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>Col B</w:t></w:r></w:p></w:tc></w:tr></w:tbl>
                  </w:body>
                </w:document>
            """.trimIndent()
        ))
        val parsedDocx = DocumentParsers.parseWordDocument(docxFile)
        assertFalse(parsedDocx.isLegacyFallback)
        assertEquals(3, parsedDocx.blocks.size)
        assertTrue(parsedDocx.blocks[0] is WordBlock.Heading)
        assertEquals("Project Spec", (parsedDocx.blocks[0] as WordBlock.Heading).text)
        assertEquals("TeleVault cloud reader works offline.", (parsedDocx.blocks[1] as WordBlock.Paragraph).text)
        assertEquals(listOf(listOf("Col A", "Col B")), (parsedDocx.blocks[2] as WordBlock.Table).rows)

        // XLSX
        val xlsxFile = writeZipArchive("sheet.xlsx", mapOf(
            "xl/sharedStrings.xml" to """
                <sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                  <si><t>Item</t></si>
                  <si><t>Amount</t></si>
                </sst>
            """.trimIndent(),
            "xl/workbook.xml" to """
                <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                          xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                  <sheets><sheet name="Summary" sheetId="1" r:id="rId1"/></sheets>
                </workbook>
            """.trimIndent(),
            "xl/_rels/workbook.xml.rels" to """
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Target="worksheets/sheet1.xml"/>
                </Relationships>
            """.trimIndent(),
            "xl/worksheets/sheet1.xml" to """
                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                  <sheetData>
                    <row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c></row>
                    <row r="2"><c r="A2" t="inlineStr"><is><t>Cloud</t></is></c><c r="B2"><v>42</v></c></row>
                  </sheetData>
                </worksheet>
            """.trimIndent()
        ))
        val workbook = DocumentParsers.parseExcelWorkbook(xlsxFile)
        assertEquals(1, workbook.sheets.size)
        assertEquals("Summary", workbook.sheets[0].name)
        assertEquals(listOf("Item", "Amount"), workbook.sheets[0].rows[0])
        assertEquals(listOf("Cloud", "42"), workbook.sheets[0].rows[1])

        // PPTX
        val pptxFile = writeZipArchive("slides.pptx", mapOf(
            "ppt/slides/slide1.xml" to """
                <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                       xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
                  <p:cSld><p:spTree><p:sp><p:txBody>
                    <a:p><a:r><a:t>Quarter Review</a:t></a:r></a:p>
                    <a:p><a:r><a:t>Growth +35%</a:t></a:r></a:p>
                  </p:txBody></p:sp></p:spTree></p:cSld>
                </p:sld>
            """.trimIndent(),
            "ppt/notesSlides/notesSlide1.xml" to """
                <p:notes xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                         xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
                  <p:cSld><p:spTree><p:sp><p:txBody>
                    <a:p><a:r><a:t>Speaker note here</a:t></a:r></a:p>
                  </p:txBody></p:sp></p:spTree></p:cSld>
                </p:notes>
            """.trimIndent()
        ))
        val deck = DocumentParsers.parsePowerPointDeck(pptxFile)
        assertEquals(1, deck.slides.size)
        assertEquals("Quarter Review", deck.slides[0].title)
        assertEquals(listOf("Growth +35%"), deck.slides[0].bodyLines)
        assertEquals("Speaker note here", deck.slides[0].notes)

        // EPUB
        val epubFile = writeZipArchive("book.epub", mapOf(
            "META-INF/container.xml" to """
                <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                  <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
                </container>
            """.trimIndent(),
            "OEBPS/content.opf" to """
                <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:title>Cloud Chronicles</dc:title>
                    <dc:creator>A. Developer</dc:creator>
                  </metadata>
                  <manifest><item id="c1" href="chap1.xhtml" media-type="application/xhtml+xml"/></manifest>
                  <spine><itemref idref="c1"/></spine>
                </package>
            """.trimIndent(),
            "OEBPS/chap1.xhtml" to """
                <html><head><title>Chapter One</title></head>
                <body><p>Opening paragraph.</p><p>Second paragraph.</p></body></html>
            """.trimIndent()
        ))
        val book = DocumentParsers.parseEpubBook(epubFile)
        assertEquals("Cloud Chronicles", book.title)
        assertEquals("A. Developer", book.author)
        assertEquals(1, book.chapters.size)
        assertEquals("Chapter One", book.chapters[0].title)
        assertEquals(listOf("Opening paragraph.", "Second paragraph."), book.chapters[0].paragraphs)
    }

    private fun writeZipArchive(filename: String, entries: Map<String, String>): File {
        val file = tempFolder.newFile(filename)
        ZipOutputStream(file.outputStream()).use { zos ->
            entries.forEach { (name, content) ->
                zos.putNextEntry(ZipEntry(name))
                if (!name.endsWith("/")) {
                    zos.write(content.toByteArray(Charsets.UTF_8))
                }
                zos.closeEntry()
            }
        }
        return file
    }
}
