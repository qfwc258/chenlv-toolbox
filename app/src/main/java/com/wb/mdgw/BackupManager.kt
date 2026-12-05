package com.wb.mdgw

import android.content.Context
import android.net.Uri
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 应用数据备份与恢复。
 *
 * 备份范围：应用私有目录下全部数据 JSON + SharedPreferences XML，
 * 涵盖便签、日程、案件档案、草稿、设置、AI 配置、自建法规等。
 * 内置法规语料来自 assets，无需备份。
 */
object BackupManager {

    /** 导出备份，返回已保存的主副本（可直接打开/分享）与保存位置说明 */
    fun export(context: Context): FileUtils.SavedFile? {
        val entries = ArrayList<BackupCore.Entry>()
        context.filesDir.listFiles()?.forEach { f ->
            if (f.isFile && f.name.endsWith(".json")) {
                runCatching { entries += BackupCore.Entry("data/${f.name}", f.readBytes()) }
            }
        }
        // 标准 SharedPreferences 位于 filesDir 的上一级，不是 filesDir/shared_prefs
        val prefsDir = File(context.filesDir.parentFile, "shared_prefs")
        prefsDir.listFiles()?.forEach { f ->
            if (f.isFile && BackupCore.isExportablePref(f.name)) {
                runCatching { entries += BackupCore.Entry("prefs/${f.name}", f.readBytes()) }
            }
        }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.CHINA).format(Date())
        val manifest = """{"version":1,"exportedAt":"$stamp","fileCount":${entries.size}}"""
        val ordered = listOf(BackupCore.Entry(BackupCore.MANIFEST, manifest.toByteArray(Charsets.UTF_8))) + entries
        val bytes = BackupCore.pack(ordered)
        return runCatching {
            FileUtils.saveToDownloads(context, "陈律工具箱备份_$stamp.zip", bytes, "application/zip")
        }.getOrNull()
    }

    /**
     * 从 zip 恢复。返回恢复的文件数；失败抛出异常由 UI 提示。
     * 导入后各 Store 的内存缓存需重启才会刷新，UI 必须提示用户重启。
     */
    fun restore(context: Context, uri: Uri): Int {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException("无法读取备份文件")
        val entries = BackupCore.unpack(bytes)
        if (entries.none { it.path == BackupCore.MANIFEST }) {
            throw IllegalStateException("不是有效的备份文件（缺少清单）")
        }
        var count = 0
        entries.forEach { e ->
            runCatching {
                when {
                    e.path.startsWith("data/") -> {
                        File(context.filesDir, e.path.removePrefix("data/")).writeBytes(e.bytes)
                        count++
                    }
                    e.path.startsWith("prefs/") -> {
                        val dir = File(context.filesDir.parentFile, "shared_prefs")
                        if (!dir.exists()) dir.mkdirs()
                        File(dir, e.path.removePrefix("prefs/")).writeBytes(e.bytes)
                        count++
                    }
                    else -> Unit
                }
            }
        }
        return count
    }
}
