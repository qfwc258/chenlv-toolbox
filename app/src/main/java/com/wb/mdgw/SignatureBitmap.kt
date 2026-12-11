package com.wb.mdgw

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint

/**
 * 手写签名 Bitmap 处理：把触控笔迹图裁成紧包围盒、按角度旋转后再次裁剪。
 * 几何计算复用 [SignatureGeometry]，这里只做 Android Bitmap 操作。
 */
object SignatureBitmap {

    /** 裁掉透明边并加少量留白；全透明返回 null，表示用户什么都没写。 */
    fun trim(src: Bitmap, padding: Int = 12): Bitmap? {
        val w = src.width
        val h = src.height
        if (w <= 0 || h <= 0) return null
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val b = SignatureGeometry.trimBounds(pixels, w, h, padding = padding) ?: return null
        return Bitmap.createBitmap(src, b.left, b.top, b.width, b.height)
    }

    /**
     * 旋转签名并保留紧包围盒（不是正方形外接图）。
     * 0/90/180/270 度走快速路径；其它角度用 Canvas 旋转。
     */
    fun rotateAndTrim(src: Bitmap, degrees: Float): Bitmap {
        if (src.isRecycled || degrees % 360f == 0f) return src
        val (nw, nh) = SignatureGeometry.rotatedSize(src.width, src.height, degrees)
        if (nw <= 0 || nh <= 0) return src
        val out = Bitmap.createBitmap(nw, nh, Bitmap.Config.ARGB_8888)
        val cv = Canvas(out)
        val cx = nw / 2f
        val cy = nh / 2f
        cv.translate(cx, cy)
        cv.rotate(degrees)
        cv.translate(-src.width / 2f, -src.height / 2f)
        cv.drawBitmap(src, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        return trim(out, padding = 0) ?: out
    }

    /**
     * 按 alpha 把颜色预乘（透明度滑块生效）。PNG 自带 alpha，PDFBox 图形状态 alpha
     * 对位图未必生效，因此这里直接改像素最稳。
     */
    fun withAlpha(src: Bitmap, alpha: Float): Bitmap {
        if (alpha >= 1f) return src
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val cv = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        paint.alpha = (alpha * 255).toInt().coerceIn(0, 255)
        cv.drawBitmap(src, 0f, 0f, paint)
        return out
    }
}
