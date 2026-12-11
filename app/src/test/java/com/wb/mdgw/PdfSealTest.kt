package com.wb.mdgw

import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import org.junit.Assert.assertEquals
import org.junit.Test

class PdfSealTest {

    @Test
    fun sealRect_centered() {
        // 中心(100,100)，边长50 → 左下角矩形(75,75,50,50)
        val r: PDRectangle = PdfSeal.sealRect(100f, 100f, 50f)
        assertEquals(75f, r.lowerLeftX, 1e-6f)
        assertEquals(75f, r.lowerLeftY, 1e-6f)
        assertEquals(50f, r.width, 1e-6f)
        assertEquals(50f, r.height, 1e-6f)
    }

    @Test
    fun sealRect_clampedAtOrigin() {
        // 中心在原点且超出页面时，左下角不应为负（coerceAtLeast(0)）
        val r: PDRectangle = PdfSeal.sealRect(0f, 0f, 20f)
        assertEquals(0f, r.lowerLeftX, 1e-6f)
        assertEquals(0f, r.lowerLeftY, 1e-6f)
        assertEquals(20f, r.width, 1e-6f)
    }

    @Test
    fun sealRect_signatureAspect() {
        // 手写签名：中心(100,100)，宽80高20 → 左下角(60,90)，宽80高20
        val r: PDRectangle = PdfSeal.sealRect(100f, 100f, 80f, 20f)
        assertEquals(60f, r.lowerLeftX, 1e-6f)
        assertEquals(90f, r.lowerLeftY, 1e-6f)
        assertEquals(80f, r.width, 1e-6f)
        assertEquals(20f, r.height, 1e-6f)
    }

    @Test
    fun multiMarkSpec_buildsPerMarkPdfGeometry() {
        // 两个标记各自换算到 PDF pt：签名在页面中部，印章在右下
        val spec1 = MarkExportGeometry.toSpec(
            centerX = 150f, centerY = 300f, widthPx = 120f, heightPx = 40f,
            viewW = 300f, viewH = 600f, pdfPtW = 595f, pdfPtH = 842f,
            alpha = 0.9f, underText = false
        )
        assertEquals(595f * 0.5f, spec1.centerXPt, 1e-3f)
        assertEquals(842f * 0.5f, spec1.centerYPt, 1e-3f)
        assertEquals(595f * 0.4f, spec1.widthPt, 1e-3f)
        assertEquals(595f * (40f / 300f), spec1.heightPt, 1e-3f)

        val spec2 = MarkExportGeometry.toSpec(
            centerX = 270f, centerY = 540f, widthPx = 60f, heightPx = 60f,
            viewW = 300f, viewH = 600f, pdfPtW = 595f, pdfPtH = 842f,
            alpha = 1f, underText = true
        )
        assertEquals(595f * 0.9f, spec2.centerXPt, 1e-3f)
        assertEquals(842f * 0.1f, spec2.centerYPt, 1e-3f) // 纵向翻转
        org.junit.Assert.assertTrue(spec2.underText)
    }
}
