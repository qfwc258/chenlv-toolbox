package com.wb.mdgw

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File

/**
 * 手写签名库：保存在 App 私有目录 filesDir/signatures，不进 zip / Git 备份。
 *
 * 新版签名：每个签名一个目录 sig_<ts>_<name>/ 内 sig.png（兜底预览）+ vec.txt（矢量）。
 * 旧版签名：单个文件 sig_<ts>_<name>.png，继续可用，但没有矢量级粗细倍率。
 */
object SignatureStore {

    data class Info(
        val path: String,          // PNG 兜底预览路径（新旧都有）
        val vectorPath: String?,   // 矢量数据路径，旧签名为 null
        val name: String,
        val createdAt: Long,
        val width: Int,
        val height: Int
    ) {
        val isVector: Boolean get() = vectorPath != null
    }

    private fun dir(context: Context): File =
        File(context.filesDir, "signatures").apply { if (!exists()) mkdirs() }

    private fun safeName(raw: String): String =
        raw.trim().ifBlank { "我的签名" }
            .replace(Regex("[\\/:*?\"<>|\\r\\n\\t]"), "_")
            .take(24)

    /** 保存矢量签名（新签名走这里）：目录内 PNG + 矢量文本 */
    fun save(
        context: Context,
        preview: Bitmap,
        vector: SignatureVector,
        rawName: String
    ): Info {
        val name = safeName(rawName)
        val ts = System.currentTimeMillis()
        val d = File(dir(context), "sig_${ts}_$name").apply { mkdirs() }
        val png = File(d, "sig.png")
        png.outputStream().use { preview.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val vec = File(d, "vec.txt")
        vec.writeText(SignatureVector.serialize(vector))
        return Info(png.absolutePath, vec.absolutePath, name, ts, preview.width, preview.height)
    }

    /** 兼容旧接口：仅存 PNG（已无调用，保留给外部/历史用途） */
    fun save(context: Context, bitmap: Bitmap, rawName: String): Info {
        val name = safeName(rawName)
        val ts = System.currentTimeMillis()
        val file = File(dir(context), "sig_${ts}_$name.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return Info(file.absolutePath, null, name, ts, bitmap.width, bitmap.height)
    }

    fun list(context: Context): List<Info> {
        val out = mutableListOf<Info>()
        dir(context).listFiles().orEmpty().forEach { f ->
            when {
                f.isDirectory && f.name.startsWith("sig_") -> {
                    val png = File(f, "sig.png")
                    val vec = File(f, "vec.txt")
                    if (png.exists()) infoFromDir(png, vec)?.let(out::add)
                }
                f.isFile && f.name.startsWith("sig_") && f.name.endsWith(".png") -> {
                    infoOfLegacy(f)?.let(out::add)
                }
            }
        }
        return out.sortedByDescending { it.createdAt }
    }

    fun load(path: String): Bitmap? = runCatching { BitmapFactory.decodeFile(path) }.getOrNull()

    /** 读取矢量数据；旧签名返回 null */
    fun loadVector(info: Info): SignatureVector? {
        val p = info.vectorPath ?: return null
        return runCatching { SignatureVector.deserialize(File(p).readText()) }.getOrNull()
    }

    fun delete(info: Info): Boolean {
        // 新签名是目录，删整个目录；旧签名是单文件
        val target = info.vectorPath?.let { File(it).parentFile } ?: File(info.path)
        return if (target.isDirectory) target.deleteRecursively() else target.delete()
    }

    private fun infoFromDir(png: File, vec: File): Info? {
        val stem = png.parentFile?.name?.removePrefix("sig_") ?: return null
        val split = stem.indexOf('_')
        if (split <= 0) return null
        val ts = stem.substring(0, split).toLongOrNull() ?: return null
        val name = stem.substring(split + 1)
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { BitmapFactory.decodeFile(png.absolutePath, opts) }
        return Info(
            png.absolutePath,
            vec.takeIf { it.exists() }?.absolutePath,
            name, ts, opts.outWidth, opts.outHeight
        )
    }

    private fun infoOfLegacy(file: File): Info? {
        val stem = file.name.removePrefix("sig_").removeSuffix(".png")
        val split = stem.indexOf('_')
        if (split <= 0) return null
        val ts = stem.substring(0, split).toLongOrNull() ?: return null
        val name = stem.substring(split + 1)
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { BitmapFactory.decodeFile(file.absolutePath, opts) }
        return Info(file.absolutePath, null, name, ts, opts.outWidth, opts.outHeight)
    }
}
