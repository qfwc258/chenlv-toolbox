package com.wb.mdgw

import org.junit.Assert.*
import org.junit.Test

class GitBackupCoreTest {

    @Test
    fun `repo url must be http(s) with host and path`() {
        assertTrue(GitBackupCore.isValidRepoUrl("https://github.com/user/repo.git"))
        assertTrue(GitBackupCore.isValidRepoUrl("http://gitee.com/user/repo.git"))
        assertFalse(GitBackupCore.isValidRepoUrl("git@github.com:user/repo.git"))
        assertFalse(GitBackupCore.isValidRepoUrl("https://github.com"))
        assertFalse(GitBackupCore.isValidRepoUrl("https://user:token@github.com/a/b"))
        assertFalse(GitBackupCore.isValidRepoUrl(""))
    }

    @Test
    fun `mask token hides middle`() {
        assertEquals("abc••••xyz", GitBackupCore.maskToken("abcdefghxyz"))
        assertTrue(GitBackupCore.maskToken("1234").all { it == '•' })
    }

    @Test
    fun `redact removes token and url userinfo`() {
        val text = "failed: https://ghp_abc123@github.com/u/r.git with token ghp_abc123"
        val redacted = GitBackupCore.redact(text, "ghp_abc123")
        assertFalse(redacted.contains("ghp_abc123"))
        assertTrue(redacted.contains("***@github.com"))
        assertTrue(redacted.contains("token ***"))
    }

    @Test
    fun `snapshot path whitelist blocks traversal`() {
        assertTrue(GitBackupCore.isAllowedPath("data/prompts.json"))
        assertTrue(GitBackupCore.isAllowedPath("prefs/settings.xml"))
        assertFalse(GitBackupCore.isAllowedPath("data/../../x.json"))
        assertFalse(GitBackupCore.isAllowedPath("data/x.txt"))
        assertFalse(GitBackupCore.isAllowedPath("prefs/x.json"))
        assertFalse(GitBackupCore.isAllowedPath("/data/x.json"))
        assertFalse(GitBackupCore.isAllowedPath("data/nested/x.json"))
    }

    @Test
    fun `commit message contains counts but no secrets`() {
        val msg = GitBackupCore.commitMessage("2026-12-05 08:38", 12, 3, 2, 1)
        assertTrue(msg.contains("2026-12-05 08:38"))
        assertTrue(msg.contains("+3") && msg.contains("~2") && msg.contains("-1"))
        assertTrue(msg.contains("12"))
        assertTrue(GitBackupCore.commitMessage("t", 5, 0, 0, 0).contains("无变更"))
    }

    @Test
    fun `extra dir id is stable and reveals no path`() {
        val uri = "content://com.android.externalstorage.documents/tree/primary%3ADocuments"
        val id = GitBackupCore.extraDirId(uri)
        assertEquals(id, GitBackupCore.extraDirId(uri))
        assertEquals(8, id.length)
        assertTrue(id.matches(Regex("[0-9a-f]{8}")))
        assertFalse(id.contains("Documents"))
        assertNotEquals(id, GitBackupCore.extraDirId(uri + "x"))
    }

    @Test
    fun `extra path whitelist allows nested files but blocks traversal and bad ids`() {
        val id = GitBackupCore.extraDirId("content://x/tree/primary%3ADocs")
        assertTrue(GitBackupCore.isAllowedPath("extra/$id/a.txt"))
        assertTrue(GitBackupCore.isAllowedPath("extra/$id/子目录/文件.docx"))
        assertFalse(GitBackupCore.isAllowedPath("extra/$id/../../secret.txt"))
        assertFalse(GitBackupCore.isAllowedPath("extra/nothex/a.txt"))
        assertFalse(GitBackupCore.isAllowedPath("extra/$id/"))
        assertFalse(GitBackupCore.isAllowedPath("extra/a.txt"))
    }

    @Test
    fun `template slot whitelist allows nested files but blocks traversal`() {
        val slot = GitBackupCore.TEMPLATE_SLOT
        assertEquals("template", slot)
        assertTrue(GitBackupCore.isAllowedPath("extra/$slot/1.docx"))
        assertTrue(GitBackupCore.isAllowedPath("extra/$slot/子目录/2.pdf"))
        assertTrue(GitBackupCore.isAllowedPath("extra/$slot/a/b/c.txt"))
        // 防越界：点目录、空段、上一级都不允许
        assertFalse(GitBackupCore.isAllowedPath("extra/$slot/../secret.txt"))
        assertFalse(GitBackupCore.isAllowedPath("extra/$slot/a//b.txt"))
        assertFalse(GitBackupCore.isAllowedPath("extra/$slot/"))
        assertFalse(GitBackupCore.isAllowedPath("extra/templat/a.txt"))
    }

