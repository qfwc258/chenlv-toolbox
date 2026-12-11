package com.wb.mdgw

import android.graphics.Bitmap
import android.graphics.Color

/**
 * 相册 / 扫描导入的签名处理：把白底照片转成透明背景笔迹 PNG。
 *
 * 白色纸张上的黑色（或蓝/红）签名直接贴到 PDF 会遮住正文，必须先把「接近白色」的
 * 背景抠成透明。核心是纯函数 [inkArgb]，可单测；[fromBitmap] 只做逐像素搬运与裁剪。
 */
object SignatureImport {

    /**
     * 把一个来自白底的 RGB 像素转成「墨迹 ARGB」：
     * 背景越白 → alpha 越小；纯黑 → 完全不透明。彩色签名按通道还原，不会整体变灰。
     *
     * 采用覆盖模型 observed = ink*α + 255*(1-α)，取最暗通道求 α，
     * 再由 α 反解各通道的墨色，因此抗锯齿的浅灰边缘也能自然过渡。
     */
    fun inkArgb(r: Int, g: Int, b: Int, threshold: Int = 24): Int {
        val minC = minOf(r, g, b).coerceIn(0, 255)
        val a = 255 - minC
        if (a <= threshold) return Color.TRANSPARENT
        fun channel(c: Int): Int = ((c - minC) * 255 / a).coerceIn(0, 255)
        return (a shl 24) or (channel(r) shl 16) or (channel(g) shl 8) or channel(b)
    }

    /**
     * 白底图 → 透明笔迹图并裁紧包围盒。
     * 已经是透明背景的 PNG（alpha<250）保持原样，避免二次处理把半透明边缘抠没。
     * 全白 / 无笔迹时返回 null。
     */
    fun fromBitmap(src: Bitmap, threshold: Int = 24): Bitmap? {
        if (src.width <= 0 || src.height <= 0) return null
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        var hasTransparent = false
        for (p in pixels) {
            if ((p ushr 24) and 0xFF < 250) { hasTransparent = true; break }
        }
        val out: Bitmap
        if (hasTransparent) {
            out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            out.setPixels(pixels, 0, w, 0, 0, w, h)
        } else {
            out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val converted = IntArray(w * h)
            for (i in pixels.indices) {
                converted[i] = inkArgb(
                    (pixels[i] shr 16) and 0xFF,
                    (pixels[i] shr 8) and 0xFF,
                    pixels[i] and 0xFF,
                    threshold
                )
            }
            out.setPixels(converted, 0, w, 0, 0, w, h)
        }
        return SignatureBitmap.trim(out)
    }
}
