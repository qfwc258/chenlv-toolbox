package com.wb.mdgw

import android.content.Context
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Git 备份配置（SharedPreferences）。
 *
 * 安全说明：token 仅保存在应用私有目录，不写入任何日志、不写进 git 仓库、
 * 不随 zip 备份导出（BackupManager 只收集 filesDir 根 .json 与共享配置目录下的 .xml，
 * 这里刻意把 token 放在独立 prefs 文件并在备份时排除）。
 */
object GitBackupConfigStore {

    private const val PREFS = "git_backup_config"
    private const val KEY_REPO = "repo_url"
    private const val KEY_USER = "username"
    private const val KEY_TOKEN = "token"
    private const val KEY_BRANCH = "branch"
    private const val KEY_AUTHOR = "author_name"
    private const val KEY_EMAIL = "author_email"
    private const val KEY_EXTRA_DIRS = "extra_dirs"

    private val json = Json { ignoreUnknownKeys = true }

    data class Config(
        val repoUrl: String = "",
        val username: String = "",
        val token: String = "",
        val branch: String = "main",
        val authorName: String = "陈律工具箱",
        val authorEmail: String = "backup@chenlv.local",
        /** 通过系统文件选择器添加、已获持久授权的附加备份目录 */
        val extraDirs: List<GitBackupCore.ExtraDir> = emptyList()
    ) {
        val ready: Boolean get() = GitBackupCore.isValidRepoUrl(repoUrl) && token.isNotBlank()
    }

    private fun sp(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun decodeExtraDirs(raw: String?): List<GitBackupCore.ExtraDir> =
        if (raw.isNullOrBlank()) emptyList()
        else runCatching { json.decodeFromString<List<GitBackupCore.ExtraDir>>(raw) }.getOrDefault(emptyList())

    fun load(context: Context): Config = sp(context).run {
        Config(
            repoUrl = getString(KEY_REPO, "").orEmpty(),
            username = getString(KEY_USER, "").orEmpty(),
            token = getString(KEY_TOKEN, "").orEmpty(),
            branch = getString(KEY_BRANCH, "main").orEmpty().ifBlank { "main" },
            authorName = getString(KEY_AUTHOR, "陈律工具箱").orEmpty().ifBlank { "陈律工具箱" },
            authorEmail = getString(KEY_EMAIL, "backup@chenlv.local").orEmpty().ifBlank { "backup@chenlv.local" },
            extraDirs = decodeExtraDirs(getString(KEY_EXTRA_DIRS, null))
        )
    }

    fun save(context: Context, config: Config) {
        sp(context).edit().apply {
            putString(KEY_REPO, config.repoUrl.trim())
            putString(KEY_USER, config.username.trim())
            putString(KEY_TOKEN, config.token.trim())
            putString(KEY_BRANCH, config.branch.trim().ifBlank { "main" })
            putString(KEY_AUTHOR, config.authorName.trim())
            putString(KEY_EMAIL, config.authorEmail.trim())
            putString(KEY_EXTRA_DIRS, json.encodeToString(config.extraDirs))
            apply()
        }
    }

    /** 清空凭据（仓库地址等保留，方便重新填 token） */
    fun clearToken(context: Context) {
        sp(context).edit().remove(KEY_TOKEN).apply()
    }
}
