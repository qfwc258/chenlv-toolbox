package com.wb.mdgw

/**
 * 矢量签名：把触摸笔画归一化到 [0,1]，导出/预览时按目标宽度重绘。
 *
 * 关键点：
 *  - 笔宽保存为「相对宽度」（笔宽 ÷ 源包围盒宽），渲染时
 *      实际笔宽 = 相对宽度 × 目标宽度 × 粗细倍率
 *    因此笔迹粗细与「当初写多大」无关。
 *  - 每个采样点带一个 [Pt.w] 笔锋系数（0.15~1.0）：模拟书写快慢带来的
 *    粗细变化，起笔收笔收细更像手写。关闭笔锋时所有点为 1.0（等宽）。
 *  - 序列化保持 SV1 tag：旧签名点只有 x,y，反序列化时 w 缺省 1.0，
 *    完全向后兼容。
 *
 * 纯 Kotlin，无 Android 依赖，可单测。
 */
data class SignatureVector(
    val aspect: Float,          // 紧包围盒 宽/高
    val strokes: List<Stroke>
) {
    data class Stroke(
        val colorArgb: Int,
        val widthRatio: Float,  // 笔宽 / 源紧包围盒宽（0~1）
        val points: List<Pt>
    )

    /** 归一化采样点；w = 笔锋宽度系数（1.0 为满宽，越小越细） */
    data class Pt(val x: Float, val y: Float, val w: Float = 1f)

    /** 目标像素宽下某笔的「基础绘制宽度」（px），含倍率与上下限；再乘各点 w 得到实际宽度 */
    fun strokeWidthPx(stroke: Stroke, targetWidthPx: Int, multiplier: Float): Float {
        val raw = stroke.widthRatio * targetWidthPx * multiplier
        return raw.coerceIn(0.75f, targetWidthPx.toFloat())
    }

    fun targetHeightPx(targetWidthPx: Int): Int =
        (targetWidthPx / aspect.coerceAtLeast(0.01f)).toInt().coerceAtLeast(1)

    /** 是否带笔锋（任一点 w≠1） */
    val hasBrush: Boolean get() = strokes.any { s -> s.points.any { it.w < 0.99f || it.w > 1.01f } }

    companion object {
        private const val TAG = "SV1"

        /** 由原始笔画（画布像素坐标）+ 紧包围盒 归一化构造 */
        fun fromStrokes(
            raw: List<RawStroke>,
            bounds: SignatureGeometry.Bounds
        ): SignatureVector? {
            val bw = bounds.width.toFloat().coerceAtLeast(1f)
            val bh = bounds.height.toFloat().coerceAtLeast(1f)
            val strokes = raw.mapNotNull { s ->
                if (s.points.size < 2) return@mapNotNull null
                val pts = s.points.mapIndexed { i, (x, y) ->
                    val wv = if (i < s.widths.size) s.widths[i] else 1f
                    Pt(
                        ((x - bounds.left) / bw).coerceIn(0f, 1f),
                        ((y - bounds.top) / bh).coerceIn(0f, 1f),
                        wv.coerceIn(0.15f, 1f)
                    )
                }
                Stroke(s.colorArgb, (s.widthPx / bw).coerceIn(0.001f, 1f), pts)
            }
            return if (strokes.isEmpty()) null else SignatureVector(bw / bh, strokes)
        }

        /**
         * 紧凑文本序列化：SV1|aspect|color;width;x,y,w;x,y,w|...
         * w 恒写出（固定 3 段），旧版本读取时会忽略多余的 w。
         */
        fun serialize(v: SignatureVector): String {
            val sb = StringBuilder(TAG).append('|').append(v.aspect)
            v.strokes.forEach { s ->
                sb.append('|').append(s.colorArgb).append(';').append(s.widthRatio)
                s.points.forEach { p ->
                    sb.append(';').append(p.x).append(',').append(p.y).append(',').append(p.w)
                }
            }
            return sb.toString()
        }

        fun deserialize(text: String): SignatureVector? = runCatching {
            val parts = text.trim().split('|')
            if (parts.size < 2 || parts[0] != TAG) return null
            val aspect = parts[1].toFloatOrNull() ?: return null
            val strokes = parts.drop(2).mapNotNull { seg ->
                val f = seg.split(';')
                if (f.size < 3) return@mapNotNull null
                val color = f[0].toIntOrNull() ?: return@mapNotNull null
                val width = f[1].toFloatOrNull() ?: return@mapNotNull null
                val pts = f.drop(2).mapNotNull pt@{ pt ->
                    val xy = pt.split(',')
                    if (xy.size < 2) return@pt null
                    val x = xy[0].toFloatOrNull() ?: return@pt null
                    val y = xy[1].toFloatOrNull() ?: return@pt null
                    // 旧格式无 w，缺省 1.0；新格式读第三个数。
                    val w = if (xy.size >= 3) (xy[2].toFloatOrNull() ?: 1f) else 1f
                    Pt(x, y, w.coerceIn(0.15f, 1f))
                }
                if (pts.isEmpty()) null else Stroke(color, width, pts)
            }
            if (strokes.isEmpty()) null else SignatureVector(aspect, strokes)
        }.getOrNull()

        data class RawStroke(
            val colorArgb: Int,
            val widthPx: Float,
            val points: List<Pair<Float, Float>>,
            val widths: List<Float> = emptyList()  // 笔锋系数，缺省等宽
        )
    }
}
