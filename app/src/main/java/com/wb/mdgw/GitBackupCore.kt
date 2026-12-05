package com.wb.mdgw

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

    /** 仓库快照路径：data 目录下的 .json 与 prefs 目录下的 .xml */
    data class SnapshotEntry(val path: String, val bytes: ByteArray)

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
            else -> false
        }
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
