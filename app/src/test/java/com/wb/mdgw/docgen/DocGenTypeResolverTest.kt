package com.wb.mdgw.docgen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocGenTypeResolverTest {

    private fun cand(code: String, label: String, id: String, keys: String) =
        DocGenTypeResolver.Candidate(code, label, id, keys.split(",").map { it.trim() }.toSet())

    private val candidates = listOf(
        cand(
            "1", "民事委托", "civil_entrust",
            "leib,anyou,weitr,bianh,badw,jied,zprq,wtrsfz,wtrdh,dailr,wdgx,dlrdh,wtxm,quanx,sq1,sq2,lsf," +
                "htbh,wtrq,fxgz,cbdw,bdqxx,thsj,thdd,ajqk,ssqq,basl,gcsj,gcfs,gcnr"
        ),
        cand(
            "5", "刑事委托", "criminal_entrust",
            "leib,anyou,weitr,bianh,badw,jied,zprq,wtrsfz,wtrdh,dailr,wdgx,dlrdh,wtxm,quanx,sq1,sq2,lsf," +
                "htbh,wtrq,fxgz,zcjg,zming,qzcs,jysuo,trrf,liangj,cbdw,bdqxx,thsj,thdd,ajqk,ssqq,basl,gcsj,gcfs,gcnr"
        ),
        cand(
            "8", "刑事法援", "criminal_legal_aid",
            "leib,anyou,weitr,bianh,badw,jied,zprq,wtrsfz,wtrdh,dailr,wdgx,dlrdh,wtxm,quanx,sq1,sq2,lsf," +
                "zcjg,zming,qzcs,jysuo,trrf,liangj,cbdw,bdqxx,thsj,thdd,ajqk,ssqq,basl,gcsj,gcfs,gcnr"
        ),
        cand(
            "9", "民事法援", "civil_legal_aid",
            "leib,anyou,weitr,bianh,badw,jied,zprq,wtrsfz,wtrdh,dailr,wdgx,dlrdh,wtxm,quanx,sq1,sq2,lsf," +
                "cbdw,bdqxx,thsj,thdd,ajqk,ssqq,basl,gcsj,gcfs,gcnr,yjrq,yjnr"
        )
    )

    @Test
    fun `docType 为 code 时精确匹配并提示切换`() {
        val r = DocGenTypeResolver.resolve("8", mapOf("weitr" to "张三"), candidates, "9")
        assertEquals("8", r.code)
        assertTrue(r.shouldSwitch)
    }

    @Test
    fun `docType 为显示名时匹配当前类型不切换`() {
        val r = DocGenTypeResolver.resolve("民事法援", emptyMap(), candidates, "9")
        assertEquals("9", r.code)
        assertFalse(r.shouldSwitch)
    }

    @Test
    fun `刑事法援字段自动识别`() {
        val values = mapOf(
            "leib" to "刑事", "jied" to "审查起诉", "zcjg" to "宁乡市公安局",
            "zming" to "盗窃", "qzcs" to "逮捕", "jysuo" to "宁乡县看守所",
            "trrf" to "否", "weitr" to "张三", "bianh" to "(2026)湘援0124刑126号",
            "wtxm" to "（一）", "quanx" to "刑事辩护"
        )
        val r = DocGenTypeResolver.resolve("", values, candidates, "9")
        assertEquals("8", r.code)
        assertTrue(r.shouldSwitch)
    }

    @Test
    fun `民事法援字段自动识别`() {
        val values = mapOf(
            "leib" to "民事", "jied" to "一审", "weitr" to "张三",
            "bianh" to "(2026)湘援0124民126号", "yjrq" to "2026年9月20日",
            "yjnr" to "阅卷摘录", "ssqq" to "判令还款", "wtxm" to "（三）"
        )
        val r = DocGenTypeResolver.resolve("", values, candidates, "8")
        assertEquals("9", r.code)
        assertTrue(r.shouldSwitch)
    }

    @Test
    fun `刑事委托字段自动识别`() {
        val values = mapOf(
            "leib" to "刑事", "jied" to "侦查", "zcjg" to "宁乡市公安局",
            "zming" to "盗窃", "weitr" to "张三", "htbh" to "(2026)湘委刑字第126号",
            "wtrq" to "2026年9月20日", "fxgz" to "已告知风险"
        )
        val r = DocGenTypeResolver.resolve("", values, candidates, "8")
        assertEquals("5", r.code)
        assertTrue(r.shouldSwitch)
    }

    @Test
    fun `民事委托字段自动识别`() {
        val values = mapOf(
            "leib" to "民事", "jied" to "一审", "weitr" to "张三",
            "htbh" to "(2026)湘委民字第126号", "fxgz" to "已告知风险", "ssqq" to "判令还款"
        )
        val r = DocGenTypeResolver.resolve("", values, candidates, "9")
        assertEquals("1", r.code)
        assertTrue(r.shouldSwitch)
    }

    @Test
    fun `仅有共有字段时保持当前类型`() {
        val values = mapOf("leib" to "民事", "weitr" to "张三", "anyou" to "民间借贷纠纷")
        val r = DocGenTypeResolver.resolve("", values, candidates, "9")
        assertEquals("9", r.code)
        assertFalse(r.shouldSwitch)
    }

    @Test
    fun `空 JSON 保持当前类型`() {
        val r = DocGenTypeResolver.resolve("", emptyMap(), candidates, "9")
        assertEquals("9", r.code)
        assertFalse(r.shouldSwitch)
    }
}
