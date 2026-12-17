package com.wb.mdgw

import kotlinx.serialization.Serializable
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Git 备份的纯逻辑层（无 Android / JGit 依赖，可单测）。
 *
 * 职责：仓库地址校验、token 脱敏、错误脱敏、提交说明生成、快照路径白名单。
 * 真正的 git 操作在 [GitBackupManager]，本对象只处理「不碰文件系统和网络」的规则。
 */
object GitBackupCore {

    const val DATA_DIR = "data"
    const val PREFS_DIR = "prefs"
    /** 附加目录在仓库中的存放根目录 */
    const val EXTRA_DIR = "extra"
    /**
     * 文书模板目录（/sdcard/pylaw/mb，可在 App 内改路径）在仓库中的固定槽位。
     * 该目录 App 已有全文件权限，直接用 File 遍历，无需用户走 SAF 手动授权；
     * 固定名 template 便于用户一眼认出，同时不泄露本机绝对路径。
     */
    const val TEMPLATE_SLOT = "template"

    /**
     * 单个附加文件上限。法律库 / 媒体目录里的单文件常超 10MB（旧值会把它们全部静默跳过，
     * 导致远程仓库只留下一个空目录名）。提到 100MB 覆盖绝大多数合理场景；
     * 超限的个别文件仍会被跳过并在备份结果里明确提示，避免误选超大目录把仓库撑爆。
     */
    const val MAX_EXTRA_FILE_BYTES = 100L * 1024 * 1024

    /** 附加目录在仓库中只用 8 位十六进制 id 作路径，不泄露原始 URI / 路径 */
    private val EXTRA_ID_REGEX = Regex("[0-9a-f]{8}")

    /** 用户通过系统文件选择器添加的附加备份目录（URI 持久化授权） */
    @Serializable
    data class ExtraDir(
        val id: String,
        val uri: String,
        val name: String
    )

    /** 仓库快照路径：data 目录下的 .json 与 prefs 目录下的 .xml */
    data class SnapshotEntry(val path: String, val bytes: ByteArray)

    /**
     * 由 SAF tree URI 生成稳定目录 id：同一目录每次得到相同 id，
     * 且不含原始路径信息，避免把用户目录结构写进 git 仓库。
     */
    fun extraDirId(uri: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(uri.toByteArray(Charsets.UTF_8))
        return digest.take(4).joinToString("") { "%02x".format(it) }
    }

    /** 允许的快照路径，防止把无关文件写进仓库 */
    fun isAllowedPath(path: String): Boolean {
        val p = path.replace('\\', '/')
        if (p.startsWith("/") || p.contains("..") || p.contains(":")) return false
        val parts = p.split('/')
        return when {
            parts.size == 2 && parts[0] == DATA_DIR ->
                parts[1].endsWith(".json") && parts[1].length > 5
            parts.size == 2 && parts[0] == PREFS_DIR ->
                parts[1].endsWith(".xml") && parts[1].length > 4
            // extra/<8位id>/<相对路径...>：层级不限，文件名不得为空
            parts.size >= 3 && parts[0] == EXTRA_DIR && parts[1].matches(EXTRA_ID_REGEX) ->
                parts.drop(2).all { it.isNotBlank() && it != "." }
            // extra/template/<相对路径...>：内置文书模板目录固定槽位，同样防越界
            parts.size >= 3 && parts[0] == EXTRA_DIR && parts[1] == TEMPLATE_SLOT ->
                parts.drop(2).all { it.isNotBlank() && it != "." }
            else -> false
        }
    }

    /** 从仓库路径中取出 extra/<id>/ 之后的相对路径；非附加路径返回 null */
    fun extraRelativePath(path: String): String? {
        val p = path.replace('\\', '/')
        val prefix = "$EXTRA_DIR/"
        if (!p.startsWith(prefix)) return null
        val rest = p.removePrefix(prefix)
        val id = rest.substringBefore("/")
        if (!id.matches(EXTRA_ID_REGEX)) return null
        return rest.substringAfter("/", "").takeIf { it.isNotBlank() }
    }

    /**
     * 净化 SAF 返回的相对路径：拒绝空段、点目录、反斜杠与冒号，
     * 避免恶意文件名借助 .. 或绝对路径写出仓库目录。
     */
    fun sanitizeRelative(rel: String): String? {
        // SAF 文件名中的反斜杠是合法字符，不能当路径分隔符，否则写回时会错位
        if (rel.contains('\\')) return null
        val parts = rel.split('/')
        if (parts.any { it.isBlank() || it == "." || it == ".." || it.contains(':') }) return null
        return parts.joinToString("/")
    }

    /** 仓库地址必须是 http(s)，且含域名与路径 */
    fun isValidRepoUrl(url: String): Boolean {
        val u = url.trim()
        if (!(u.startsWith("https://") || u.startsWith("http://"))) return false
        val rest = u.substringAfter("://")
        if (rest.contains("@") || rest.contains(" ")) return false
        val host = rest.substringBefore("/")
        val path = rest.substringAfter("/", "")
        return host.contains(".") && path.isNotBlank()
    }

    /** token 只显示首尾各 3 位，其余打码 */
    fun maskToken(token: String): String = when {
        token.length <= 8 -> "•".repeat(token.length.coerceAtLeast(1))
        else -> token.take(3) + "••••" + token.takeLast(3)
    }

    /**
     * 错误文本脱敏：删掉 token 与 URL 里的 userinfo。
     * JGit 抛出的异常可能带完整仓库地址，绝不能让它出现在日志或界面上。
     */
    fun redact(text: String, token: String): String {
        var r = text
        if (token.isNotBlank()) r = r.replace(token, "***")
        r = Regex("(https?://)[^/@\\s]+@").replace(r, "$1***@")
        return r.take(400)
    }

    private val stampFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)

    fun stampOf(timeMillis: Long): String = stampFormat.format(Date(timeMillis))

    /** 提交说明：只含时间与数量，不含任何用户隐私或凭据 */
    fun commitMessage(stamp: String, total: Int, added: Int, changed: Int, removed: Int): String {
        val changes = buildString {
            if (added > 0) append(" +$added")
            if (changed > 0) append(" ~$changed")
            if (removed > 0) append(" -$removed")
        }.ifBlank { " · 无变更" }
        return "备份 $stamp · ${total} 个文件$changes"
    }
}
