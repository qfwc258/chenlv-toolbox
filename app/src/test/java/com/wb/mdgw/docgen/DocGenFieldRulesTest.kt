package com.wb.mdgw.docgen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 民事法援「案由 → 委托项目」联动的纯逻辑校验（无 Android 依赖）。
 */
class DocGenFieldRulesTest {

    private fun docWith(cause: String, entrust: String): List<RuleLine> = listOf(
        RuleLine.group("委托授权"),
        RuleLine.field("leib", "民事"),
        RuleLine.field("anyou", cause),
        RuleLine.field("wtxm", entrust)
    )

    private fun entrustOf(lines: List<RuleLine>): String =
        lines.first { it.key == "wtxm" && it.isField }.value

    @Test
    fun `labor cause detection matches labor related causes`() {
        assertTrue(DocGenFieldRules.isLaborCause("劳动争议纠纷"))
        assertTrue(DocGenFieldRules.isLaborCause("劳动合同纠纷"))
        assertTrue(DocGenFieldRules.isLaborCause("追索劳动报酬纠纷"))
        assertEquals(DocGenFieldRules.ENTRUST_LABOR, DocGenFieldRules.entrustItemForCause("劳动争议"))
        assertEquals(DocGenFieldRules.ENTRUST_COMMON, DocGenFieldRules.entrustItemForCause("民间借贷纠纷"))
    }

    @Test
    fun `changing cause to labor switches entrust item to six`() {
        val old = docWith("民间借贷纠纷", "（三）")
        val new = docWith("劳动争议纠纷", "（三）")
        val linked = DocGenFieldRules.applyEntrustLink(old, new, CaseTypeStore.ID_CIVIL_AID)
        assertEquals("（六）", entrustOf(linked))
    }

    @Test
    fun `changing cause back to non labor switches entrust item to three`() {
        val old = docWith("劳动争议纠纷", "（六）")
        val new = docWith("民间借贷纠纷", "（六）")
        val linked = DocGenFieldRules.applyEntrustLink(old, new, CaseTypeStore.ID_CIVIL_AID)
        assertEquals("（三）", entrustOf(linked))
    }

    @Test
    fun `unchanged cause never overwrites manual entrust edit`() {
        // 案由没变 → 不联动，用户手改的委托项目保留
        val old = docWith("劳动争议纠纷", "（六）")
        val new = docWith("劳动争议纠纷", "（三）")
        val linked = DocGenFieldRules.applyEntrustLink(old, new, CaseTypeStore.ID_CIVIL_AID)
        assertSame(new, linked)
        assertEquals("（三）", entrustOf(linked))
    }

    @Test
    fun `non civil aid types are untouched`() {
        val old = docWith("民间借贷纠纷", "（三）")
        val new = docWith("劳动争议纠纷", "（三）")
        for (id in listOf(
            CaseTypeStore.ID_CRIMINAL_AID,
            CaseTypeStore.ID_CIVIL_ENTRUST,
            CaseTypeStore.ID_CRIMINAL_ENTRUST
        )) {
            assertSame(new, DocGenFieldRules.applyEntrustLink(old, new, id))
        }
    }

    @Test
    fun `missing entrust field is never created`() {
        val old = listOf(RuleLine.field("anyou", "民间借贷纠纷"))
        val new = listOf(RuleLine.field("anyou", "劳动争议纠纷"))
        val linked = DocGenFieldRules.applyEntrustLink(old, new, CaseTypeStore.ID_CIVIL_AID)
        assertEquals(1, linked.size)
        assertTrue(linked.none { it.key == "wtxm" })
    }

    @Test
    fun `blank entrust gets filled too`() {
        val old = docWith("民间借贷纠纷", "")
        val new = docWith("劳动争议", "")
        assertEquals("（六）", entrustOf(DocGenFieldRules.applyEntrustLink(old, new, CaseTypeStore.ID_CIVIL_AID)))
    }

    @Test
    fun `input is not mutated`() {
        val old = docWith("民间借贷纠纷", "（三）")
        val new = docWith("劳动争议", "（三）")
        DocGenFieldRules.applyEntrustLink(old, new, CaseTypeStore.ID_CIVIL_AID)
        assertEquals("（三）", entrustOf(new))
    }
}
