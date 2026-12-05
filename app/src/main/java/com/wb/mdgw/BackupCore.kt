package com.wb.mdgw

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 备份压缩核心（纯 JVM，可单测）。
 *
 * 包内只允许三类路径，防止 zip slip：
 * - manifest.json（元信息）
 * - data 目录下扩展名为 .json 的文件（filesDir 根下的数据文件）
 * - prefs 目录下扩展名为 .xml 的文件（shared_prefs 配置文件）
 */
object BackupCore {

    const val MANIFEST = "manifest.json"

    /** Git 备份的访问令牌配置：绝不能进 zip，恢复时也必须丢弃 */
    const val EXCLUDED_PREF = "git_backup_config.xml"

    /** 是否允许作为设置项导出/恢复（排除含令牌的配置） */
    fun isExportablePref(name: String): Boolean =
        name.endsWith(".xml") && name.length > 4 && name != EXCLUDED_PREF

    data class Entry(val path: String, val bytes: ByteArray)

    fun isAllowed(path: String): Boolean {
        val p = path.replace('\\', '/')
        if (p.isEmpty() || p.startsWith("/") || p.contains("..") || p.contains(":") || p.contains("//")) return false
        if (p == MANIFEST) return true
        val parts = p.split('/')
        return when {
            parts.size == 2 && parts[0] == "data" -> parts[1].endsWith(".json") && parts[1].length > 5
            parts.size == 2 && parts[0] == "prefs" -> isExportablePref(parts[1])
            else -> false
        }
    }

    fun pack(entries: List<Entry>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zos ->
            entries.filter { isAllowed(it.path) }.forEach { e ->
                zos.putNextEntry(ZipEntry(e.path))
                zos.write(e.bytes)
                zos.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    /** 解包并过滤非法路径；目录项与越界路径直接丢弃 */
    fun unpack(bytes: ByteArray): List<Entry> {
        val out = ArrayList<Entry>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (!entry.isDirectory && isAllowed(entry.name)) {
                    out += Entry(entry.name, zis.readBytes())
                }
                zis.closeEntry()
            }
        }
        return out
    }
}
