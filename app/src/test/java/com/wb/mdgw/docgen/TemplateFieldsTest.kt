package com.wb.mdgw.docgen

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 文书类型 ↔ 主要字段联动的纯逻辑校验：
 *  1. 首位阿拉伯数字「包含」匹配（v5.2.0：数字在开头/中间/末尾均可，Word/PDF 一视同仁）；
 *  2. 由扫描到的占位符 key + 内置结构生成字段表单（模板为准）。
 */
class TemplateFieldsTest {

    // ---------- 首位数字包含匹配 ----------

    @Test
    fun `first digit extracts leading arabic digit or null`() {
        assertEquals('1', TemplateFields.firstDigit("1"))
        assertEquals('1', TemplateFields.firstDigit("民事1"))
        assertEquals('8', TemplateFields.firstDigit("8"))
        assertEquals('9', TemplateFields.firstDigit("9-法援"))
        assertEquals(null, TemplateFields.firstDigit("A"))
        assertEquals(null, TemplateFields.firstDigit(""))
    }

    @Test
    fun `matches type by first digit anywhere in file name`() {
        // 数字在开头
        assertTrue(TemplateFields.matchesType("1-民事委托书.docx", "1"))
        assertTrue(TemplateFields.matchesType("9-法援.dto.docx", "9"))
        // 数字在中间 / 末尾
        assertTrue(TemplateFields.matchesType("民事起诉状1.docx", "1"))
        assertTrue(TemplateFields.matchesType("委托书-1终稿.docx", "1"))
        // 含首位数字即命中（含 10/11 —— 新口径不再排除）
        assertTrue(TemplateFields.matchesType("10-委托书.docx", "1"))
        assertTrue(TemplateFields.matchesType("11-委托书.docx", "1"))
        // PDF 一视同仁
        assertTrue(TemplateFields.matchesType("附件1.pdf", "1"))
        assertTrue(TemplateFields.matchesType("9-法援材料.pdf", "9"))
        // 不含该数字 → 不命中
        assertFalse(TemplateFields.matchesType("2-调查.docx", "1"))
        assertFalse(TemplateFields.matchesType("民事起诉状.docx", "1"))
        // 空码不命中
        assertFalse(TemplateFields.matchesType("1-委托书.docx", ""))
    }

    @Test
    fun `matches type falls back to raw code when no digit`() {
        assertTrue(TemplateFields.matchesType("A-授权.docx", "A"))
        assertTrue(TemplateFields.matchesType("x-授权a.docx", "a")) // 忽略大小写
        assertFalse(TemplateFields.matchesType("B-授权.docx", "A"))
    }

    // ---------- 结构生成 ----------

    private val builtin = listOf(
        RuleLine.group("委托授权"),
        RuleLine.field("leib", "民事"),
        RuleLine.field("weitr", "张三"),
        RuleLine.field("jied", "一审"),
        RuleLine.group("调证"),
        RuleLine.comment("#案件情况"),
        RuleLine.field("cbdw", ""),
        RuleLine.group("结案信息"),
        RuleLine.field("anhao", "")
    )

    @Test
    fun `build structure keeps only scanned keys with their builtin group and default`() {
        // 模板只用到 weitr / cbdw / jied
        val target = TemplateFields.buildStructure(listOf("weitr", "cbdw", "jied"), builtin) { key ->
            mapOf("weitr" to "李四", "cbdw" to "某银行", "jied" to "二审")[key] ?: ""
        }
        val groups = target.filter { it.isGroup }.map { it.text }
        assertEquals(listOf("委托授权", "调证"), groups)
        // 委托授权组里只留了 weitr、jied（leib 未被扫描）
        val delegated = target.dropWhile { !(it.isGroup && it.text == "委托授权") }
            .drop(1) // 跳过分组标题本身
            .takeWhile { !it.isGroup }
            .filter { it.isField }.map { it.key }
        assertEquals(listOf("weitr", "jied"), delegated)
        // 值来自 valueOf（有效默认值），不是内置结构里的旧值
        assertEquals("李四", target.first { it.key == "weitr" }.value)
        assertEquals("二审", target.first { it.key == "jied" }.value)
        // 调证组的注释跟随保留，cbdw 值被注入
        assertTrue(target.any { it.isComment && it.text == "#案件情况" })
        assertEquals("某银行", target.first { it.key == "cbdw" }.value)
        // 结案信息组整块没有命中字段 → 分组标题与 anhao 都不出现
        assertFalse(target.any { it.key == "anhao" })
        assertFalse(groups.contains("结案信息"))
    }

    @Test
    fun `scanned keys absent from builtin go to template group`() {
        val target = TemplateFields.buildStructure(listOf("weitr", "dlrzj"), builtin) { "值" }
        assertTrue(target.any { it.isGroup && it.text == TemplateFields.TEMPLATE_GROUP })
        val custom = target.dropWhile { !(it.isGroup && it.text == TemplateFields.TEMPLATE_GROUP) }
            .filter { it.isField }.map { it.key }
        assertEquals(listOf("dlrzj"), custom)
        assertEquals("值", target.first { it.key == "dlrzj" }.value)
    }

