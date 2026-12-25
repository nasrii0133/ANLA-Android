package com.nasrii0133.anla.document

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.StringReader
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParserFactory
import kotlin.coroutines.coroutineContext

/**
 * Güvenli, haricî ağır kütüphane gerektirmeyen OOXML (.docx) metin çıkarma işleyicisi.
 *
 * - ZIP bombası koruması: giriş sayısı, tek XML boyutu, toplam açılmış boyut ve sıkıştırma oranı sınırları.
 * - XXE / DTD koruması: dış varlıklar ve DOCTYPE çözünürlüğü devre dışı bırakılır.
 * - Paragraf, başlık, tablo satır/hücre metinleri ve isteğe bağlı belge başlığı çıkarılır.
 * - Şifre korumalı (OLE2) veya yalnızca gömülü görsel içeren Word belgeleri güvenle tespit edilir.
 */
class WordDocumentProcessor(
    private val maxCompressedBytes: Long = DocumentLimits.MAX_DOCX_COMPRESSED_BYTES,
    private val maxTotalUncompressedBytes: Long = DocumentLimits.MAX_DOCX_UNCOMPRESSED_BYTES,
    private val maxSingleXmlBytes: Long = DocumentLimits.MAX_DOCX_SINGLE_XML_BYTES,
    private val maxEntryCount: Int = DocumentLimits.MAX_DOCX_ENTRY_COUNT,
    private val maxOutputChars: Int = DocumentLimits.MAX_EXTRACTED_TEXT_CHARS
) : DocumentProcessor {

    override val supportedTypes: Set<DocumentType> = setOf(DocumentType.DOCX)

    override suspend fun extractText(
        context: Context,
        document: SelectedDocument,
        onProgress: ((String) -> Unit)?
    ): DocumentProcessingResult = withContext(Dispatchers.IO) {
        onProgress?.invoke("Word belgesi okunuyor...")
        try {
            val stream = context.contentResolver.openInputStream(document.uri)
                ?: return@withContext DocumentProcessingResult.Failure(
                    reason = DocumentErrorReason.INVALID_OR_CORRUPTED,
                    message = "Word belgesi açılamadı."
                )

            stream.use { input ->
                extractFromStream(input)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            DocumentProcessingResult.Failure(
                reason = DocumentErrorReason.INVALID_OR_CORRUPTED,
                message = "Word belgesine okuma erişimi sağlanamadı."
            )
        } catch (_: Exception) {
            DocumentProcessingResult.Failure(
                reason = DocumentErrorReason.INVALID_OR_CORRUPTED,
                message = "Belge bozuk veya desteklenmeyen bir Word biçiminde olabilir."
            )
        }
    }

    suspend fun extractFromStream(inputStream: InputStream): DocumentProcessingResult {
        val compressedOut = ByteArrayOutputStream()
        val copyBuf = ByteArray(8 * 1024)
        var totalCompressed = 0L

        while (true) {
            coroutineContext.ensureActive()
            val read = inputStream.read(copyBuf)
            if (read <= 0) break
            totalCompressed += read
            if (totalCompressed > maxCompressedBytes) {
                val maxMb = maxCompressedBytes / (1024L * 1024L)
                return DocumentProcessingResult.Failure(
                    reason = DocumentErrorReason.FILE_TOO_LARGE,
                    message = "Word belgesi boyutu sınırı aşıyor. En fazla $maxMb MB desteklenmektedir."
                )
            }
            compressedOut.write(copyBuf, 0, read)
        }

        return extractFromBytes(compressedOut.toByteArray())
    }

    suspend fun extractFromBytes(rawBytes: ByteArray): DocumentProcessingResult {
        if (rawBytes.isEmpty()) {
            return DocumentProcessingResult.Failure(
                reason = DocumentErrorReason.EMPTY_DOCUMENT,
                message = "Bu Word belgesinden okunabilir metin çıkarılamadı."
            )
        }

        if (rawBytes.size.toLong() > maxCompressedBytes) {
            val maxMb = maxCompressedBytes / (1024L * 1024L)
            return DocumentProcessingResult.Failure(
                reason = DocumentErrorReason.FILE_TOO_LARGE,
                message = "Word belgesi boyutu sınırı aşıyor. En fazla $maxMb MB desteklenmektedir."
            )
        }

        // OLE2 imzası: Şifreli / parola korumalı DOCX
        if (isOle2Header(rawBytes)) {
            return DocumentProcessingResult.Failure(
                reason = DocumentErrorReason.PASSWORD_PROTECTED,
                message = "Şifre korumalı Word belgeleri henüz desteklenmiyor."
            )
        }

        if (!isZipHeader(rawBytes)) {
            return DocumentProcessingResult.Failure(
                reason = DocumentErrorReason.INVALID_OR_CORRUPTED,
                message = "Belge bozuk veya desteklenmeyen bir Word biçiminde olabilir."
            )
        }

        var documentXmlBytes: ByteArray? = null
        var corePropsXmlBytes: ByteArray? = null
        var hasMediaEntries = false
        var hasEncryptionEntry = false
        var entryCount = 0
        var totalUncompressedRead = 0L

        try {
            ZipInputStream(ByteArrayInputStream(rawBytes)).use { zis ->
                while (true) {
                    coroutineContext.ensureActive()
                    val entry = zis.nextEntry ?: break
                    entryCount++
                    if (entryCount > maxEntryCount) {
                        return DocumentProcessingResult.Failure(
                            reason = DocumentErrorReason.FILE_TOO_LARGE,
                            message = "Word belgesi güvenlik sınırlarını aşıyor (çok fazla arşiv bileşeni)."
                        )
                    }

                    val name = entry.name.replace('\\', '/').trimStart('/')
                    if (name.contains("..")) {
                        return DocumentProcessingResult.Failure(
                            reason = DocumentErrorReason.INVALID_OR_CORRUPTED,
                            message = "Belge bozuk veya desteklenmeyen bir Word biçiminde olabilir."
                        )
                    }

                    if (name.equals("EncryptionInfo", ignoreCase = true) ||
                        name.equals("EncryptedPackage", ignoreCase = true)
                    ) {
                        hasEncryptionEntry = true
                    }

                    if (name.startsWith("word/media/", ignoreCase = true) && !entry.isDirectory) {
                        hasMediaEntries = true
                    }

                    val isTargetDocument = name.equals("word/document.xml", ignoreCase = true)
                    val isCoreProps = name.equals("docProps/core.xml", ignoreCase = true)

                    if (isTargetDocument || isCoreProps) {
                        val entryLimit = if (isTargetDocument) maxSingleXmlBytes else 256L * 1024L
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(8 * 1024)
                        var entryRead = 0L

                        while (true) {
                            coroutineContext.ensureActive()
                            val n = zis.read(buf)
                            if (n <= 0) break
                            entryRead += n
                            totalUncompressedRead += n

                            if (entryRead > entryLimit || totalUncompressedRead > maxTotalUncompressedBytes) {
                                return DocumentProcessingResult.Failure(
                                    reason = DocumentErrorReason.FILE_TOO_LARGE,
                                    message = "Word belgesinin açılmış boyutu güvenlik sınırlarını aşıyor."
                                )
                            }

                            if (totalUncompressedRead > 1_048_576L && rawBytes.isNotEmpty()) {
                                val ratio = totalUncompressedRead.toDouble() / rawBytes.size.toDouble()
                                if (ratio > DocumentLimits.MAX_DOCX_COMPRESSION_RATIO) {
                                    return DocumentProcessingResult.Failure(
                                        reason = DocumentErrorReason.INVALID_OR_CORRUPTED,
                                        message = "Word belgesi olağandışı sıkıştırma oranı nedeniyle güvenlik amacıyla reddedildi."
                                    )
                                }
                            }
                            out.write(buf, 0, n)
                        }

                        if (isTargetDocument) {
                            if (documentXmlBytes != null) {
                                return DocumentProcessingResult.Failure(
                                    reason = DocumentErrorReason.INVALID_OR_CORRUPTED,
                                    message = "Word belgesinde mükerrer içerik girişi tespit edildi; dosya bozuk olabilir."
                                )
                            }
                            documentXmlBytes = out.toByteArray()
                        } else {
                            corePropsXmlBytes = out.toByteArray()
                        }
                    } else if (!entry.isDirectory) {
                        // Diğer girişlerin açılmış boyutunu da güvenlik için takip et
                        val skipBuf = ByteArray(4 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = zis.read(skipBuf)
                            if (n <= 0) break
                            totalUncompressedRead += n
                            if (totalUncompressedRead > maxTotalUncompressedBytes) {
                                return DocumentProcessingResult.Failure(
                                    reason = DocumentErrorReason.FILE_TOO_LARGE,
                                    message = "Word belgesinin açılmış boyutu güvenlik sınırlarını aşıyor."
                                )
                            }
                        }
                    }

                    zis.closeEntry()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return DocumentProcessingResult.Failure(
                reason = DocumentErrorReason.INVALID_OR_CORRUPTED,
                message = "Belge bozuk veya desteklenmeyen bir Word biçiminde olabilir."
            )
        }

        if (hasEncryptionEntry) {
            return DocumentProcessingResult.Failure(
                reason = DocumentErrorReason.PASSWORD_PROTECTED,
                message = "Şifre korumalı Word belgeleri henüz desteklenmiyor."
            )
        }

        val docXml = documentXmlBytes ?: return DocumentProcessingResult.Failure(
            reason = DocumentErrorReason.INVALID_OR_CORRUPTED,
            message = "Belge bozuk veya desteklenmeyen bir Word biçiminde olabilir."
        )

        val parsed = try {
            parseWordDocumentXml(docXml)
        } catch (_: Exception) {
            return DocumentProcessingResult.Failure(
                reason = DocumentErrorReason.INVALID_OR_CORRUPTED,
                message = "Word belge içeriği ayrıştırılamadı. Dosya bozuk olabilir."
            )
        }

        val title = corePropsXmlBytes?.let { parseCoreTitleSafe(it) }
        val extractedText = parsed.text.trim()

        if (extractedText.isBlank()) {
            val message = if (hasMediaEntries || parsed.hasEmbeddedImages) {
                "Bu Word belgesinden okunabilir metin çıkarılamadı. Belge yalnızca gömülü görsel içeriyor olabilir; gömülü görsellerin OCR ile okunması bu sürümde desteklenmemektedir."
            } else {
                "Bu Word belgesinden okunabilir metin çıkarılamadı."
            }
            return DocumentProcessingResult.Failure(
                reason = DocumentErrorReason.EMPTY_DOCUMENT,
                message = message
            )
        }

        if (extractedText.length > maxOutputChars) {
            return DocumentProcessingResult.Failure(
                reason = DocumentErrorReason.FILE_TOO_LARGE,
                message = "Word belgesindeki metin desteklenen karakter sınırını ($maxOutputChars karakter) aşıyor."
            )
        }

        val warnings = mutableListOf<String>()
        if (hasMediaEntries || parsed.hasEmbeddedImages) {
            warnings.add("Belgedeki gömülü görsellerin içeriği bu sürümde OCR ile okunmamaktadır; yalnızca metin ve tablolar analiz edildi.")
        }

        return DocumentProcessingResult.Extracted(
            text = extractedText,
            extractionMethod = ExtractionMethod.DOCX_TEXT,
            pageCount = null,
            warnings = warnings,
            detectedTitle = title
        )
    }

    private data class ParsedWordXml(
        val text: String,
        val hasEmbeddedImages: Boolean
    )

    private fun createSecureSaxFactory(): SAXParserFactory {
        return SAXParserFactory.newInstance().apply {
            isNamespaceAware = true
            isValidating = false
            setFeatureSafe("http://apache.org/xml/features/disallow-doctype-decl", true)
            setFeatureSafe("http://xml.org/sax/features/external-general-entities", false)
            setFeatureSafe("http://xml.org/sax/features/external-parameter-entities", false)
            setFeatureSafe("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
        }
    }

    private fun SAXParserFactory.setFeatureSafe(name: String, value: Boolean) {
        try {
            setFeature(name, value)
        } catch (_: Exception) {
            // Android Expat/Xerces sürümlerinde desteklenmeyen opsiyonel flag'leri sessiz geç.
        }
    }

    private fun parseWordDocumentXml(xmlBytes: ByteArray): ParsedWordXml {
        val blocks = mutableListOf<String>()
        var hasEmbeddedImages = false

        val handler = object : DefaultHandler() {
            private var inTextElement = false
            private var inTable = false
            private var inTableRow = false
            private var inTableCell = false
            private val currentParagraph = StringBuilder()
            private val currentCellParagraphs = mutableListOf<String>()
            private val currentRowCells = mutableListOf<String>()

            override fun resolveEntity(publicId: String?, systemId: String?): InputSource {
                return InputSource(StringReader(""))
            }

            override fun startElement(
                uri: String?,
                localName: String?,
                qName: String?,
                attributes: Attributes?
            ) {
                val tag = (localName?.takeIf { it.isNotEmpty() } ?: qName?.substringAfter(':')).orEmpty()
                when (tag) {
                    "tbl" -> {
                        inTable = true
                    }

                    "tr" -> {
                        if (inTable) {
                            inTableRow = true
                            currentRowCells.clear()
                        }
                    }

                    "tc" -> {
                        if (inTableRow) {
                            inTableCell = true
                            currentCellParagraphs.clear()
                        }
                    }

                    "p" -> {
                        currentParagraph.clear()
                    }

                    "t", "instrText" -> {
                        if (tag == "t") {
                            inTextElement = true
                        }
                    }

                    "tab" -> {
                        currentParagraph.append('\t')
                    }

                    "br", "cr" -> {
                        currentParagraph.append('\n')
                    }

                    "drawing", "pict", "imagedata", "blip" -> {
                        hasEmbeddedImages = true
                    }
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (inTextElement && length > 0) {
                    currentParagraph.append(ch, start, length)
                }
            }

            override fun endElement(uri: String?, localName: String?, qName: String?) {
                val tag = (localName?.takeIf { it.isNotEmpty() } ?: qName?.substringAfter(':')).orEmpty()
                when (tag) {
                    "t" -> {
                        inTextElement = false
                    }

                    "p" -> {
                        val cleaned = currentParagraph.toString().trim()
                        if (cleaned.isNotEmpty()) {
                            if (inTableCell) {
                                currentCellParagraphs.add(cleaned)
                            } else {
                                blocks.add(cleaned)
                            }
                        }
                        currentParagraph.clear()
                    }

                    "tc" -> {
                        if (inTableCell) {
                            val cellText = currentCellParagraphs.joinToString(" ").trim()
                            currentRowCells.add(cellText)
                            currentCellParagraphs.clear()
                            inTableCell = false
                        }
                    }

                    "tr" -> {
                        if (inTableRow) {
                            val nonEmpty = currentRowCells.any { it.isNotBlank() }
                            if (nonEmpty) {
                                blocks.add(currentRowCells.joinToString(" | ") { it.ifBlank { "-" } })
                            }
                            currentRowCells.clear()
                            inTableRow = false
                        }
                    }

                    "tbl" -> {
                        inTable = false
                    }
                }
            }
        }

        val parser = createSecureSaxFactory().newSAXParser()
        parser.parse(ByteArrayInputStream(xmlBytes), handler)

        val joined = blocks.joinToString("\n\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()

        return ParsedWordXml(text = joined, hasEmbeddedImages = hasEmbeddedImages)
    }

    private fun parseCoreTitleSafe(xmlBytes: ByteArray): String? {
        return try {
            var inTitle = false
            val sb = StringBuilder()
            val handler = object : DefaultHandler() {
                override fun resolveEntity(publicId: String?, systemId: String?): InputSource {
                    return InputSource(StringReader(""))
                }

                override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
                    val tag = (localName?.takeIf { it.isNotEmpty() } ?: qName?.substringAfter(':')).orEmpty()
                    if (tag == "title") inTitle = true
                }

                override fun characters(ch: CharArray, start: Int, length: Int) {
                    if (inTitle) sb.append(ch, start, length)
                }

                override fun endElement(uri: String?, localName: String?, qName: String?) {
                    val tag = (localName?.takeIf { it.isNotEmpty() } ?: qName?.substringAfter(':')).orEmpty()
                    if (tag == "title") inTitle = false
                }
            }
            createSecureSaxFactory().newSAXParser().parse(ByteArrayInputStream(xmlBytes), handler)
            sb.toString().trim().takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
    }

    private fun isZipHeader(bytes: ByteArray): Boolean {
        return bytes.size >= 4 &&
            bytes[0] == 0x50.toByte() &&
            bytes[1] == 0x4B.toByte() &&
            ((bytes[2] == 0x03.toByte() && bytes[3] == 0x04.toByte()) ||
                (bytes[2] == 0x05.toByte() && bytes[3] == 0x06.toByte()))
    }

    private fun isOle2Header(bytes: ByteArray): Boolean {
        return bytes.size >= 8 &&
            bytes[0] == 0xD0.toByte() &&
            bytes[1] == 0xCF.toByte() &&
            bytes[2] == 0x11.toByte() &&
            bytes[3] == 0xE0.toByte() &&
            bytes[4] == 0xA1.toByte() &&
            bytes[5] == 0xB1.toByte() &&
            bytes[6] == 0x1A.toByte() &&
            bytes[7] == 0xE1.toByte()
    }
}
