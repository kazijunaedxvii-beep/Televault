package com.example.viewer

import com.example.core.util.CloudHiddenFilter
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.charset.Charset
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

enum class DocumentViewerKind {
    IMAGE,
    VIDEO,
    AUDIO,
    PDF,
    WORD,
    EXCEL,
    POWERPOINT,
    EPUB,
    CSV,
    RTF,
    TEXT,
    ZIP,
    UNSUPPORTED
}

sealed interface WordBlock {
    data class Heading(val text: String, val level: Int = 1) : WordBlock
    data class Paragraph(val text: String) : WordBlock
    data class Table(val rows: List<List<String>>) : WordBlock
}

data class ParsedWordDocument(
    val blocks: List<WordBlock>,
    val isLegacyFallback: Boolean = false,
    val note: String? = null
)

data class ParsedSpreadsheetSheet(
    val name: String,
    val rows: List<List<String>>
)

data class ParsedWorkbook(
    val sheets: List<ParsedSpreadsheetSheet>,
    val isLegacyFallback: Boolean = false,
    val note: String? = null
)

data class ParsedSlide(
    val number: Int,
    val title: String?,
    val bodyLines: List<String>,
    val notes: String? = null
)

data class ParsedPresentation(
    val slides: List<ParsedSlide>,
    val isLegacyFallback: Boolean = false,
    val note: String? = null
)

data class ParsedEpubChapter(
    val title: String,
    val paragraphs: List<String>
)

data class ParsedEpubBook(
    val title: String,
    val author: String?,
    val chapters: List<ParsedEpubChapter>
)

data class ParsedCsvData(
    val rows: List<List<String>>,
    val truncated: Boolean = false
)

data class ParsedTextData(
    val text: String,
    val truncated: Boolean = false
)

data class ZipEntrySummary(
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val compressedBytes: Long
)

object DocumentParsers {

    private const val MAX_AUTO_PREVIEW_BYTES = 50L * 1024L * 1024L

    fun detectViewerKind(mimeType: String?, filename: String?): DocumentViewerKind {
        if (CloudHiddenFilter.isImageMimeOrExtension(mimeType, filename)) return DocumentViewerKind.IMAGE
        if (CloudHiddenFilter.isVideoMimeOrExtension(mimeType, filename)) return DocumentViewerKind.VIDEO
        if (CloudHiddenFilter.isAudioMimeOrExtension(mimeType, filename)) return DocumentViewerKind.AUDIO

        val ext = filename?.substringAfterLast('.', "")?.lowercase().orEmpty()
        val mime = mimeType?.trim()?.lowercase().orEmpty()

        return when {
            ext == "pdf" || mime == "application/pdf" -> DocumentViewerKind.PDF
            ext == "docx" || ext == "doc" ||
                mime == "application/msword" ||
                mime == "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> DocumentViewerKind.WORD
            ext == "xlsx" || ext == "xls" ||
                mime == "application/vnd.ms-excel" ||
                mime == "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" -> DocumentViewerKind.EXCEL
            ext == "pptx" || ext == "ppt" ||
                mime == "application/vnd.ms-powerpoint" ||
                mime == "application/vnd.openxmlformats-officedocument.presentationml.presentation" -> DocumentViewerKind.POWERPOINT
            ext == "epub" || mime == "application/epub+zip" -> DocumentViewerKind.EPUB
            ext == "csv" || mime == "text/csv" || mime == "text/comma-separated-values" -> DocumentViewerKind.CSV
            ext == "rtf" || mime == "application/rtf" || mime == "text/rtf" -> DocumentViewerKind.RTF
            ext == "zip" || mime == "application/zip" || mime == "application/x-zip-compressed" -> DocumentViewerKind.ZIP
            ext in setOf("txt", "md", "markdown", "json", "xml", "log", "ini", "yaml", "yml", "properties", "html", "htm") ||
                mime.startsWith("text/") || mime == "application/json" || mime == "application/xml" -> DocumentViewerKind.TEXT
            else -> DocumentViewerKind.UNSUPPORTED
        }
    }