    @Test
    fun `empty scan returns empty so caller falls back to builtin`() {
        assertTrue(TemplateFields.buildStructure(emptyList(), builtin) { "" }.isEmpty())
    }

    @Test
    fun `duplicate scanned keys do not duplicate fields`() {
        val target = TemplateFields.buildStructure(listOf("weitr", "weitr", "jied"), builtin) { "" }
        assertEquals(2, target.count { it.isField })
    }

    // ---------- 端到端：按前缀筛模板并扫描占位符 ----------

    /** 构造一个含 word/document.xml 的最小 docx，正文里放入裸拼音占位符 */
    private fun writeDocx(file: File, vararg tokens: String) {
        val body = tokens.joinToString(" ") { "<w:p><w:r><w:t>$it</w:t></w:r></w:p>" }
        val xml = """<?xml version="1.0" encoding="UTF-8"?><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>$body</w:body></w:document>"""
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zip ->
            zip.putNextEntry(ZipEntry("word/document.xml"))
            zip.write(xml.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        file.writeBytes(bos.toByteArray())
    }

    @Test
    fun `scanKeys reads first-digit-containing templates and finds placeholders`() {
        val dir = kotlin.io.path.createTempDirectory("docgen-scan").toFile()
        val t1 = File(dir, "1-委托书.docx").also { writeDocx(it, "委托人", "weitr", "leib") }
        val t10 = File(dir, "10-委托书.docx").also { writeDocx(it, "cbdw") } // 首位数字 1 → 码 1 命中
        val t9 = File(dir, "9-法援.docx").also { writeDocx(it, "anhao") }
        val pdf = File(dir, "1-附件.pdf").also { it.writeText("not a docx") } // pdf 不参与扫描
        val files = DocTemplateDir.scan(dir.path)
        assertEquals(4, files.size)

        val standard = listOf("leib", "weitr", "cbdw", "anhao")
        val keys1 = TemplateFields.scanKeys(files, "1", standard)
        assertTrue("1 号模板的占位符应被扫到", "weitr" in keys1 && "leib" in keys1)
        assertTrue("首位数字 1，10 号模板的 cbdw 也命中", "cbdw" in keys1)
        assertFalse("9 号模板不含 1，不命中", "anhao" in keys1)

        val keys10 = TemplateFields.scanKeys(files, "10", standard)
        assertTrue("10 号模板独立扫描（首位数字 1）", "cbdw" in keys10)

        // pickTemplates 只取 docx；pdf 排除
        assertTrue(TemplateFields.pickTemplates(files, "1").all { it.isDocx })
        assertTrue(t1.exists() && t10.exists() && t9.exists() && pdf.exists())
    }

    // ---------- 快照恢复：切走再切回时保留自定义结构 ----------

    @Test
    fun `restore snapshot keeps custom order groups aliases and values`() {
        // 用户改了分组名、调了顺序、加了中文别名、填了值；模板扫出的 key 全是老的
        val snapshot = listOf(
            RuleLine.group("我的授权"),
            RuleLine.field("jied", "二审", "阶段"),
            RuleLine.field("weitr", "张三", "委托人"),
            RuleLine.comment("#备注"),
            RuleLine.field("cbdw", "某银行")
        )
        val restored = TemplateFields.restoreSnapshot(
            snapshot, listOf("jied", "weitr", "cbdw")
        ) { "默认值" }
        // 无新增字段时原样返回，一字节都不重排
        assertEquals(snapshot, restored)
        assertEquals("我的授权", restored.first { it.isGroup }.text)
        assertEquals("张三", restored.first { it.key == "weitr" }.value)
        assertEquals("委托人", restored.first { it.key == "weitr" }.alias)
        assertEquals(listOf("jied", "weitr", "cbdw"), restored.filter { it.isField }.map { it.key })
        assertTrue(restored.any { it.isComment && it.text == "#备注" })
    }

    @Test
    fun `restore snapshot appends new scanned keys into template group before next group`() {
        val snapshot = listOf(
            RuleLine.group("委托授权"),
            RuleLine.field("weitr", "张三"),
            RuleLine.group(TemplateFields.TEMPLATE_GROUP),
            RuleLine.field("oldnew", "旧值"),
            RuleLine.group("结案"),
            RuleLine.field("anhao", "案号")
        )
        val restored = TemplateFields.restoreSnapshot(
            snapshot, listOf("weitr", "oldnew", "extra1", "extra2")
        ) { "模板默认:$it" }
        assertEquals(
            listOf("weitr", "oldnew", "extra1", "extra2", "anhao"),
            restored.filter { it.isField }.map { it.key }
        )
        // 新字段插在「模板字段」组内、结案分组之前
        assertTrue(restored.indexOfFirst { it.key == "extra1" } <
            restored.indexOfFirst { it.isGroup && it.text == "结案" })
        assertEquals("模板默认:extra2", restored.first { it.key == "extra2" }.value)
        // 快照里已有的字段值不被默认值覆盖
        assertEquals("张三", restored.first { it.key == "weitr" }.value)
        assertEquals("旧值", restored.first { it.key == "oldnew" }.value)
    }

    @Test
    fun `restore snapshot creates template group when missing`() {
        val snapshot = listOf(
            RuleLine.group("委托授权"),
            RuleLine.field("weitr", "张三")
        )
        val restored = TemplateFields.restoreSnapshot(snapshot, listOf("weitr", "newkey")) { "v" }
        assertEquals(
            listOf("委托授权", TemplateFields.TEMPLATE_GROUP),
            restored.filter { it.isGroup }.map { it.text }
        )
        assertEquals("v", restored.first { it.key == "newkey" }.value)
        assertEquals("张三", restored.first { it.key == "weitr" }.value)
    }

    @Test
    fun `restore snapshot does not duplicate new keys`() {
        val snapshot = listOf(RuleLine.field("a", "1"))
        val restored = TemplateFields.restoreSnapshot(snapshot, listOf("a", "b", "b")) { "x" }
        assertEquals(2, restored.count { it.isField })
    }

    // ---------- 类型隔离决策：各类型各自保持 ----------

    @Test
    fun `resolve for type keeps own snapshot values but rebuilds structure from template keys`() {
        // 快照：改过字段名、调过顺序、填了值，还有一个模板已不存在的旧字段 oldfield
        val snapshot = listOf(
            RuleLine.group("我的分组"),
            RuleLine.field("weitr", "类型A张三", "委托人"),
            RuleLine.field("leib", "类型A民事"),
            RuleLine.field("oldfield", "已删字段的值")
        )
        // 模板只扫到 weitr / leib；模板新增 unknownkey（内置没有）
        val (lines, source) = TemplateFields.resolveForType(
            snapshot, listOf("weitr", "leib", "unknownkey"), builtin
        ) { "默认值-$it" }
        assertEquals("snapshot", source)
        // 字段集合严格 = 模板扫描 key（顺序沿用内置结构 leib→weitr，新 key 追加末尾）；
        // 快照里模板没有的 oldfield 被剔除
        assertEquals(setOf("weitr", "leib", "unknownkey"), lines.filter { it.isField }.map { it.key }.toSet())
        assertEquals(3, lines.count { it.isField })
        assertFalse(lines.any { it.key == "oldfield" })
        // 值和别名从快照按 key 取
        assertEquals("类型A张三", lines.first { it.key == "weitr" }.value)
        assertEquals("委托人", lines.first { it.key == "weitr" }.alias)
        assertEquals("类型A民事", lines.first { it.key == "leib" }.value)
        // 结构按内置分组重建（不再是快照的「我的分组」）；新 key 用默认值
        assertTrue(lines.any { it.isGroup && it.text == "委托授权" })
        assertEquals("默认值-unknownkey", lines.first { it.key == "unknownkey" }.value)
    }

    @Test
    fun `resolve for type first use is clean and never inherits other type values`() {
        // 无快照：按模板 key + 内置结构生成干净表单，值只用本类型 valueOf
        val (lines, source) = TemplateFields.resolveForType(null, listOf("weitr", "leib"), builtin) {
            mapOf("weitr" to "本类型默认", "leib" to "民事")[it] ?: ""
        }
        assertEquals("template", source)
        assertEquals("本类型默认", lines.first { it.key == "weitr" }.value)
        assertEquals("民事", lines.first { it.key == "leib" }.value)
        // 内置里有但模板没预留的字段（jied）不出现，且没有任何「上一个类型」的值残留
        assertFalse(lines.any { it.key == "jied" })
        assertEquals(2, lines.count { it.isField })
    }

    @Test
    fun `resolve for type with no scanned keys returns empty for UI hint`() {
        // v5.2.0：扫不到占位符 → 空列表 + source=empty，UI 提示，不再回退内置
        val (lines, source) = TemplateFields.resolveForType(null, emptyList(), builtin) { "兜底-$it" }
        assertEquals("empty", source)
        assertTrue(lines.isEmpty())
    }

    @Test
    fun `resolve for type filters builtin fields not present in template`() {
        // 仅内置有、模板没有的字段（jied / cbdw / anhao）一律剔除；空分组连带删除
        val (lines, source) = TemplateFields.resolveForType(null, listOf("weitr"), builtin) { "默认-$it" }
        assertEquals("template", source)
        assertEquals(listOf("weitr"), lines.filter { it.isField }.map { it.key })
        assertFalse(lines.any { it.isGroup && it.text == "结案信息" }) // 空分组删除
        assertFalse(lines.any { it.isComment && it.text == "#案件情况" }) // 空分组的注释一并删除
    }
}
