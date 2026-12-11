package com.wb.mdgw

import org.junit.Assert.*
import org.junit.Test

class BrushDynamicsTest {

    private fun slowThenFast(): List<BrushDynamics.Sample> = listOf(
        BrushDynamics.Sample(0f, 0f, 0),      // 起笔
        BrushDynamics.Sample(10f, 0f, 60),    // 慢
        BrushDynamics.Sample(20f, 0f, 120),   // 慢
        BrushDynamics.Sample(80f, 0f, 140),   // 快
        BrushDynamics.Sample(140f, 0f, 160),  // 快
        BrushDynamics.Sample(150f, 0f, 220)   // 收笔
    )

    @Test
    fun off_isAllFullWidth() {
        val ws = BrushDynamics.widths(slowThenFast(), BrushDynamics.Strength.OFF)
        assertTrue(ws.all { it == 1f })
        assertEquals(0f, BrushDynamics.spread(ws), 1e-6f)
    }

    @Test
    fun normal_hasVariation() {
        val ws = BrushDynamics.widths(slowThenFast(), BrushDynamics.Strength.NORMAL)
        assertTrue(BrushDynamics.spread(ws) > 0.15f)
        assertTrue(ws.all { it in 0.15f..1f })
    }

    @Test
    fun stronger_hasMoreSpread() {
        val light = BrushDynamics.spread(BrushDynamics.widths(slowThenFast(), BrushDynamics.Strength.LIGHT))
        val strong = BrushDynamics.spread(BrushDynamics.widths(slowThenFast(), BrushDynamics.Strength.STRONG))
        assertTrue("strong($strong) should exceed light($light)", strong > light)
    }

    @Test
    fun shortStroke_fallsBackToUniform() {
        val ws = BrushDynamics.widths(listOf(
            BrushDynamics.Sample(0f, 0f, 0), BrushDynamics.Sample(5f, 5f, 10)
        ), BrushDynamics.Strength.STRONG)
        assertTrue(ws.all { it == 1f })
    }

    @Test
    fun empty_and_single() {
        assertTrue(BrushDynamics.widths(emptyList(), BrushDynamics.Strength.NORMAL).isEmpty())
        assertEquals(listOf(1f), BrushDynamics.widths(
            listOf(BrushDynamics.Sample(1f, 1f, 1)), BrushDynamics.Strength.NORMAL))
    }

    /** 手机上手写通常只有 0.1~0.6 px/ms：自适应参考速度必须让这种慢速但变速的笔画有明显笔锋 */
    @Test
    fun slow_handwriting_still_has_visible_brush() {
        val slow = mutableListOf<BrushDynamics.Sample>()
        var x = 0f
        var t = 0L
        repeat(30) { i ->
            slow.add(BrushDynamics.Sample(x, 0f, t))
            // 每 16ms 前进的像素在 2~12 间起伏（≈0.12~0.75 px/ms），
            // 模拟真实签名这种慢速但有快慢节奏的书写
            val step = 2f + (i * 7 % 11).toFloat()
            x += step
            t += 16
        }
        val ws = BrushDynamics.widths(slow, BrushDynamics.Strength.NORMAL)
        assertTrue("慢速变速书写 spread=${BrushDynamics.spread(ws)} 应 > 0.2",
            BrushDynamics.spread(ws) > 0.2f)
        assertTrue("慢速变速书写最细系数 ${ws.minOrNull()} 应 <= 0.6",
            (ws.minOrNull() ?: 1f) <= 0.6f)
        assertTrue(ws.all { it in 0.15f..1f })
    }

    /** 显式传参考速度时按给定值算（兼容旧调用与特殊场景） */
    @Test
    fun explicit_ref_speed_is_honored() {
        val ws = BrushDynamics.widths(slowThenFast(), BrushDynamics.Strength.NORMAL, refSpeed = 4f)
        assertTrue(ws.all { it in 0.15f..1f })
        // 给定很大的参考速度 → 整体偏粗
        val auto = BrushDynamics.widths(slowThenFast(), BrushDynamics.Strength.NORMAL)
        assertTrue((ws.minOrNull() ?: 0f) > (auto.minOrNull() ?: 1f))
    }
}