    fun isAutoPreviewSupported(kind: DocumentViewerKind, fileSizeBytes: Long): Boolean {
        return when (kind) {
            DocumentViewerKind.IMAGE,
            DocumentViewerKind.VIDEO,
            DocumentViewerKind.AUDIO,
            DocumentViewerKind.PDF,
            DocumentViewerKind.TEXT,
            DocumentViewerKind.CSV,
            DocumentViewerKind.RTF -> true
            DocumentViewerKind.UNSUPPORTED -> false
            DocumentViewerKind.WORD,
            DocumentViewerKind.EXCEL,
            DocumentViewerKind.POWERPOINT,
            DocumentViewerKind.EPUB,
            DocumentViewerKind.ZIP -> fileSizeBytes <= 0L || fileSizeBytes <= MAX_AUTO_PREVIEW_BYTES
        }
    }

    fun parseWordDocument(file: File): ParsedWordDocument {
        val ext = file.extension.lowercase()
        if (ext == "docx" || isZipFileSignature(file)) {
            val blocks = mutableListOf<WordBlock>()
            ZipFile(file).use { zip ->
                val entry = zip.getEntry("word/document.xml")
                    ?: return ParsedWordDocument(emptyList(), note = "Document XML stream not found.")
                val xmlBytes = zip.readEntryBytesCapped(entry.name, 4 * 1024 * 1024)
                    ?: return ParsedWordDocument(emptyList(), note = "Document is too large to parse safely.")
                val doc = parseSecureXml(xmlBytes)
                val body = firstElementByLocalName(doc.documentElement, "body") ?: doc.documentElement
                var currentChild = body.firstChild
                while (currentChild != null && blocks.size < 1500) {
                    if (currentChild.nodeType == Node.ELEMENT_NODE) {
                        val el = currentChild as Element
                        when (localNameOf(el)) {
                            "p" -> {
                                val text = extractWordParagraphText(el)
                                if (text.isNotBlank()) {
                                    val headingLevel = detectWordHeadingLevel(el)
                                    if (headingLevel != null) {
                                        blocks += WordBlock.Heading(text, headingLevel)
                                    } else {
                                        blocks += WordBlock.Paragraph(text)
                                    }
                                }
                            }
                            "tbl" -> {
                                val rows = extractWordTable(el)
                                if (rows.isNotEmpty()) {
                                    blocks += WordBlock.Table(rows)
                                }
                            }
                        }
                    }
                    currentChild = currentChild.nextSibling
                }
            }
            return ParsedWordDocument(blocks = blocks)
        }

        // Legacy binary .doc readable text run extraction
        val extracted = extractReadableBinaryTextBlocks(file)
        val blocks = extracted.map { WordBlock.Paragraph(it) }
        return ParsedWordDocument(
            blocks = blocks,
            isLegacyFallback = true,
            note = if (blocks.isEmpty()) {
                "Legacy binary .doc layout could not be extracted."
            } else {
                "Legacy .doc text preview"
            }
        )
    }

