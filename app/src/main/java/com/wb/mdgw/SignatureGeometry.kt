package com.wb.mdgw

/**
 * 手写签名图片的纯几何工具（无 Android 依赖，可单测）。
 *
 * 手写板输出的是整屏透明 PNG，如果不裁掉四周空白，签名在 PDF 上会缩得很小、
 * 位置也不好调。这里把「裁透明边 / 旋转外接尺寸 / 按比例缩放」抽成纯函数，
 * 方便单测；真正的 Bitmap 操作在 [SignatureBitmap] 里做。
 */
object SignatureGeometry {

    data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width: Int get() = right - left + 1
        val height: Int get() = bottom - top + 1
        val isValid: Boolean get() = right >= left && bottom >= top
    }

    /**
     * 扫描 ARGB 像素，找出 alpha>threshold 的紧包围盒，四周各加 padding 像素。
     * 全透明时返回 null，调用方应据此拒绝保存空白签名。
     */
    fun trimBounds(
        pixels: IntArray,
        width: Int,
        height: Int,
        threshold: Int = 8,
        padding: Int = 12
    ): Bounds? {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return null
        var l = width
        var t = height
        var r = -1
        var b = -1
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                if ((pixels[row + x] ushr 24) and 0xFF <= threshold) continue
                if (x < l) l = x
                if (x > r) r = x
                if (y < t) t = y
                if (y > b) b = y
            }
        }
        if (r < 0) return null
        return Bounds(
            (l - padding).coerceAtLeast(0),
            (t - padding).coerceAtLeast(0),
            (r + padding).coerceAtMost(width - 1),
            (b + padding).coerceAtMost(height - 1)
        )
    }

    /** 旋转后的紧外接矩形尺寸（不会像正方形外接图那样产生大片透明留白）。 */
    fun rotatedSize(width: Int, height: Int, degrees: Float): Pair<Int, Int> {
        val rad = Math.toRadians((degrees % 360f).toDouble())
        var c = kotlin.math.abs(kotlin.math.cos(rad))
        var s = kotlin.math.abs(kotlin.math.sin(rad))
        // 90/270 度时浮点余弦约为 6e-17，ceil 会把 4.000000000000001 算成 5
        if (c < 1e-6) c = 0.0
        if (s < 1e-6) s = 0.0
        return (kotlin.math.ceil(width * c + height * s).toInt() to
            kotlin.math.ceil(width * s + height * c).toInt())
    }

    /** 按目标宽度（pt）与图片宽高比，算出绘制到 PDF 的宽高（pt）。 */
    fun scaledSize(srcWidth: Int, srcHeight: Int, targetWidthPt: Float): Pair<Float, Float> {
        if (srcWidth <= 0 || srcHeight <= 0) return targetWidthPt to targetWidthPt
        return targetWidthPt to (targetWidthPt * srcHeight.toFloat() / srcWidth.toFloat())
    }
}
