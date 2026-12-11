package com.wb.mdgw

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File

/**
 * 手写签名库：PNG 保存在 App 私有目录 filesDir/signatures，不进 zip 备份、不进 Git 备份。
 * 文件名带时间戳保证唯一；显示名来自用户输入，做路径安全过滤。
 */
object SignatureStore {

    data class Info(
        val path: String,
        val name: String,
        val createdAt: Long,
        val width: Int,
        val height: Int
    )

    private fun dir(context: Context): File =
        File(context.filesDir, "signatures").apply { if (!exists()) mkdirs() }

    private fun safeName(raw: String): String =
        raw.trim().ifBlank { "我的签名" }
            .replace(Regex("[\\/:*?\"<>|\\r\\n\\t]"), "_")
            .take(24)

    fun save(context: Context, bitmap: Bitmap, rawName: String): Info {
        val name = safeName(rawName)
        val ts = System.currentTimeMillis()
        val file = File(dir(context), "sig_${ts}_$name.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return Info(file.absolutePath, name, ts, bitmap.width, bitmap.height)
    }

    fun list(context: Context): List<Info> =
        dir(context).listFiles().orEmpty()
            .filter { it.isFile && it.name.startsWith("sig_") && it.name.endsWith(".png") }
            .mapNotNull { f -> infoOf(f) }
            .sortedByDescending { it.createdAt }

    fun load(path: String): Bitmap? = runCatching { BitmapFactory.decodeFile(path) }.getOrNull()

    fun delete(path: String): Boolean = runCatching { File(path).delete() }.getOrDefault(false)

    private fun infoOf(file: File): Info? {
        val stem = file.name.removePrefix("sig_").removeSuffix(".png")
        val split = stem.indexOf('_')
        if (split <= 0) return null
        val ts = stem.substring(0, split).toLongOrNull() ?: return null
        val name = stem.substring(split + 1)
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { BitmapFactory.decodeFile(file.absolutePath, opts) }
        return Info(file.absolutePath, name, ts, opts.outWidth, opts.outHeight)
    }
}
