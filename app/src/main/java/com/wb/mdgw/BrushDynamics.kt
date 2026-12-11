package com.wb.mdgw

import kotlin.math.abs
import kotlin.math.hypot

/**
 * 笔锋动力学：由触摸采样点序列计算每点的宽度系数（0.15~1.0），模拟手写粗细变化。
 * 纯 Kotlin，无 Android 依赖，可单测。
 *
 * 规则：
 *  - 书写越快 → 越细；越慢 → 越粗（速度归一化到 [0,1] 后取反）。
 *  - 起笔、收笔各若干个点做渐细，形成尖锋。
 *  - 强度档：OFF 全 1.0（等宽）；LIGHT/NORMAL/STRONG 变化幅度递增。
 */
object BrushDynamics {

    enum class Strength(val label: String, val amount: Float) {
        OFF("关", 0f),
        LIGHT("弱", 0.35f),
        NORMAL("中", 0.6f),
        STRONG("强", 0.85f)
    }

    data class Sample(val x: Float, val y: Float, val timeMs: Long)

    /**
     * 计算每条笔画的宽度系数序列。
     *
     * 参考速度采用「按笔画自适应」策略：默认取该笔平滑速度的 70 分位数作为最快档，
     * 这样无论用户写得快还是慢，笔画内部都能产生明显的粗细对比。固定阈值会让
     * 手机上常见的慢速书写（约 0.1~0.6 px/ms）几乎算不出笔锋，表现为「写完不变细」。
     *
     * @param samples 采样点（含时间戳）
     * @param strength 笔锋强度
     * @param refSpeed 参考速度（px/ms）；传 null 表示按笔画自适应，显式传值供单测/特殊场景
     */
    fun widths(samples: List<Sample>, strength: Strength, refSpeed: Float? = null): List<Float> {
        if (samples.isEmpty()) return emptyList()
        if (strength == Strength.OFF || samples.size < 3) return List(samples.size) { 1f }

        val n = samples.size
        val speeds = FloatArray(n)
        // 用相邻 3 点的中心差分估速，单次采样抖动更小
        for (i in 0 until n) {
            val a = samples[maxOf(0, i - 1)]
            val b = samples[minOf(n - 1, i + 1)]
            val dt = (b.timeMs - a.timeMs).coerceAtLeast(1L)
            val dist = hypot(b.x - a.x, b.y - a.y)
            speeds[i] = dist / dt
        }
        // 轻度平滑，避免逐点跳变
        val smooth = FloatArray(n)
        for (i in 0 until n) {
            val l = speeds[maxOf(0, i - 1)]
            val c = speeds[i]
            val r = speeds[minOf(n - 1, i + 1)]
            smooth[i] = (l + 2f * c + r) / 4f
        }

        // 自适应参考速度：70 分位数，避免个别极快噪点把阈值拉高导致全笔等粗
        val reference = refSpeed ?: run {
            val sorted = smooth.sorted()
            val idx = (sorted.size * 0.7).toInt().coerceIn(0, sorted.size - 1)
            maxOf(0.08f, sorted[idx])
        }

        val amount = strength.amount
        val tipCount = when (strength) {
            Strength.LIGHT -> 1
            Strength.NORMAL -> 2
            Strength.STRONG -> 3
            Strength.OFF -> 0
        }
        return (0 until n).map { i ->
            // 速度越慢越粗：ref 速度处系数 = 1-amount，静止 = 1.0
            val norm = (smooth[i] / reference.coerceAtLeast(0.01f)).coerceIn(0f, 1f)
            var w = 1f - amount * norm
            // 起笔/收笔渐细，形成尖锋
            val edge = minOf(i, n - 1 - i)
            if (edge < tipCount) {
                val f = (edge + 1).toFloat() / (tipCount + 1).toFloat()
                w *= (1f - amount * 0.6f * (1f - f))
            }
            w.coerceIn(0.15f, 1f)
        }
    }

    /** 供 UI 预览：拿一组示意速度算一条预览宽度序列 */
    fun demoWidths(strength: Strength): List<Float> {
        val pts = listOf(
            Sample(0f, 0f, 0), Sample(10f, 0f, 20), Sample(20f, 0f, 28),
            Sample(30f, 0f, 40), Sample(40f, 0f, 60), Sample(50f, 0f, 90),
            Sample(60f, 0f, 130), Sample(70f, 0f, 160), Sample(80f, 0f, 200)
        )
        return widths(pts, strength)
    }

    /** 便于测试：断言序列整体变化幅度 */
    fun spread(ws: List<Float>): Float =
        if (ws.isEmpty()) 0f else abs((ws.maxOrNull() ?: 1f) - (ws.minOrNull() ?: 1f))
}
