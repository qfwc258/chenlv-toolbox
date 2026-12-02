package com.wb.mdgw.elementdoc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 复现并锁定「同一行多个标签」回填错位：
 * 官方骨架把「出生日期」「民族」放在一行，AI 按提示词返回整行文本时，
 * 必须各归其位，不能把出生日期的内容写进民族栏。
 */
class InlineLabelReflowTest {

    private val skeleton = "姓名：\n性别：男□    女□\n出生日期：        年        月        日        民族：\n工作单位：        职务：        联系电话：\n住所地（户籍所在地）：\n经常居住地：\n证件类型：\n证件号码："

    @Test
    fun `出生日期与民族同行各归其位`() {
        val ai = """
            姓名：张三
            性别：男☑
            出生日期：1990 年 3 月 5 日        民族：汉族
            工作单位：某公司        职务：经理        联系电话：13900000000
            住所地（户籍所在地）：长沙市
            经常居住地：长沙市
            证件类型：居民身份证
            证件号码：430100199003051234
        """.trimIndent()
        val out = ElementAiFillEngine.reflowToTemplate(ai, skeleton)
        val birthLine = out.lines().first { it.contains("出生日期") }
        assertTrue("出生日期应落在出生日期栏: $birthLine", birthLine.contains("出生日期：1990 年 3 月 5 日"))
        assertTrue("民族应落在民族栏: $birthLine", birthLine.contains("民族：汉族"))
        assertFalse("出生日期不得串到民族栏后: $birthLine", birthLine.contains("民族： 1990"))
    }

    @Test
    fun `工作单位职务电话同行各归其位`() {
        val ai = """
            姓名：张三
            性别：男☑
            出生日期：1990 年 3 月 5 日        民族：汉族
            工作单位：某公司        职务：经理        联系电话：13900000000
            住所地（户籍所在地）：长沙市
            经常居住地：长沙市
            证件类型：居民身份证
            证件号码：430100199003051234
        """.trimIndent()
        val out = ElementAiFillEngine.reflowToTemplate(ai, skeleton)
        val workLine = out.lines().first { it.contains("工作单位") }
        assertTrue("工作单位应归位: $workLine", workLine.contains("工作单位：某公司"))
        assertTrue("职务应归位: $workLine", workLine.contains("职务：经理"))
        assertTrue("电话应归位: $workLine", workLine.contains("联系电话：13900000000"))
    }

    @Test
    fun `骨架不含年月日占位也能回填`() {
        val sk = "出生日期：        民族：\n文化程度："
        val ai = "出生日期：1985 年 12 月 1 日        民族：回族\n文化程度：大学"
        val out = ElementAiFillEngine.reflowToTemplate(ai, sk)
        val birthLine = out.lines().first { it.contains("出生日期") }
        assertTrue("出生日期归位: $birthLine", birthLine.contains("出生日期：1985 年 12 月 1 日"))
        assertTrue("民族归位: $birthLine", birthLine.contains("民族：回族"))
    }

    @Test
    fun `日期格式变化不会把年月日串进民族栏`() {
        // 上次发现的隐患：AI 返回里日期写法变化（无空格/带斜杠），
        // 旧正则会把「月5日」吞进民族标签，导致兜底误匹配。
        listOf(
            "出生日期：1990年3月5日 民族：汉族",
            "出生日期：1990/3/5 民族：汉族",
            "出生日期：1990 年 3 月 5 日  民族：汉族",
            "出生日期：1990-03-05 民族：汉族"
        ).forEach { line ->
            val ai = "姓名：张三\n性别：男☑\n$line\n工作单位：某公司\n住所地（户籍所在地）：长沙市\n经常居住地：长沙市\n证件类型：居民身份证\n证件号码：430100199003051234"
            val out = ElementAiFillEngine.reflowToTemplate(ai, skeleton)
            val birthLine = out.lines().first { it.contains("出生日期") }
            assertTrue("$line 应归位: $birthLine", birthLine.contains("民族：汉族"))
            assertFalse("$line 不得串栏: $birthLine", birthLine.contains("民族： 1990") && birthLine.contains("出生日期：        年"))
            assertTrue("出生日期栏应被填: $birthLine", !birthLine.contains("出生日期：        年"))
        }
    }

    @Test
    fun `法定代表人带斜杠标签同行回填`() {
        val sk = "法定代表人 / 负责人：        职务：        联系电话：\n统一社会信用代码："
        val ai = "法定代表人/负责人：张三  职务：经理  联系电话：13800000000\n统一社会信用代码：91330106MA2DEMO01X"
        val out = ElementAiFillEngine.reflowToTemplate(ai, sk)
        val line = out.lines().first { it.contains("负责人") }
        assertTrue("负责人归位: $line", line.contains("负责人：张三"))
        assertTrue("职务归位: $line", line.contains("职务：经理"))
        assertTrue("电话归位: $line", line.contains("联系电话：13800000000"))
    }

    @Test
    fun `证件类型与号码同行回填`() {
        val sk = "证件类型：\n证件号码："
        val ai = "证件类型：居民身份证\n证件号码：430100199003051234"
        val out = ElementAiFillEngine.reflowToTemplate(ai, sk)
        assertTrue(out.contains("证件类型： 居民身份证"))
        assertTrue(out.contains("证件号码： 430100199003051234"))
    }

    @Test
    fun `仅提供出生日期时民族保持空占位`() {
        val ai = """
            姓名：张三
            性别：男☑
            出生日期：1990 年 3 月 5 日
            工作单位：某公司
            住所地（户籍所在地）：长沙市
            经常居住地：长沙市
            证件类型：居民身份证
            证件号码：430100199003051234
        """.trimIndent()
        val out = ElementAiFillEngine.reflowToTemplate(ai, skeleton)
        val birthLine = out.lines().first { it.contains("出生日期") }
        assertTrue("出生日期归位: $birthLine", birthLine.contains("出生日期：1990 年 3 月 5 日"))
        assertFalse("不应把出生日期串到民族栏: $birthLine", birthLine.contains("民族： 1990"))
    }
}