    fun parseExcelWorkbook(file: File): ParsedWorkbook {
        val ext = file.extension.lowercase()
        if (ext == "xlsx" || isZipFileSignature(file)) {
            ZipFile(file).use { zip ->
                val sharedStrings = readSharedStrings(zip)
                val relTargets = readWorkbookRels(zip)
                val sheetRefs = readWorkbookSheetList(zip, relTargets)
                val parsedSheets = mutableListOf<ParsedSpreadsheetSheet>()

                for ((sheetName, targetPath) in sheetRefs.take(20)) {
                    val normalizedPath = normalizeZipPath(targetPath)
                    val entry = zip.getEntry(normalizedPath)
                        ?: zip.getEntry(normalizedPath.removePrefix("xl/").let { "xl/$it" })
                        ?: continue
                    val bytes = zip.readEntryBytesCapped(entry.name, 4 * 1024 * 1024) ?: continue
                    val rows = parseWorksheetXml(bytes, sharedStrings)
                    parsedSheets += ParsedSpreadsheetSheet(name = sheetName, rows = rows)
                }

                if (parsedSheets.isEmpty()) {
                    // Fallback: scan xl/worksheets/sheet*.xml directly
                    val fallbackEntries = zip.entries().asSequence()
                        .filter { !it.isDirectory && it.name.startsWith("xl/worksheets/sheet") && it.name.endsWith(".xml") }
                        .sortedBy { it.name }
                        .take(10)
                        .toList()
                    fallbackEntries.forEachIndexed { idx, entry ->
                        val bytes = zip.readEntryBytesCapped(entry.name, 4 * 1024 * 1024)
                        if (bytes != null) {
                            parsedSheets += ParsedSpreadsheetSheet(
                                name = "Sheet ${idx + 1}",
                                rows = parseWorksheetXml(bytes, sharedStrings)
                            )
                        }
                    }
                }

                return ParsedWorkbook(sheets = parsedSheets)
            }
        }

        val extracted = extractReadableBinaryTextBlocks(file)
        return ParsedWorkbook(
            sheets = if (extracted.isNotEmpty()) {
                listOf(ParsedSpreadsheetSheet("Sheet 1", extracted.take(200).map { listOf(it) }))
            } else emptyList(),
            isLegacyFallback = true,
            note = "Legacy .xls preview"
        )
    }

    fun parsePowerPointDeck(file: File): ParsedPresentation {
        val ext = file.extension.lowercase()
        if (ext == "pptx" || isZipFileSignature(file)) {
            ZipFile(file).use { zip ->
                val slideEntries = zip.entries().asSequence()
                    .filter {
                        !it.isDirectory &&
                            it.name.matches(Regex("ppt/slides/slide\\d+\\.xml"))
                    }
                    .sortedBy { extractTrailingNumber(it.name) }
                    .take(150)
                    .toList()

                val slides = slideEntries.mapIndexed { idx, entry ->
                    val slideNum = extractTrailingNumber(entry.name).takeIf { it > 0 } ?: (idx + 1)
                    val bytes = zip.readEntryBytesCapped(entry.name, 2 * 1024 * 1024)
                    val lines = if (bytes != null) extractSlideParagraphs(bytes) else emptyList()
                    val title = lines.firstOrNull()
                    val body = if (lines.size > 1) lines.drop(1) else emptyList()

                    val notesEntry = zip.getEntry("ppt/notesSlides/notesSlide$slideNum.xml")
                    val notesText = notesEntry?.let { nEntry ->
                        zip.readEntryBytesCapped(nEntry.name, 512 * 1024)?.let { nb ->
                            extractSlideParagraphs(nb)
                                .filterNot { it == slideNum.toString() }
                                .joinToString("\n")
                                .takeIf { it.isNotBlank() }
                        }
                    }

                    ParsedSlide(
                        number = slideNum,
                        title = title,
                        bodyLines = body,
                        notes = notesText
                    )
                }
                return ParsedPresentation(slides = slides)
            }
        }

        val extracted = extractReadableBinaryTextBlocks(file)
        return ParsedPresentation(
            slides = if (extracted.isNotEmpty()) {
                listOf(ParsedSlide(1, "Legacy .ppt text preview", extracted.take(80)))
            } else emptyList(),
            isLegacyFallback = true,
            note = "Legacy .ppt preview"
        )
    }

