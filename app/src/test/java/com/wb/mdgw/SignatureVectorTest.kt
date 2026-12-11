package com.wb.mdgw

import org.junit.Assert.*
import org.junit.Test

class SignatureVectorTest {

    private fun sample(): SignatureVector = SignatureVector(
        aspect = 3f,
        strokes = listOf(
            SignatureVector.Stroke(
                colorArgb = 0xFF111111.toInt(),
                widthRatio = 0.04f,
                points = listOf(
                    SignatureVector.Pt(0f, 0.5f),
                    SignatureVector.Pt(0.5f, 0.2f),
                    SignatureVector.Pt(1f, 0.5f)
                )
            )
        )
    )

    @Test
    fun serialize_deserialize_roundTrip() {
        val v = sample()
        val text = SignatureVector.serialize(v)
        val back = SignatureVector.deserialize(text)
        assertNotNull(back)
        assertEquals(v.aspect, back!!.aspect, 1e-6f)
        assertEquals(1, back.strokes.size)
        assertEquals(v.strokes[0].colorArgb, back.strokes[0].colorArgb)
        assertEquals(v.strokes[0].widthRatio, back.strokes[0].widthRatio, 1e-6f)
        assertEquals(3, back.strokes[0].points.size)
        assertEquals(v.strokes[0].points[2].x, back.strokes[0].points[2].x, 1e-6f)
    }

    @Test
    fun strokeWidth_scalesWithTargetAndMultiplier() {
        val v = sample()
        val s = v.strokes[0]
        // 笔宽 = 相对宽度 × 目标宽 × 倍率
        assertEquals(8f, v.strokeWidthPx(s, 200, 1f), 1e-6f)
        assertEquals(16f, v.strokeWidthPx(s, 200, 2f), 1e-6f)
        // 目标越宽笔迹越粗（与源签名写多大解耦）
        assertEquals(40f, v.strokeWidthPx(s, 1000, 1f), 1e-6f)
    }

    @Test
    fun strokeWidth_hasLowerBound() {
        val v = sample()
        assertEquals(0.75f, v.strokeWidthPx(v.strokes[0], 10, 0.1f), 1e-6f)
    }

    @Test
    fun targetHeight_fromAspect() {
        val v = sample() // aspect 3
        assertEquals(100, v.targetHeightPx(300))
    }

    @Test
    fun fromStrokes_normalizesAndComputesAspect() {
        val bounds = SignatureGeometry.Bounds(100, 200, 500, 320) // w=400 h=120
        val raw = listOf(
            SignatureVector.Companion.RawStroke(
                0xFF000000.toInt(), 16f,
                listOf(100f to 200f, 300f to 260f, 500f to 320f)
            )
        )
        val v = SignatureVector.fromStrokes(raw, bounds)!!
        // Bounds.width = right-left+1 = 401, height = bottom-top+1 = 121
        assertEquals(401f / 121f, v.aspect, 1e-6f)
        assertEquals(16f / 401f, v.strokes[0].widthRatio, 1e-6f)
        assertEquals(0f, v.strokes[0].points[0].x, 1e-6f)
        assertEquals(400f / 401f, v.strokes[0].points[2].x, 1e-6f)
    }

    @Test
    fun brushWidth_roundTrip_and_backwardCompatible() {
        // 新格式带笔锋系数 w
        val v = SignatureVector(
            aspect = 2f,
            strokes = listOf(SignatureVector.Stroke(
                0xFF000000.toInt(), 0.05f,
                listOf(SignatureVector.Pt(0f, 0f, 1f), SignatureVector.Pt(0.5f, 0.5f, 0.3f), SignatureVector.Pt(1f, 1f, 0.8f))
            ))
        )
        val back = SignatureVector.deserialize(SignatureVector.serialize(v))!!
        assertTrue(back.hasBrush)
        assertEquals(0.3f, back.strokes[0].points[1].w, 1e-6f)
        // 旧格式（每点只有 x,y）缺省 w=1，无笔锋
        val legacy = SignatureVector.deserialize("SV1|2|-16777216;0.05;0.0,0.0;1.0,1.0")!!
        assertFalse(legacy.hasBrush)
        assertEquals(1f, legacy.strokes[0].points[0].w, 1e-6f)
    }

    @Test
    fun deserialize_rejectsGarbage() {
        assertNull(SignatureVector.deserialize(""))
        assertNull(SignatureVector.deserialize("garbage"))
        assertNull(SignatureVector.deserialize("SV1|3|bad"))
    }
}
