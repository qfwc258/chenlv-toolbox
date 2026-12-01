package com.wb.mdgw.notes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File

/** 便签富文本工具：图片压缩转 base64、HTML 清洗、纯文本摘要。 */
object NoteHtml {

    /** 从 Uri 读取图片，等比压缩到最大边 1280px、JPEG 质量 80，转 base64 data URI */
    fun imageToDataUri(context: Context, uri: Uri, maxEdge: Int = 1280, quality: Int = 80): String? =
        runCatching {
            val input = context.contentResolver.openInputStream(uri) ?: return null
            val original = BitmapFactory.decodeStream(input) ?: return null
            input.close()

            val w = original.width
            val h = original.height
            val scale = if (maxOf(w, h) <= maxEdge) 1f else maxEdge.toFloat() / maxOf(w, h)
            val bitmap = if (scale == 1f) original else
                Bitmap.createScaledBitmap(original, (w * scale).toInt(), (h * scale).toInt(), true)

            val baos = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, baos)
            val b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
            "data:image/jpeg;base64,$b64"
        }.getOrNull()

    /** 从 HTML 提取纯文本摘要（列表卡片用），去掉标签与 data URI */
    fun plainText(html: String, maxLen: Int = 160): String {
        var s = html
        // 去图片标签
        s = Regex("<img[^>]*>", RegexOption.IGNORE_CASE).replace(s, "")
        // 块级标签换行
        s = Regex("<(br|/p|/div|/li|/h[1-6])[^>]*>", RegexOption.IGNORE_CASE).replace(s, "\n")
        // 去其余标签
        s = Regex("<[^>]+>").replace(s, "")
        // 反转义常见实体
        s = s.replace("&nbsp;", " ").replace("&amp;", "&")
            .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
        s = Regex("\\n{3,}").replace(s, "\n\n").trim()
        return if (s.length > maxLen) s.take(maxLen) + "…" else s
    }

    /** 是否含图片 */
    fun hasImage(html: String): Boolean = Regex("<img[^>]*src=[\"']data:image", RegexOption.IGNORE_CASE).containsMatchIn(html)

    /** 提取 HTML 里全部 base64 图片 data URI（按出现顺序） */
    fun extractImages(html: String): List<String> =
        Regex("<img[^>]*src=[\"'](data:image/[^\"']+)[\"']", RegexOption.IGNORE_CASE)
            .findAll(html).map { it.groupValues[1] }.toList()

    /**
     * 把 base64 data URI 解码写到 cacheDir/shared/（FileProvider 已覆盖该目录），
     * 返回文件；失败返回 null。文件名带时间戳 + 序号，避免多图冲突。
     */
    fun base64ToCacheFile(context: Context, dataUri: String, index: Int = 0): File? = runCatching {
        val comma = dataUri.indexOf(',')
        if (!dataUri.startsWith("data:image/") || comma < 0) return null
        val bytes = Base64.decode(dataUri.substring(comma + 1), Base64.DEFAULT)
        val ext = when {
            dataUri.contains("image/png", ignoreCase = true) -> "png"
            dataUri.contains("image/webp", ignoreCase = true) -> "webp"
            else -> "jpg"
        }
        val dir = File(context.cacheDir, "shared").apply { mkdirs() }
        val file = File(dir, "note_image_${System.currentTimeMillis()}_$index.$ext")
        file.writeBytes(bytes)
        file
    }.getOrNull()

    /** 把 base64 图片解码为缩略图 Bitmap（降采样，避免大图占内存）；失败返回 null */
    fun decodeThumbnail(dataUri: String, sampleSize: Int = 4): Bitmap? = runCatching {
        val comma = dataUri.indexOf(',')
        if (!dataUri.startsWith("data:image/") || comma < 0) return null
        val bytes = Base64.decode(dataUri.substring(comma + 1), Base64.DEFAULT)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sampleSize })
    }.getOrNull()

    fun wrapForEdit(html: String): String = if (html.isBlank()) "<p><br></p>" else html
}