    fun parseEpubBook(file: File): ParsedEpubBook {
        ZipFile(file).use { zip ->
            val containerEntry = zip.getEntry("META-INF/container.xml")
            val opfPath = containerEntry?.let { entry ->
                zip.readEntryBytesCapped(entry.name, 256 * 1024)?.let { bytes ->
                    val doc = parseSecureXml(bytes)
                    val rootfile = allElementsByLocalName(doc.documentElement, "rootfile").firstOrNull()
                    rootfile?.getAttribute("full-path")?.takeIf { it.isNotBlank() }
                }
            } ?: zip.entries().asSequence()
                .firstOrNull { !it.isDirectory && it.name.endsWith(".opf", ignoreCase = true) }
                ?.name

            if (opfPath == null) {
                return ParsedEpubBook(
                    title = file.nameWithoutExtension,
                    author = null,
                    chapters = emptyList()
                )
            }

            val opfEntry = zip.getEntry(opfPath)
                ?: return ParsedEpubBook(file.nameWithoutExtension, null, emptyList())
            val opfBytes = zip.readEntryBytesCapped(opfEntry.name, 1024 * 1024)
                ?: return ParsedEpubBook(file.nameWithoutExtension, null, emptyList())
            val opfDoc = parseSecureXml(opfBytes)
            val root = opfDoc.documentElement

            val bookTitle = allElementsByLocalName(root, "title")
                .firstOrNull()?.textContent?.trim()?.takeIf { it.isNotBlank() }
                ?: file.nameWithoutExtension
            val author = allElementsByLocalName(root, "creator")
                .firstOrNull()?.textContent?.trim()?.takeIf { it.isNotBlank() }

            val baseDir = opfPath.substringBeforeLast('/', "")
            val manifestById = mutableMapOf<String, String>()
            allElementsByLocalName(root, "item").forEach { item ->
                val id = item.getAttribute("id")
                val href = item.getAttribute("href")
                if (id.isNotBlank() && href.isNotBlank()) {
                    val resolved = if (baseDir.isBlank()) href else "$baseDir/$href"
                    manifestById[id] = normalizeZipPath(resolved)
                }
            }

            val spineHrefs = allElementsByLocalName(root, "itemref")
                .mapNotNull { manifestById[it.getAttribute("idref")] }
                .ifEmpty {
                    manifestById.values.filter {
                        it.endsWith(".xhtml", true) || it.endsWith(".html", true) || it.endsWith(".htm", true)
                    }
                }

            val chapters = mutableListOf<ParsedEpubChapter>()
            spineHrefs.take(120).forEachIndexed { idx, chapterPath ->
                val entry = zip.getEntry(chapterPath) ?: return@forEachIndexed
                val rawBytes = zip.readEntryBytesCapped(entry.name, 1024 * 1024) ?: return@forEachIndexed
                val html = rawBytes.toString(Charsets.UTF_8)
                val (chapTitle, paragraphs) = extractHtmlTextParagraphs(html)
                if (paragraphs.isNotEmpty()) {
                    chapters += ParsedEpubChapter(
                        title = chapTitle ?: "Chapter ${idx + 1}",
                        paragraphs = paragraphs
                    )
                }
            }

            return ParsedEpubBook(
                title = bookTitle,
                author = author,
                chapters = chapters
            )
        }
    }

    fun parseCsvRows(file: File, maxRows: Int = 500, maxChars: Int = 262_144): ParsedCsvData {
        val raw = readCappedText(file, maxChars)
        val cleaned = raw.text.removePrefix("\uFEFF")
        val rows = mutableListOf<List<String>>()
        val currentRow = mutableListOf<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var i = 0
        var clippedByRows = false

        while (i < cleaned.length) {
            val ch = cleaned[i]
            when {
                inQuotes -> {
                    if (ch == '"') {
                        if (i + 1 < cleaned.length && cleaned[i + 1] == '"') {
                            cell.append('"')
                            i++
                        } else {
                            inQuotes = false
                        }
                    } else {
                        cell.append(ch)
                    }
                }
                ch == '"' -> inQuotes = true
                ch == ',' -> {
                    currentRow += cell.toString()
                    cell.setLength(0)
                }
                ch == '\r' -> Unit
                ch == '\n' -> {
                    currentRow += cell.toString()
                    cell.setLength(0)
                    if (currentRow.any { it.isNotEmpty() }) {
                        rows += currentRow.toList()
                        if (rows.size >= maxRows) {
                            clippedByRows = i + 1 < cleaned.length
                            currentRow.clear()
                            break
                        }
                    }
                    currentRow.clear()
                }
                else -> cell.append(ch)
            }
            i++
        }

        if (!clippedByRows && (cell.isNotEmpty() || currentRow.isNotEmpty())) {
            currentRow += cell.toString()
            if (currentRow.any { it.isNotEmpty() }) {
                rows += currentRow.toList()
            }
        }

        return ParsedCsvData(
            rows = rows,
            truncated = raw.truncated || clippedByRows
        )
    }

