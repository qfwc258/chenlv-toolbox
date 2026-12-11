package com.wb.mdgw

/**
 * 矢量签名：把触摸笔画归一化到 [0,1]，导出/预览时按目标宽度重绘。
 *
 * 关键点：笔宽保存为「相对宽度」（笔宽 ÷ 源包围盒宽），渲染时
 *   实际笔宽 = 相对宽度 × 目标宽度 × 粗细倍率
 * 因此笔迹粗细与「当初写多大」无关，且倍率可直接放大笔迹——解决
 * 「签名写得越宽、导出到 PDF 笔迹越细」的问题。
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

    data class Pt(val x: Float, val y: Float) // 归一化坐标 0..1

    /** 目标像素宽下某笔的绘制宽度（px），含倍率与上下限 */
    fun strokeWidthPx(stroke: Stroke, targetWidthPx: Int, multiplier: Float): Float {
        val raw = stroke.widthRatio * targetWidthPx * multiplier
        return raw.coerceIn(0.75f, targetWidthPx.toFloat())
    }

    fun targetHeightPx(targetWidthPx: Int): Int =
        (targetWidthPx / aspect.coerceAtLeast(0.01f)).toInt().coerceAtLeast(1)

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
                val pts = s.points.map { (x, y) ->
                    Pt(
                        ((x - bounds.left) / bw).coerceIn(0f, 1f),
                        ((y - bounds.top) / bh).coerceIn(0f, 1f)
                    )
                }
                Stroke(s.colorArgb, (s.widthPx / bw).coerceIn(0.001f, 1f), pts)
            }
            return if (strokes.isEmpty()) null else SignatureVector(bw / bh, strokes)
        }

        /** 紧凑文本序列化：SV1|aspect|color;width;x,y;x,y|... 无第三方依赖 */
        fun serialize(v: SignatureVector): String {
            val sb = StringBuilder(TAG).append('|').append(v.aspect)
            v.strokes.forEach { s ->
                sb.append('|').append(s.colorArgb).append(';').append(s.widthRatio)
                s.points.forEach { p -> sb.append(';').append(p.x).append(',').append(p.y) }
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
                    if (xy.size != 2) return@pt null
                    val x = xy[0].toFloatOrNull() ?: return@pt null
                    val y = xy[1].toFloatOrNull() ?: return@pt null
                    Pt(x, y)
                }
                if (pts.isEmpty()) null else Stroke(color, width, pts)
            }
            if (strokes.isEmpty()) null else SignatureVector(aspect, strokes)
        }.getOrNull()

        data class RawStroke(
            val colorArgb: Int,
            val widthPx: Float,
            val points: List<Pair<Float, Float>>
        )
    }
}
