package com.wb.mdgw

import org.junit.Assert.assertEquals
import org.junit.Test

class SignatureImportTest {

    @Test
    fun inkArgb_whiteBecomesTransparent() {
        assertEquals(0, SignatureImport.inkArgb(255, 255, 255))
        assertEquals(0, SignatureImport.inkArgb(250, 250, 250))
    }

    @Test
    fun inkArgb_blackBecomesOpaque() {
        assertEquals(-16777216, SignatureImport.inkArgb(0, 0, 0)) // 0xFF000000
    }

    @Test
    fun inkArgb_grayEdgeIsSemiTransparent() {
        val a = (SignatureImport.inkArgb(128, 128, 128) ushr 24) and 0xFF
        assert(a in 100..140) { "灰边 alpha=$a 应在半透明区间" }
    }

    @Test
    fun inkArgb_coloredInkKeepsHue() {
        // 蓝色笔迹：红通道接近 0，蓝通道明显高于红
        val c = SignatureImport.inkArgb(30, 90, 200)
        val r = (c shr 16) and 0xFF
        val b = c and 0xFF
        assert(b > r + 60) { "蓝墨应保留色相 b=$b r=$r" }
    }
}