    fun parsePlainTextPreview(file: File, maxChars: Int = 350_000): ParsedTextData {
        return readCappedText(file, maxChars)
    }

    fun parseRtfPreview(file: File, maxChars: Int = 350_000): ParsedTextData {
        val raw = readCappedText(file, maxChars * 2)
        val stripped = stripRtfToPlainText(raw.text)
        return ParsedTextData(
            text = if (stripped.length > maxChars) stripped.substring(0, maxChars) else stripped,
            truncated = raw.truncated || stripped.length > maxChars
        )
    }

    fun stripRtfToPlainText(rtf: String): String {
        val out = StringBuilder()
        var i = 0
        var groupDepth = 0
        var skipGroupDepth = Int.MAX_VALUE
        val skipDestinations = setOf(
            "fonttbl", "colortbl", "stylesheet", "info", "pict", "object", "header", "footer",
            "headerl", "headerr", "headerf", "footerl", "footerr", "footerf", "*\\generator"
        )

        while (i < rtf.length) {
            val c = rtf[i]
            when (c) {
                '{' -> {
                    groupDepth++
                    i++
                }
                '}' -> {
                    if (groupDepth <= skipGroupDepth) {
                        skipGroupDepth = Int.MAX_VALUE
                    }
                    groupDepth = (groupDepth - 1).coerceAtLeast(0)
                    i++
                }
                '\\' -> {
                    if (i + 1 >= rtf.length) break
                    val next = rtf[i + 1]
                    if (next == '\\' || next == '{' || next == '}') {
                        if (groupDepth < skipGroupDepth) out.append(next)
                        i += 2
                    } else if (next == '\'') {
                        if (i + 3 < rtf.length) {
                            val hex = rtf.substring(i + 2, i + 4)
                            val code = hex.toIntOrNull(16)
                            if (code != null && groupDepth < skipGroupDepth) {
                                out.append(code.toChar())
                            }
                            i += 4
                        } else {
                            i += 2
                        }
                    } else if (next == '*') {
                        if (skipGroupDepth == Int.MAX_VALUE) {
                            skipGroupDepth = groupDepth
                        }
                        i += 2
                    } else if (next == '~') {
                        if (groupDepth < skipGroupDepth) out.append(' ')
                        i += 2
                    } else if (next == '\n' || next == '\r') {
                        if (groupDepth < skipGroupDepth) out.append('\n')
                        i += 2
                    } else {
                        var j = i + 1
                        while (j < rtf.length && rtf[j].isLetter()) j++
                        val word = rtf.substring(i + 1, j)
                        if (j < rtf.length && (rtf[j] == '-' || rtf[j].isDigit())) {
                            if (rtf[j] == '-') j++
                            while (j < rtf.length && rtf[j].isDigit()) j++
                        }
                        if (j < rtf.length && rtf[j] == ' ') j++

                        if (word in skipDestinations && skipGroupDepth == Int.MAX_VALUE) {
                            skipGroupDepth = groupDepth
                        } else if (groupDepth < skipGroupDepth) {
                            when (word) {
                                "par", "line" -> out.append('\n')
                                "tab" -> out.append('\t')
                            }
                        }
                        i = j
                    }
                }
                '\r', '\n' -> i++
                else -> {
                    if (groupDepth < skipGroupDepth) {
                        out.append(c)
                    }
                    i++
                }
            }
        }
        return out.toString()
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }

    fun parseZipEntries(file: File, maxEntries: Int = 500): List<ZipEntrySummary> {
        ZipFile(file).use { zip ->
            val entries = zip.entries()
            val list = ArrayList<ZipEntrySummary>()
            while (entries.hasMoreElements() && list.size < maxEntries) {
                val e = entries.nextElement()
                list += ZipEntrySummary(
                    name = e.name,
                    isDirectory = e.isDirectory,
                    sizeBytes = e.size.coerceAtLeast(0L),
                    compressedBytes = e.compressedSize.coerceAtLeast(0L)
                )
            }
            return list
        }
    }

