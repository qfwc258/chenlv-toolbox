package com.wb.mdgw

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.PI
import kotlin.math.atan2

/**
 * 矢量签名重绘引擎：按目标像素宽 + 粗细倍率把 [SignatureVector] 渲染成透明 PNG。
 *
 * 手写板与 PDF 导出共用同一套渲染，做到所见即所得；笔宽随目标宽度线性缩放，
 * 再乘以倍率，因此签名写多宽都不影响最终笔迹粗细。
 */
object SignatureRender {

    /** 渲染分辨率倍率：目标 pt 再放大若干倍光栅化，边缘更平滑 */
    const val RASTER_SCALE = 3f

    /**
     * 把矢量签名渲染成透明位图。
     * @param targetWidthPx 目标像素宽度（>0）
     * @param multiplier 粗细倍率（<1 变细，>1 变粗）
     */
    fun render(vector: SignatureVector, targetWidthPx: Int, multiplier: Float): Bitmap? {
        if (targetWidthPx <= 0 || vector.strokes.isEmpty()) return null
        val h = vector.targetHeightPx(targetWidthPx)
        val bmp = Bitmap.createBitmap(targetWidthPx, h, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        vector.strokes.forEach { s ->
            val path = smoothPath(s.points, targetWidthPx.toFloat(), h.toFloat())
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                color = s.colorArgb
                strokeWidth = vector.strokeWidthPx(s, targetWidthPx, multiplier)
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            cv.drawPath(path, paint)
        }
        return bmp
    }

    /** 用二次贝塞尔平滑点集，避免折线感（与手写板显示一致） */
    private fun smoothPath(points: List<SignatureVector.Pt>, w: Float, h: Float): Path {
        val path = Path()
        if (points.isEmpty()) return path
        path.moveTo(points[0].x * w, points[0].y * h)
        for (i in 1 until points.size - 1) {
            val cur = points[i]
            val next = points[i + 1]
            val midX = (cur.x + next.x) / 2f * w
            val midY = (cur.y + next.y) / 2f * h
            path.quadTo(cur.x * w, cur.y * h, midX, midY)
        }
        val last = points.last()
        path.lineTo(last.x * w, last.y * h)
        return path
    }

    /** 旧 PNG 签名兜底：按目标宽度等比缩放（不支持倍率） */
    fun scaleLegacy(src: Bitmap, targetWidthPx: Int): Bitmap? {
        if (targetWidthPx <= 0 || src.width <= 0) return null
        val h = (targetWidthPx.toFloat() * src.height / src.width).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, targetWidthPx, h, true)
    }

    /** 旋转角度（弧度→度），供旋转手柄计算 */
    fun angleDeg(centerX: Float, centerY: Float, x: Float, y: Float): Float =
        (atan2(y - centerY, x - centerX) * 180f / PI).toFloat()
}
