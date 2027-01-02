package com.wb.mdgw

import com.wb.mdgw.PdfEvidenceExtract.Segment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PdfEvidenceExtractTest {

    @Test
    fun parse_mixedRangesAndSingles() {
        val p = PdfEvidenceExtract.parse("1,2-3,4-15,16-18,19")
        assertNull(p.error)
        assertEquals(
            listOf(Segment(1, 1), Segment(2, 3), Segment(4, 15), Segment(16, 18), Segment(19, 19)),
            p.segments
        )
    }

    @Test
    fun parse_reversedRangeIsSwapped() {
        val p = PdfEvidenceExtract.parse("10-2")
        assertNull(p.error)
        assertEquals(listOf(Segment(2, 10)), p.segments)
    }

    @Test
    fun parse_tolerantToSpacesAndChineseComma() {
        val p = PdfEvidenceExtract.parse(" 1 ， 2 - 3 ,4")
        assertNull(p.error)
        assertEquals(listOf(Segment(1, 1), Segment(2, 3), Segment(4, 4)), p.segments)
    }

    @Test
    fun parse_chineseEnumerationComma() {
        val p = PdfEvidenceExtract.parse("1、2-3、4、5")
        assertNull(p.error)
        assertEquals(
            listOf(Segment(1, 1), Segment(2, 3), Segment(4, 4), Segment(5, 5)),
            p.segments
        )
    }

    @Test
    fun parse_mixedSeparatorsAndSpaces() {
        val p = PdfEvidenceExtract.parse(" 1 、 2-3 ， 4 , 5-6 、 ")
        assertNull(p.error)
        assertEquals(
            listOf(Segment(1, 1), Segment(2, 3), Segment(4, 4), Segment(5, 6)),
            p.segments
        )
    }

    @Test
    fun parse_enumerationCommaWithInvalidTokenStillErrors() {
        assertNotNull(PdfEvidenceExtract.parse("1、abc、3").error)
        assertNotNull(PdfEvidenceExtract.parse("1、2-").error)
    }

    @Test
    fun parse_ignoresEmptySegments() {
        val p = PdfEvidenceExtract.parse("1,,2-3,")
        assertNull(p.error)
        assertEquals(listOf(Segment(1, 1), Segment(2, 3)), p.segments)
    }

    @Test
    fun parse_emptyInputReturnsError() {
        assertNotNull(PdfEvidenceExtract.parse("  ").error)
    }

    @Test
    fun parse_invalidTokenReturnsError() {
        assertNotNull(PdfEvidenceExtract.parse("1,abc,3").error)
        assertNotNull(PdfEvidenceExtract.parse("1,2-").error)
    }

    @Test
    fun validate_reportsOutOfBounds() {
        val segs = listOf(Segment(1, 1), Segment(4, 9))
        assertNull(PdfEvidenceExtract.validate(segs, 10))
        assertNotNull(PdfEvidenceExtract.validate(segs, 8))
        assertNotNull(PdfEvidenceExtract.validate(segs, 0))
    }

    @Test
    fun outputName_usesEvidenceIndexAndSanitizes() {
        assertEquals("证据一-合同首页.pdf", PdfEvidenceExtract.outputName(0, "合同首页"))
        assertEquals("证据二.pdf", PdfEvidenceExtract.outputName(1, "  "))
        assertEquals("证据三-a_b.pdf", PdfEvidenceExtract.outputName(2, "a/b"))
    }

    @Test
    fun outputName_appendsSuffix() {
        assertEquals("证据一-合同首页-张三.pdf", PdfEvidenceExtract.outputName(0, "合同首页", "张三"))
        assertEquals("证据二-张三.pdf", PdfEvidenceExtract.outputName(1, "  ", "张三"))
    }

    @Test
    fun outputName_blankSuffixKeepsOriginal() {
        assertEquals("证据一-合同首页.pdf", PdfEvidenceExtract.outputName(0, "合同首页", ""))
        assertEquals("证据二.pdf", PdfEvidenceExtract.outputName(1, "", "   "))
        assertEquals("证据三.pdf", PdfEvidenceExtract.outputName(2, "", "- -"))
    }

    @Test
    fun outputName_suffixSanitizesAndTruncates() {
        assertEquals("证据四-合同-张_三_.pdf", PdfEvidenceExtract.outputName(3, "合同", " 张/三:- "))
        assertEquals("证据五-张三.pdf", PdfEvidenceExtract.outputName(4, "", " -张三- "))
        assertEquals("证据六-${"a".repeat(40)}.pdf", PdfEvidenceExtract.outputName(5, "", "a".repeat(60)))
    }

    @Test
    fun chineseNumber_handlesLegalNumberingBoundaries() {
        assertEquals("一", PdfEvidenceExtract.chineseNumber(1))
        assertEquals("十", PdfEvidenceExtract.chineseNumber(10))
        assertEquals("十一", PdfEvidenceExtract.chineseNumber(11))
        assertEquals("二十", PdfEvidenceExtract.chineseNumber(20))
        assertEquals("二十一", PdfEvidenceExtract.chineseNumber(21))
        assertEquals("九十九", PdfEvidenceExtract.chineseNumber(99))
        assertEquals("一百", PdfEvidenceExtract.chineseNumber(100))
        assertEquals("一百零一", PdfEvidenceExtract.chineseNumber(101))
        assertEquals("一百一十", PdfEvidenceExtract.chineseNumber(110))
        assertEquals("一百二十三", PdfEvidenceExtract.chineseNumber(123))
        assertEquals("九百九十九", PdfEvidenceExtract.chineseNumber(999))
        assertEquals("一千", PdfEvidenceExtract.chineseNumber(1000))
        assertEquals("一千零一", PdfEvidenceExtract.chineseNumber(1001))
        assertEquals("一千零一十", PdfEvidenceExtract.chineseNumber(1010))
        assertEquals("一千一百零一", PdfEvidenceExtract.chineseNumber(1101))
        assertEquals("九千九百九十九", PdfEvidenceExtract.chineseNumber(9999))
        assertEquals("10000", PdfEvidenceExtract.chineseNumber(10000))
    }

    @Test
    fun outputName_customPrefixWithChineseOrDigitNumber() {
        // 自定义前缀 × 中文/数字序号 × 统一后缀
        assertEquals("附件一-合同首页.pdf",
            PdfEvidenceExtract.outputName(0, "合同首页", prefix = "附件"))
        assertEquals("附件1-合同首页.pdf",
            PdfEvidenceExtract.outputName(0, "合同首页", prefix = "附件", cnNum = false))
        assertEquals("被告证据-二-转账记录-李四.pdf",
            PdfEvidenceExtract.outputName(1, "转账记录", "李四", prefix = "被告证据-"))
        assertEquals("被告证据-2-转账记录-李四.pdf",
            PdfEvidenceExtract.outputName(1, "转账记录", "李四", prefix = "被告证据-", cnNum = false))
        // 前缀留空只保留序号
        assertEquals("一-合同首页.pdf",
            PdfEvidenceExtract.outputName(0, "合同首页", prefix = ""))
        assertEquals("11-合同首页.pdf",
            PdfEvidenceExtract.outputName(10, "合同首页", prefix = "  ", cnNum = false))
        // 前缀清洗与限长
        assertEquals("附_件三.pdf",
            PdfEvidenceExtract.outputName(2, "", prefix = "-附/件"))
        assertEquals("${"甲".repeat(20)}四.pdf",
            PdfEvidenceExtract.outputName(3, "", prefix = "甲".repeat(30)))
    }

    @Test
    fun labelOfMatchesOutputNamePrefix() {
        assertEquals("证据一", PdfEvidenceExtract.labelOf(0))
        assertEquals("证据10", PdfEvidenceExtract.labelOf(9, cnNum = false))
        assertEquals("附件十一", PdfEvidenceExtract.labelOf(10, prefix = "附件"))
        assertEquals("十二", PdfEvidenceExtract.labelOf(11, prefix = ""))
    }
}