    fun readZipEntryBytes(file: File, entryName: String, maxBytes: Int = 512_000): ByteArray? {
        return runCatching {
            ZipFile(file).use { zip ->
                zip.readEntryBytesCapped(entryName, maxBytes)
            }
        }.getOrNull()
    }

    private fun readCappedText(file: File, maxChars: Int): ParsedTextData {
        file.inputStream().bufferedReader(Charset.forName("UTF-8")).use { reader ->
            val buf = CharArray(maxChars + 1)
            var total = 0
            while (total < buf.size) {
                val read = reader.read(buf, total, buf.size - total)
                if (read <= 0) break
                total += read
            }
            val truncated = total > maxChars
            val len = if (truncated) maxChars else total
            return ParsedTextData(
                text = String(buf, 0, len),
                truncated = truncated
            )
        }
    }

    private fun isZipFileSignature(file: File): Boolean {
        if (!file.exists() || file.length() < 4L) return false
        return runCatching {
            file.inputStream().use { input ->
                val b0 = input.read()
                val b1 = input.read()
                b0 == 0x50 && b1 == 0x4B
            }
        }.getOrDefault(false)
    }

    private fun ZipFile.readEntryBytesCapped(entryName: String, maxBytes: Int): ByteArray? {
        val entry = getEntry(entryName) ?: return null
        if (entry.size > maxBytes.toLong() && entry.size > 0L) return null
        return getInputStream(entry).use { input ->
            val buf = ByteArray(8192)
            val out = java.io.ByteArrayOutputStream()
            var total = 0
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                if (total + read > maxBytes) {
                    return null
                }
                out.write(buf, 0, read)
                total += read
            }
            out.toByteArray()
        }
    }

    private fun parseSecureXml(bytes: ByteArray): org.w3c.dom.Document {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isExpandEntityReferences = false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        return factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
    }

    private fun localNameOf(node: Node): String {
        return node.localName ?: node.nodeName.substringAfter(':')
    }

    private fun firstElementByLocalName(root: Element, name: String): Element? {
        val children = root.childNodes
        for (i in 0 until children.length) {
            val n = children.item(i)
            if (n.nodeType == Node.ELEMENT_NODE) {
                val el = n as Element
                if (localNameOf(el) == name) return el
                firstElementByLocalName(el, name)?.let { return it }
            }
        }
        return null
    }

    private fun allElementsByLocalName(root: Element, name: String): List<Element> {
        val result = mutableListOf<Element>()
        fun walk(node: Node) {
            val children = node.childNodes
            for (i in 0 until children.length) {
                val child = children.item(i)
                if (child.nodeType == Node.ELEMENT_NODE) {
                    val el = child as Element
                    if (localNameOf(el) == name) result += el
                    walk(el)
                }
            }
        }
        if (localNameOf(root) == name) result += root
        walk(root)
        return result
    }

    private fun extractWordParagraphText(pElement: Element): String {
        val sb = StringBuilder()
        fun walk(node: Node) {
            if (node.nodeType == Node.ELEMENT_NODE) {
                val el = node as Element
                when (localNameOf(el)) {
                    "t" -> sb.append(el.textContent.orEmpty())
                    "tab" -> sb.append('\t')
                    "br", "cr" -> sb.append('\n')
                    else -> {
                        val ch = el.childNodes
                        for (i in 0 until ch.length) walk(ch.item(i))
                    }
                }
            }
        }
        walk(pElement)
        return sb.toString().trim()
    }

    private fun detectWordHeadingLevel(pElement: Element): Int? {
        val pPr = firstElementByLocalName(pElement, "pPr") ?: return null
        val pStyle = firstElementByLocalName(pPr, "pStyle") ?: return null
        val valAttr = pStyle.getAttribute("w:val")
            .ifBlank { pStyle.getAttribute("val") }
            .trim()
        return when {
            valAttr.equals("Title", ignoreCase = true) -> 1
            valAttr.equals("Subtitle", ignoreCase = true) -> 2
            valAttr.startsWith("Heading", ignoreCase = true) ->
                valAttr.removePrefix("Heading").removePrefix("heading").trim().toIntOrNull()?.coerceIn(1, 3) ?: 1
            else -> null
        }
    }

    private fun extractWordTable(tblElement: Element): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val children = tblElement.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child.nodeType == Node.ELEMENT_NODE && localNameOf(child) == "tr") {
                val cells = mutableListOf<String>()
                val rowChildren = child.childNodes
                for (j in 0 until rowChildren.length) {
                    val cellNode = rowChildren.item(j)
                    if (cellNode.nodeType == Node.ELEMENT_NODE && localNameOf(cellNode) == "tc") {
                        val paras = allElementsByLocalName(cellNode as Element, "p")
                            .map { extractWordParagraphText(it) }
                            .filter { it.isNotBlank() }
                        cells += paras.joinToString("\n")
                    }
                }
                if (cells.isNotEmpty()) rows += cells
            }
        }
        return rows
    }

    private fun readSharedStrings(zip: ZipFile): List<String> {
        val entry = zip.getEntry("xl/sharedStrings.xml") ?: return emptyList()
        val bytes = zip.readEntryBytesCapped(entry.name, 4 * 1024 * 1024) ?: return emptyList()
        val doc = parseSecureXml(bytes)
        return allElementsByLocalName(doc.documentElement, "si").map { si ->
            allElementsByLocalName(si, "t").joinToString("") { it.textContent.orEmpty() }
        }
    }

    private fun readWorkbookRels(zip: ZipFile): Map<String, String> {
        val entry = zip.getEntry("xl/_rels/workbook.xml.rels") ?: return emptyMap()
        val bytes = zip.readEntryBytesCapped(entry.name, 512 * 1024) ?: return emptyMap()
        val doc = parseSecureXml(bytes)
        val map = mutableMapOf<String, String>()
        allElementsByLocalName(doc.documentElement, "Relationship").forEach { rel ->
            val id = rel.getAttribute("Id")
            val target = rel.getAttribute("Target")
            if (id.isNotBlank() && target.isNotBlank()) {
                val resolved = if (target.startsWith("/")) target.drop(1) else "xl/$target"
                map[id] = resolved
            }
        }
        return map
    }

    private fun readWorkbookSheetList(zip: ZipFile, relTargets: Map<String, String>): List<Pair<String, String>> {
        val entry = zip.getEntry("xl/workbook.xml") ?: return emptyList()
        val bytes = zip.readEntryBytesCapped(entry.name, 512 * 1024) ?: return emptyList()
        val doc = parseSecureXml(bytes)
        return allElementsByLocalName(doc.documentElement, "sheet").mapIndexedNotNull { idx, el ->
            val name = el.getAttribute("name").ifBlank { "Sheet ${idx + 1}" }
            val rId = el.getAttributeNS("http://schemas.openxmlformats.org/officeDocument/2006/relationships", "id")
                .ifBlank { el.getAttribute("r:id") }
            val target = relTargets[rId] ?: "xl/worksheets/sheet${idx + 1}.xml"
            name to target
        }
    }

    private fun parseWorksheetXml(bytes: ByteArray, sharedStrings: List<String>): List<List<String>> {
        val doc = parseSecureXml(bytes)
        val rowElements = allElementsByLocalName(doc.documentElement, "row").take(300)
        val rawRows = mutableListOf<Map<Int, String>>()
        var maxCol = 0

        for (rowEl in rowElements) {
            val cellMap = mutableMapOf<Int, String>()
            val cells = allElementsByLocalName(rowEl, "c")
            var fallbackCol = 0
            for (cEl in cells) {
                val ref = cEl.getAttribute("r")
                val colIdx = if (ref.isNotBlank()) excelRefToColumnIndex(ref).coerceAtMost(31) else fallbackCol.coerceAtMost(31)
                fallbackCol = colIdx + 1
                val cellType = cEl.getAttribute("t")
                val value = when (cellType) {
                    "s" -> {
                        val idx = firstElementByLocalName(cEl, "v")?.textContent?.trim()?.toIntOrNull()
                        if (idx != null && idx in sharedStrings.indices) sharedStrings[idx] else ""
                    }
                    "inlineStr" -> allElementsByLocalName(cEl, "t").joinToString("") { it.textContent.orEmpty() }
                    "b" -> if (firstElementByLocalName(cEl, "v")?.textContent?.trim() == "1") "TRUE" else "FALSE"
                    else -> firstElementByLocalName(cEl, "v")?.textContent.orEmpty()
                }
                if (value.isNotEmpty()) {
                    cellMap[colIdx] = value
                    if (colIdx > maxCol) maxCol = colIdx
                }
            }
            if (cellMap.isNotEmpty()) {
                rawRows += cellMap
            }
        }

        val colCount = (maxCol + 1).coerceIn(1, 32)
        return rawRows.map { rowMap ->
            (0 until colCount).map { col -> rowMap[col].orEmpty() }
        }
    }

    private fun excelRefToColumnIndex(ref: String): Int {
        var col = 0
        for (ch in ref) {
            if (!ch.isLetter()) break
            col = col * 26 + (ch.uppercaseChar() - 'A' + 1)
        }
        return (col - 1).coerceAtLeast(0)
    }

    private fun extractSlideParagraphs(xmlBytes: ByteArray): List<String> {
        val doc = parseSecureXml(xmlBytes)
        return allElementsByLocalName(doc.documentElement, "p").mapNotNull { pEl ->
            val text = allElementsByLocalName(pEl, "t")
                .joinToString("") { it.textContent.orEmpty() }
                .trim()
            text.takeIf { it.isNotBlank() }
        }
    }

    private fun extractTrailingNumber(name: String): Int {
        val digits = name.substringAfterLast('/').filter { it.isDigit() }
        return digits.toIntOrNull() ?: 0
    }

    private fun normalizeZipPath(path: String): String {
        val parts = mutableListOf<String>()
        for (seg in path.replace('\\', '/').split('/')) {
            when {
                seg.isBlank() || seg == "." -> Unit
                seg == ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                else -> parts += seg
            }
        }
        return parts.joinToString("/")
    }

    private fun extractHtmlTextParagraphs(html: String): Pair<String?, List<String>> {
        val titleMatch = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)
        val docTitle = titleMatch?.groupValues?.getOrNull(1)
            ?.let(::decodeBasicHtmlEntities)
            ?.trim()
            ?.takeIf { it.isNotBlank() }

        val withoutScripts = html
            .replace(Regex("<head[^>]*>.*?</head>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "")
            .replace(Regex("<script[^>]*>.*?</script>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "")
            .replace(Regex("<style[^>]*>.*?</style>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "")
            .replace(Regex("</?(p|div|h1|h2|h3|h4|h5|h6|li|tr|br)[^>]*>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("<[^>]+>"), "")

        val paragraphs = decodeBasicHtmlEntities(withoutScripts)
            .lines()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .take(1200)

        return docTitle to paragraphs
    }

    private fun decodeBasicHtmlEntities(input: String): String {
        return input
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
    }

    private fun extractReadableBinaryTextBlocks(file: File, maxScanBytes: Int = 512 * 1024): List<String> {
        val bytes = runCatching {
            file.inputStream().use { input ->
                val buf = ByteArray(maxScanBytes)
                val read = input.read(buf)
                if (read > 0) buf.copyOf(read) else ByteArray(0)
            }
        }.getOrDefault(ByteArray(0))
        if (bytes.isEmpty()) return emptyList()

        val blocks = mutableListOf<String>()
        val asciiRun = StringBuilder()
        for (b in bytes) {
            val ch = b.toInt() and 0xFF
            if (ch in 32..126 || ch == 10 || ch == 13 || ch == 9) {
                asciiRun.append(ch.toChar())
            } else {
                if (asciiRun.length >= 24) {
                    val text = asciiRun.toString().trim()
                    if (text.count { it.isLetterOrDigit() } >= 12) {
                        blocks += text
                    }
                }
                asciiRun.setLength(0)
            }
        }
        if (asciiRun.length >= 24) {
            val text = asciiRun.toString().trim()
            if (text.count { it.isLetterOrDigit() } >= 12) {
                blocks += text
            }
        }
        return blocks.distinct().take(120)
    }
}