    @Test
    fun `extra relative path extraction`() {
        val id = GitBackupCore.extraDirId("content://x/tree/primary%3ADocs")
        assertEquals("a/b.txt", GitBackupCore.extraRelativePath("extra/$id/a/b.txt"))
        assertNull(GitBackupCore.extraRelativePath("data/x.json"))
        assertNull(GitBackupCore.extraRelativePath("extra/badid/a.txt"))
        assertNull(GitBackupCore.extraRelativePath("extra/$id/"))
    }

    @Test
    fun `sanitize relative path rejects traversal and empty segments`() {
        assertEquals("a/b/c.txt", GitBackupCore.sanitizeRelative("a/b/c.txt"))
        assertNull(GitBackupCore.sanitizeRelative("a/../b.txt"))
        assertNull(GitBackupCore.sanitizeRelative("/a/b.txt"))
        assertNull(GitBackupCore.sanitizeRelative("a//b.txt"))
        assertNull(GitBackupCore.sanitizeRelative("a\\b.txt"))
        assertNull(GitBackupCore.sanitizeRelative("C:secret.txt"))
    }

    @Test
    fun `extra dir name is kept in repo path and old layout stays compatible`() {
        val id = GitBackupCore.extraDirId("content://com.android.externalstorage.documents/tree/primary%3Apylaw")
        // 新布局：extra/<hash>/pylaw/... —— 目录名必须保留，否则远程认不出文件夹
        val name = GitBackupCore.sanitizeRelative("pylaw")!!
        assertEquals("pylaw", name)
        assertTrue(GitBackupCore.isAllowedPath("extra/$id/$name/mb/1.docx"))
        assertTrue(GitBackupCore.extraRelativePath("extra/$id/$name/mb/1.docx")!!.startsWith("pylaw/"))
        // 旧布局：extra/<hash>/... 仍合法，升级前推的数据可回退
        assertTrue(GitBackupCore.isAllowedPath("extra/$id/mb/1.docx"))
        // 恶意目录名不得拼进仓库路径
        assertNull(GitBackupCore.sanitizeRelative("../evil"))
        assertEquals("", GitBackupCore.sanitizeRelative("../evil") ?: "")
    }

    @Test
    fun `extra file limit is raised to cover legal database files`() {
        // 法律库 db / 媒体文件常超 10MB；旧上限会把它们全部静默跳过，远程只剩空目录名
        assertEquals(100L * 1024 * 1024, GitBackupCore.MAX_EXTRA_FILE_BYTES)
    }

    @Test
    fun `extra sync notice surfaces skipped files and stays silent when none`() {
        val clean = GitBackupManager.ExtraSyncResult(12, 0, 0, emptyList())
        assertEquals(0, clean.skipped)
        assertEquals("", clean.notice())

        val skipped = GitBackupManager.ExtraSyncResult(
            files = 8, oversized = 2, unreadable = 1,
            sample = listOf("pylaw/全国法规.db", "pylaw/照片/a.jpg")
        )
        assertEquals(3, skipped.skipped)
        val notice = skipped.notice()
        assertTrue(notice.contains("2 个超 100MB"))
        assertTrue(notice.contains("1 个文件无法读取"))
        assertTrue(notice.contains("pylaw/全国法规.db"))
    }

    @Test
    fun `extra sync result carries per-directory diagnostic reports`() {
        // 远程打不开目录时，诊断报告能直接告诉用户每个目录扫到了什么
        val result = GitBackupManager.ExtraSyncResult(
            files = 42, oversized = 0, unreadable = 0,
            sample = emptyList(),
            dirReports = listOf("pylaw：扫描 6 个子目录 / 42 个文件", "空目录A：扫描 0 个子目录 / 0 个文件")
        )
        assertEquals(2, result.dirReports.size)
        assertTrue(result.dirReports[0].contains("42 个文件"))
        assertTrue(result.dirReports[1].contains("0 个文件"))
    }
}
