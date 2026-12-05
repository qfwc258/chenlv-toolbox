package com.wb.mdgw

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BackupCoreTest {

    @Test
    fun `打包解包往返一致`() {
        val entries = listOf(
            BackupCore.Entry(BackupCore.MANIFEST, """{"version":1}""".toByteArray()),
            BackupCore.Entry("data/sticky_notes.json", "笔记数据".toByteArray(Charsets.UTF_8)),
            BackupCore.Entry("prefs/gov_doc_settings.xml", "<map/>".toByteArray())
        )
        val out = BackupCore.unpack(BackupCore.pack(entries))
        assertEquals(3, out.size)
        assertEquals("笔记数据", String(out[1].bytes, Charsets.UTF_8))
        assertEquals("<map/>", String(out[2].bytes, Charsets.UTF_8))
    }

    @Test
    fun `路径白名单校验`() {
        assertTrue(BackupCore.isAllowed("manifest.json"))
        assertTrue(BackupCore.isAllowed("data/a.json"))
        assertTrue(BackupCore.isAllowed("prefs/b.xml"))
        assertFalse(BackupCore.isAllowed("../evil.json"))
        assertFalse(BackupCore.isAllowed("data/../../evil.json"))
        assertFalse(BackupCore.isAllowed("/data/a.json"))
        assertFalse(BackupCore.isAllowed("C:\\evil.xml"))
        assertFalse(BackupCore.isAllowed("data/a.txt"))
        assertFalse(BackupCore.isAllowed("cache/x.json"))
    }

    @Test
    fun `令牌配置不进备份也不被恢复`() {
        assertFalse(BackupCore.isExportablePref(BackupCore.EXCLUDED_PREF))
        assertTrue(BackupCore.isExportablePref("gov_doc_settings.xml"))
        assertFalse(BackupCore.isAllowed("prefs/${BackupCore.EXCLUDED_PREF}"))

        val entries = listOf(
            BackupCore.Entry(BackupCore.MANIFEST, """{"version":1}""".toByteArray()),
            BackupCore.Entry("prefs/settings.xml", "<map/>".toByteArray()),
            BackupCore.Entry("prefs/${BackupCore.EXCLUDED_PREF}", "token".toByteArray())
        )
        val out = BackupCore.unpack(BackupCore.pack(entries))
        assertEquals(2, out.size)
        assertTrue(out.any { it.path == "prefs/settings.xml" })
        assertFalse(out.any { it.path.contains("git_backup") })
    }

    @Test
    fun `解包丢弃越界路径`() {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zos ->
            listOf("manifest.json", "data/ok.json", "../evil.json", "/abs.json", "prefs/x.xml").forEach { p ->
                zos.putNextEntry(ZipEntry(p))
                zos.write(p.toByteArray())
                zos.closeEntry()
            }
        }
        val out = BackupCore.unpack(bos.toByteArray())
        assertEquals(3, out.size)
        assertTrue(out.any { it.path == "data/ok.json" })
        assertFalse(out.any { it.path.contains("evil") || it.path.contains("abs") })
    }
}
