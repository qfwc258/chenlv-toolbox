package com.wb.mdgw.ai

import android.content.Context
import android.net.Uri
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * AI 对话附件：文档正文读取工具。
 *
 * 支持格式：
 *  - 纯文本：txt / md / markdown / json / csv / xml / html / log / 代码类文件，直接按 UTF-8 读取；
 *  - Word：docx，解包 zip 取 word/document.xml，提取所有 <w:t> 文本（段落换行）。
 *
 * PDF / 图片 / 二进制文件不支持文字提取，会返回可读的错误提示，
 * 避免把乱码塞进模型上下文。读取结果统一截断到 [MAX_CHARS] 字，防止超出上下文长度。
 */
object AiDocReader {

    const val MAX_CHARS = 20000

    /** 读取结果：ok=true 时 text 为正文；否则 error 为原因 */
    data class Result(val ok: Boolean, val text: String = "", val error: String = "")

    /** 文件选择器 MIME：文本 + Word */
    const val PICK_MIME = "*/*"

    /** 用于 qualifying 文件类型（Android SAF 对部分类型返回 application/octet-stream） */
    private val TEXT_EXT = setOf(
        "txt", "md", "markdown", "json", "csv", "tsv", "xml", "html", "htm",
        "log", "java", "kt", "py", "js", "ts", "css", "sql", "yaml", "yml", "ini", "properties"
    )

    fun displayName(context: Context, uri: Uri): String {
        val name = context.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
        }
        return name ?: uri.lastPathSegment ?: "附件"
    }

    fun read(context: Context, uri: Uri): Result {
      return try {
        val name = displayName(context, uri)
        val ext = name.substringAfterLast('.', "").lowercase()
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: return Result(false, error = "无法打开文件")
        if (bytes.size > 8 * 1024 * 1024) {
            return Result(false, error = "文件超过 8MB，请先精简后重试")
        }
        val text = when {
            ext == "docx" -> readDocx(bytes)
            ext in TEXT_EXT || isProbablyText(bytes) -> String(bytes, Charsets.UTF_8)
            else -> return Result(false, error = "暂不支持 .$ext 的文字提取，请另存为 txt 或 docx")
        }
        if (text.isBlank()) Result(false, error = "未读取到文字内容")
        else Result(true, text = text.take(MAX_CHARS))
      } catch (e: Exception) {
        Result(false, error = "读取失败：${e.message ?: "未知错误"}")
      }
    }

    /** 粗略判断是否为文本：出现 NUL 字节则视为二进制 */
    private fun isProbablyText(bytes: ByteArray): Boolean {
        val sample = bytes.take(minOf(bytes.size, 4096))
        return sample.none { it == 0.toByte() }
    }

    /** 解包 docx，按段落提取 w:t 文本 */
    private fun readDocx(bytes: ByteArray): String {
        var documentXml: ByteArray? = null
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var e = zis.nextEntry
            while (e != null) {
                if (e.name == "word/document.xml") {
                    documentXml = zis.readBytes()
                    break
                }
                e = zis.nextEntry
            }
        }
        val xml = documentXml ?: throw IllegalStateException("不是有效的 docx（缺少正文）")
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = false }
        val dom = factory.newDocumentBuilder().parse(ByteArrayInputStream(xml))
        val out = StringBuilder()
        // 逐段落收集 w:t，保留段落换行；跳过 w:delText（修订删除内容）
        val paragraphs = dom.getElementsByTagName("w:p")
        for (i in 0 until paragraphs.length) {
            val p = paragraphs.item(i)
            val texts = (p as org.w3c.dom.Element).getElementsByTagName("w:t")
            val sb = StringBuilder()
            for (j in 0 until texts.length) {
                sb.append(texts.item(j).textContent ?: "")
            }
            if (sb.isNotBlank()) out.append(sb).append('\n')
        }
        return out.toString()
    }
}
