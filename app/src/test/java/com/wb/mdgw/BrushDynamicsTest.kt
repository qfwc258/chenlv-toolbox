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
}
