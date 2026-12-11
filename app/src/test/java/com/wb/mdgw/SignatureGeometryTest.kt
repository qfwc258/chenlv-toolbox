package com.wb.mdgw

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SignatureGeometryTest {

    private fun pixels(w: Int, h: Int, fill: (x: Int, y: Int) -> Int): IntArray =
        IntArray(w * h) { i -> fill(i % w, i / w) }

    @Test
    fun `全透明返回 null`() {
        assertNull(SignatureGeometry.trimBounds(pixels(10, 10) { _, _ -> 0 }, 10, 10))
    }

    @Test
    fun `按非透明像素裁剪并加留白`() {
        val px = pixels(20, 20) { x, y ->
            if (x in 7..10 && y in 8..12) 0xFF000000.toInt() else 0
        }
        val b = SignatureGeometry.trimBounds(px, 20, 20, padding = 2)!!
        assertEquals(5, b.left)
        assertEquals(6, b.top)
        assertEquals(12, b.right)
        assertEquals(14, b.bottom)
        assertEquals(8, b.width)
        assertEquals(9, b.height)
    }

    @Test
    fun `旋转外接尺寸保持紧包围盒`() {
        assertEquals(10 to 4, SignatureGeometry.rotatedSize(10, 4, 0f))
        assertEquals(4 to 10, SignatureGeometry.rotatedSize(10, 4, 90f))
        val (w, h) = SignatureGeometry.rotatedSize(10, 4, 45f)
        assertEquals(10, w)
        assertEquals(10, h)
    }

    @Test
    fun `按目标宽度算比例高度`() {
        val (w, h) = SignatureGeometry.scaledSize(400, 100, 120f)
        assertEquals(120f, w)
        assertEquals(30f, h)
    }
}
