package com.liulian.writing

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStreamReader
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler

private val pictures = setOf("jpg", "jpeg", "png", "gif", "bmp", "webp", "heic", "heif", "avif", "tif", "tiff")
private val videos = setOf("mp4", "m4v", "mov", "webm", "mkv", "avi", "flv", "3gp", "mpeg", "mpg", "wmv", "m2ts")
private val documents = setOf("docx", "xlsx", "pptx", "odt", "ods", "odp", "epub")
private val spreadsheet = Regex("xl/worksheets/sheet[0-9]+\\.xml")
private val slide = Regex("ppt/slides/slide[0-9]+\\.xml")

internal fun inspectAttachment(file: File, name: String, mime: String): ChatFile {
    val ext = name.substringAfterLast('.', "").lowercase()
    fun result(kind: String, text: String = "") = ChatFile(name, text, kind, file.length(), file.name)
    val header = ByteArray(16)
    file.inputStream().use { it.read(header) }
    val signature = header.toString(Charsets.ISO_8859_1)
    return when {
        signature.startsWith("%PDF-") || ext == "pdf" || mime == "application/pdf" -> result("pdf")
        ext in pictures ||
            (mime.startsWith("image/") && mime != "image/svg+xml") ||
            signature.startsWith("ÿØÿ") ||
            signature.startsWith("\u0089PNG") ||
            signature.startsWith("GIF8") ||
            signature.startsWith("WEBP", 8) -> result("image")
        ext in videos || mime.startsWith("video/") || (signature.startsWith("ftyp", 4) && !mime.startsWith("audio/")) ->
            result("video")
        ext in documents ->
            runCatching { documentText(file, ext) }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?.let { result("document", it) } ?: result("binary")
        mime.startsWith("audio/") || signature.startsWith("PK\u0003\u0004") -> result("binary")
        else -> {
            val encoding =
                when {
                    signature.startsWith("ÿþ") || signature.startsWith("þÿ") -> Charsets.UTF_16
                    else -> Charsets.UTF_8
                }
            val text =
                readTextPrefix(file, encoding)
                    ?: if (ext in setOf("txt", "csv", "md") && encoding == Charsets.UTF_8)
                        readTextPrefix(file, Charset.forName("GB18030"))
                    else null
            if (text.isNullOrBlank()) result("binary")
            else result(if (text.length > MAX_ATTACHMENT_CHARS) "excerpt" else "text", text.clipped())
        }
    }
}

private fun String.clipped() = take(MAX_ATTACHMENT_CHARS).dropLastWhile { it.isHighSurrogate() }

// 不认识的扩展名也可能对应源码或纯文字笔记
// 解码失败时不能用乱码代替也不能把截取的开头当成完整文件
private fun readTextPrefix(file: File, encoding: Charset): String? =
    try {
        InputStreamReader(file.inputStream(), encoding.newDecoder()).use { reader ->
            val chunk = CharArray(4096)
            buildString {
                    while (length <= MAX_ATTACHMENT_CHARS + 1) {
                        val count = reader.read(chunk)
                        if (count == -1) break
                        for (i in 0 until count) if (chunk[i].isISOControl() && chunk[i] !in "\r\n\t\u000c") return null
                        append(chunk, 0, count)
                    }
                }
                .removePrefix("\uFEFF")
        }
    } catch (_: java.nio.charset.CharacterCodingException) {
        null
    }

// 只在内存里读取需要的文档片段
// 即使跳过的文件也要计入解压总量以免关闭条目时无限读取
private fun documentText(file: File, ext: String): String {
    val parts = linkedMapOf<String, ByteArray>()
    var remaining = 6 * 1024 * 1024
    val buffer = ByteArray(8192)
    ZipInputStream(file.inputStream().buffered()).use { zip ->
        var count = 0
        while (true) {
            val path = zip.nextEntry?.name ?: break
            require(++count <= 512 && path.length <= 512)
            val selected =
                when (ext) {
                    "docx" -> path == "word/document.xml"
                    "pptx" -> path.matches(slide)
                    "xlsx" -> path == "xl/sharedStrings.xml" || path.matches(spreadsheet)
                    "epub" -> path.endsWith(".xhtml", true) || path.endsWith(".html", true)
                    else -> path == "content.xml"
                }
            val part = if (selected) ByteArrayOutputStream() else null
            while (true) {
                val n = zip.read(buffer)
                if (n < 0) break
                remaining -= n
                require(remaining >= 0)
                part?.write(buffer, 0, n)
            }
            if (part != null) parts[path] = part.toByteArray()
        }
    }
    val shared = mutableListOf<String>()
    val text = StringBuilder()
    val parser = SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser()
    val ordered =
        parts.keys.sortedBy {
            if (it == "xl/sharedStrings.xml") -1
            else it.substringAfterLast('/').filter(Char::isDigit).toIntOrNull() ?: 0
        }
    for (path in ordered) {
        if (text.length >= MAX_ATTACHMENT_CHARS) break
        val bytes = parts.getValue(path)
        // 只接受指定的文本编码并在解析前拦下文档类型声明
        // 这样旧系统就算不能禁用这类声明也不会解析它们
        val xml = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        require('\u0000' !in xml && "<!DOCTYPE" !in xml && "<!ENTITY" !in xml)
        val strings = path == "xl/sharedStrings.xml"
        val cell = StringBuilder()
        var depth = 0
        var ignored = 0
        var visible = 0
        var indexed = false
        parser.parse(
            org.xml.sax.InputSource(xml.reader()),
            object : DefaultHandler() {
                override fun resolveEntity(publicId: String?, systemId: String?) = throw SAXException("不加载外部资源")

                override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
                    require(++depth <= 96 && attributes.length <= 128)
                    if (ignored != 0 || localName in setOf("head", "style", "script", "del", "annotation")) {
                        ignored++
                        return
                    }
                    if (localName == "c") indexed = attributes.getValue("t") == "s"
                    if (localName == "c" || localName == "si") cell.setLength(0)
                    val show =
                        when (ext) {
                            "docx",
                            "pptx" -> localName == "t"
                            "xlsx" -> localName == "v" || localName == "t"
                            "epub" -> localName == "body"
                            else -> localName == "p" || localName == "h"
                        }
                    if (show && visible == 0) visible = depth
                    if (localName == "tab") text.append('\t')
                }

                override fun characters(ch: CharArray, start: Int, length: Int) {
                    if (ignored == 0 && visible > 0 && text.length < MAX_ATTACHMENT_CHARS) {
                        val out = if (ext == "xlsx") cell else text
                        out.append(ch, start, minOf(length, MAX_ATTACHMENT_CHARS - out.length))
                    }
                }

                override fun endElement(uri: String, localName: String, qName: String) {
                    if (visible == depth--) visible = 0
                    if (ignored != 0) {
                        ignored--
                        return
                    }
                    if (text.length >= MAX_ATTACHMENT_CHARS) return
                    when (localName) {
                        "si" ->
                            if (strings) {
                                require(shared.size < 20_000)
                                shared.add(cell.toString())
                            }
                        "c" ->
                            if (ext == "xlsx") {
                                val value = if (indexed) shared[cell.toString().trim().toInt()] else cell.toString()
                                text
                                    .append(value, 0, minOf(value.length, MAX_ATTACHMENT_CHARS - text.length))
                                    .append('\t')
                            }
                        "p",
                        "br",
                        "h",
                        "li",
                        "row",
                        "tr",
                        "table-row" -> text.append('\n')
                    }
                }
            },
        )
        if (!strings) text.append('\n')
    }
    return text.toString().trim().clipped()
}
