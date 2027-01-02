package com.wb.mdgw

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import java.io.File

object FileUtils {

    /** 读取 uri 指向的文本，自动识别 UTF-8 BOM / GBK */
    fun readText(context: Context, uri: Uri): String {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException("无法读取所选文件")
        return decodeText(bytes)
    }

    fun decodeText(bytes: ByteArray): String {
        // UTF-8 BOM
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()
        ) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        // UTF-16 BOM
        if (bytes.size >= 2) {
            if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte())
                return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
            if (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte())
                return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }
        val utf8 = String(bytes, Charsets.UTF_8)
        // 出现替换字符说明不是合法 UTF-8，回退 GBK
        return if (utf8.contains('\uFFFD')) {
            try {
                String(bytes, charset("GBK"))
            } catch (e: Exception) {
                utf8
            }
        } else utf8
    }

    /** 读取 uri 指向的二进制文件原始字节（PDF 等不需要文本解码的场景） */
    fun readBytes(context: Context, uri: Uri): ByteArray {
        return context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException("无法读取所选文件")
    }

    /** 获取显示文件名 */
    fun displayName(context: Context, uri: Uri): String {
        var name: String? = null
        runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) name = c.getString(idx)
            }
        }
        if (name.isNullOrBlank()) name = uri.lastPathSegment?.substringAfterLast('/')
        return name ?: "未命名.md"
    }

    fun baseName(fileName: String): String {
        val n = fileName.substringAfterLast('/')
        val dot = n.lastIndexOf('.')
        return if (dot > 0) n.substring(0, dot) else n
    }

    /**
     * 申请 SAF uri 的长期读权限，使进程重启后仍可通过该 uri 打开文件（「最近打开」依赖它）。
     * 个别来源（如部分第三方分享）的 uri 不支持持久化，静默失败即可，不影响本次打开。
     */
    fun persistRead(context: Context, uri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
    }

    /**
     * 是否为旧版二进制 Word（Word 97-2003 的 .doc，OLE2 复合文档，魔数 D0CF11E0）。
     * 本应用只解析 .docx（zip/OOXML），旧版 .doc 需引导用户用 WPS/Word 另存为 .docx。
     */
    fun isLegacyDoc(bytes: ByteArray): Boolean {
        if (bytes.size < 8) return false
        return bytes[0] == 0xD0.toByte() && bytes[1] == 0xCF.toByte() &&
            bytes[2] == 0x11.toByte() && bytes[3] == 0xE0.toByte() &&
            bytes[4] == 0xA1.toByte() && bytes[5] == 0xB1.toByte() &&
            bytes[6] == 0x1A.toByte() && bytes[7] == 0xE1.toByte()
    }

    /** 用系统应用（WPS / Word 等）打开 uri，用于引导用户把旧版 .doc 另存为 .docx */
    fun openExternally(context: Context, uri: Uri, name: String) {
        val mime = when {
            name.lowercase().endsWith(".doc") -> "application/msword"
            name.lowercase().endsWith(".docx") -> DOCX_MIME
            else -> "*/*"
        }
        runCatching { context.startActivity(openIntent(uri, mime)) }
    }

    const val DOCX_MIME =
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    const val PDF_MIME = "application/pdf"

    /**
     * 保存结果的可访问文件。
     * @param uri         可直接用于「打开 / 分享」的 Uri（MediaStore 内容 Uri 或 FileProvider Uri）
     * @param displayPath 展示给用户看的保存位置
     */
    data class SavedFile(val uri: Uri, val displayPath: String)

    /**
     * 保存结果文件，采用「双保险」：
     * 1) **主副本**写入应用缓存目录（FileProvider 可访问）——「打开 / 分享」按钮 100% 使用它，
     *    不依赖 MediaStore，任何机型都能稳定打开；
     * 2) **公共副本**（best-effort）写入系统「下载」目录，方便用户在文件管理器里找到。
     *    即使公共写入失败，主副本仍可正常打开 / 分享，文件绝不会"凭空消失"。
     *
     * @return uri 指向可稳定打开 / 分享的主副本；displayPath 为对用户有意义的保存位置说明
     */
    fun saveToDownloads(context: Context, fileName: String, data: ByteArray, mimeType: String = DOCX_MIME): SavedFile {
        val safeName = sanitize(fileName)
        // 主副本：缓存目录，最可靠
        val cacheUri = writeCache(context, safeName, data)
        // 公共副本：自定义输出目录或下载目录，best-effort
        val publicPath = tryWritePublicAuto(context, safeName, data, mimeType, "")
        val display = publicPath ?: "已生成（应用缓存），点击下方按钮可直接打开 / 分享"
        return SavedFile(cacheUri, display)
    }

    /**
     * 大文件版保存（流式）：直接以磁盘文件为输入，避免把整个产物读成 ByteArray
     * （PDF 盖章等场景产物可达数十 MB，readBytes() 会额外推高一份峰值内存）。
     */
    fun saveToDownloads(context: Context, fileName: String, source: File, mimeType: String = DOCX_MIME): SavedFile {
        val safeName = sanitize(fileName)
        val cacheUri = writeCacheFromFile(context, safeName, source)
        val publicPath = tryWritePublicAutoFromFile(context, safeName, source, mimeType, "")
        val display = publicPath ?: "已生成（应用缓存），点击下方按钮可直接打开 / 分享"
        return SavedFile(cacheUri, display)
    }

    /** 未设置自定义目录时，生成文件统一存放的目录名（位于系统「下载」下） */
    const val OUTPUT_DIR = "陈律文档"

    /**
     * 校验并规范化自定义输出目录：只接受外部存储下的绝对路径。
     * 空字符串表示恢复默认「下载 / 陈律文档」；非法路径返回 null。
     * 纯字符串逻辑，不依赖 Android API，便于单元测试。
     */
    fun normalizeOutputDir(raw: String): String? {
        val p = raw.trim().trimEnd('/')
        if (p.isEmpty()) return ""
        if (!p.startsWith("/")) return null
        val norm = File(p).normalize().path
        val allowedRoots = listOf("/sdcard", "/storage/emulated/0", "/mnt/sdcard")
        // 外置 SD 卡卷标形如 /storage/1234-ABCD，按卷标格式放行，避免放宽到整个 /storage
        val externalVolume = Regex("^/storage/[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}(/|$)").containsMatchIn(norm)
        if (allowedRoots.none { norm == it || norm.startsWith(it + "/") } && !externalVolume) return null
        if (norm.contains('\u0000') || norm.contains(Regex("[\\\\:*?\"<>|]"))) return null
        return norm
    }

    /** 当前生效的自定义输出目录；未设置、路径非法或无存储权限时返回 null（自动回退默认目录）。 */
    fun customOutputDir(context: Context): String? {
        val raw = SettingsStore.outputDir(context)
        if (raw.isEmpty()) return null
        if (!com.wb.mdgw.docgen.DocTemplateDir.hasAccess(context)) return null
        val dir = File(raw)
        if (!(dir.exists() || dir.mkdirs()) || !dir.isDirectory) return null
        return runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
    }

    /** 自定义输出目录下的不覆盖目标文件；未设置自定义目录或无权限时返回 null。 */
    fun uniqueOutputFile(context: Context, fileName: String, subDir: String = ""): File? {
        val root = customOutputDir(context) ?: return null
        val dir = if (subDir.isEmpty()) File(root) else File(root, sanitize(subDir).trim('/'))
        if (!(dir.exists() || dir.mkdirs()) || !dir.isDirectory) return null
        return uniqueTargetFile(dir, sanitize(fileName))
    }

    /** 面向用户展示的当前输出位置（含案件子目录）。 */
    fun outputLocationText(context: Context, subDir: String = ""): String {
        val custom = customOutputDir(context)?.replaceFirst("/storage/emulated/0", "/sdcard")
        val base = custom ?: "下载/$OUTPUT_DIR"
        val safeSub = subDir.trim().trim('/')
        return if (safeSub.isEmpty()) base else "$base/$safeSub"
    }

    /** 同目录同名文件不覆盖，自动追加「 (1)」「 (2)」保证历史产物不丢。 */
    private fun uniqueTargetFile(dir: File, safeName: String): File {
        val first = File(dir, safeName)
        if (!first.exists()) return first
        val dot = safeName.lastIndexOf('.')
        val stem = if (dot > 0) safeName.substring(0, dot) else safeName
        val ext = if (dot > 0) safeName.substring(dot) else ""
        var n = 1
        while (true) {
            val cand = File(dir, "$stem ($n)$ext")
            if (!cand.exists()) return cand
            n++
        }
    }

    /** 流式拷贝：把 [src] 内容写入 [dst]，全程不把文件整体读进内存。 */
    private fun copyFile(src: File, dst: File) {
        src.inputStream().use { input -> dst.outputStream().use { output -> input.copyTo(output) } }
    }

    /** 写自定义目录（ByteArray 版），成功返回展示用绝对路径，失败返回 null。 */
    private fun tryWriteCustomDir(
        root: String, subDir: String, safeName: String, data: ByteArray
    ): String? = try {
        val dir = if (subDir.isEmpty()) File(root) else File(root, sanitize(subDir).trim('/'))
        if (!(dir.exists() || dir.mkdirs()) || !dir.isDirectory) null
        else {
            val f = uniqueTargetFile(dir, safeName)
            f.writeBytes(data)
            f.absolutePath.replaceFirst("/storage/emulated/0", "/sdcard")
        }
    } catch (_: Exception) {
        null
    }

    /** 写自定义目录（File 流式版），成功返回展示用绝对路径，失败返回 null。 */
    private fun tryWriteCustomDirFromFile(
        root: String, subDir: String, safeName: String, src: File
    ): String? = try {
        val dir = if (subDir.isEmpty()) File(root) else File(root, sanitize(subDir).trim('/'))
        if (!(dir.exists() || dir.mkdirs()) || !dir.isDirectory) null
        else {
            val f = uniqueTargetFile(dir, safeName)
            copyFile(src, f)
            f.absolutePath.replaceFirst("/storage/emulated/0", "/sdcard")
        }
    } catch (_: Exception) {
        null
    }

    /** 公共副本统一入口：优先自定义输出目录，失败或回退到系统「下载 / 陈律文档」。 */
    private fun tryWritePublicAuto(
        context: Context, safeName: String, data: ByteArray, mimeType: String, subDir: String
    ): String? {
        customOutputDir(context)?.let { root ->
            tryWriteCustomDir(root, subDir, safeName, data)?.let { return it }
        }
        val relSubDir = if (subDir.isEmpty()) OUTPUT_DIR else "$OUTPUT_DIR/$subDir"
        return tryWritePublic(context, safeName, data, mimeType, relSubDir)
    }

    private fun tryWritePublicAutoFromFile(
        context: Context, safeName: String, src: File, mimeType: String, subDir: String
    ): String? {
        customOutputDir(context)?.let { root ->
            tryWriteCustomDirFromFile(root, subDir, safeName, src)?.let { return it }
        }
        return tryWritePublicFromFile(context, safeName, src, mimeType)
    }

    private fun tryWritePublicFromFile(context: Context, safeName: String, src: File, mimeType: String): String? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + OUTPUT_DIR)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
                resolver.openOutputStream(uri)?.use { out -> src.inputStream().use { it.copyTo(out) } }
                    ?: return null
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                "$OUTPUT_DIR/$safeName"
            } else {
                val pub = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val dir = File(pub, OUTPUT_DIR)
                if (!(dir.exists() || dir.mkdirs())) return null
                val f = File(dir, safeName)
                copyFile(src, f)
                f.absolutePath
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun writeCacheFromFile(context: Context, fileName: String, src: File): Uri {
        val dir = File(context.cacheDir, "shared")
        if (!dir.exists()) dir.mkdirs()
        val f = File(dir, sanitize(fileName))
        copyFile(src, f)
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
    }

    /** 公共「下载 / 陈律文档」目录写入（best-effort）：成功返回展示路径，失败返回 null。
     *  [relSubDir] 为相对「下载」的子目录（如 "陈律文档/案件_1"），默认根输出目录。 */
    private fun tryWritePublic(
        context: Context,
        safeName: String,
        data: ByteArray,
        mimeType: String,
        relSubDir: String = OUTPUT_DIR
    ): String? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + relSubDir)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
                resolver.openOutputStream(uri)?.use { it.write(data) }
                    ?: return null
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                "$relSubDir/$safeName"
            } else {
                val pub = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val dir = File(pub, relSubDir)
                if (!(dir.exists() || dir.mkdirs())) return null
                val f = File(dir, safeName)
                f.writeBytes(data)
                f.absolutePath
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 保存到「下载 / 陈律文档 / [subDir] /」（如 案件_1），主副本仍写缓存保证可打开 / 分享。
     * 用于批量生成时按案件归档到独立子文件夹。
     */
    fun saveToDownloadsInDir(
        context: Context,
        subDir: String,
        fileName: String,
        data: ByteArray,
        mimeType: String = DOCX_MIME
    ): SavedFile {
        val safeName = sanitize(fileName)
        val safeSub = subDir.trim().trim('/').ifEmpty { "" }
        // 缓存主副本用子目录前缀，避免不同案件同名模板互相覆盖
        val cacheName = if (safeSub.isEmpty()) safeName else sanitize(safeSub.replace('/', '_')) + "_" + safeName
        val cacheUri = writeCache(context, cacheName, data)
        val publicPath = tryWritePublicAuto(context, safeName, data, mimeType, safeSub)
        val display = publicPath ?: "已生成（应用缓存），点击下方按钮可直接打开 / 分享"
        return SavedFile(cacheUri, display)
    }

    /** 写入应用缓存，用于分享 / 打开（mime 由后续的 open/share intent 决定） */
    fun writeCache(context: Context, fileName: String, data: ByteArray): Uri {
        val dir = File(context.cacheDir, "shared")
        if (!dir.exists()) dir.mkdirs()
        val f = File(dir, sanitize(fileName))
        f.writeBytes(data)
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
    }

    fun shareIntent(uri: Uri, fileName: String, mimeType: String = DOCX_MIME): Intent {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, fileName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, "分享 $fileName")
    }

    /** 一次分享多个文件（如批量拆分出的多份证据 PDF）。 */
    fun shareMultipleIntent(uris: List<Uri>, mimeType: String = PDF_MIME): Intent {
        val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = mimeType
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, "分享 ${uris.size} 个文件")
    }

    fun openIntent(uri: Uri, mimeType: String = DOCX_MIME): Intent {
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return Intent.createChooser(view, "选择应用打开")
    }

    private fun sanitize(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(120)

    /**
     * 把文本写回原文件 Uri（best-effort）。
     * 仅当该 Uri 拥有写权限（如通过 SAF 取得 persistable write 权限）时成功，
     * 否则返回 false，调用方应再保存一份副本。
     */
    fun writeTextToUri(context: Context, uri: Uri, text: String): Boolean {
        return try {
            context.contentResolver.openOutputStream(uri)?.use { os ->
                os.write(text.toByteArray(Charsets.UTF_8))
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    /** 把文本作为文件保存到「下载 / 陈律文档」，返回可直接打开/分享的 Uri。 */
    fun saveTextAsFile(context: Context, fileName: String, text: String): SavedFile {
        val data = text.toByteArray(Charsets.UTF_8)
        val mime = if (fileName.lowercase().endsWith(".md")) "text/markdown" else "text/plain"
        return saveToDownloads(context, fileName, data, mime)
    }
}
