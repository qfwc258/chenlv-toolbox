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
 *
 * 笔锋：[SignatureVector.Pt.w] 是每点宽度系数，渲染时按相邻两点的 w 均值
 * 绘制每一小段，实现「快慢变化、起收笔收细」的手写质感；w 全为 1 时退化为等宽。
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
            val baseW = vector.strokeWidthPx(s, targetWidthPx, multiplier)
            val brush = s.points.any { it.w < 0.99f || it.w > 1.01f }
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                color = s.colorArgb
                strokeWidth = baseW
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            if (brush) drawBrushStroke(cv, s.points, targetWidthPx.toFloat(), h.toFloat(), baseW, paint)
            else cv.drawPath(smoothPath(s.points, targetWidthPx.toFloat(), h.toFloat()), paint)
        }
        return bmp
    }

    /**
     * 笔锋绘制：逐段绘制，段宽 = 基础宽 × 相邻两点 w 的均值。
     * 段与段之间用圆头衔接，避免折线感；点数越多越平滑（手写采样点本身足够密）。
     */
    private fun drawBrushStroke(
        cv: Canvas,
        points: List<SignatureVector.Pt>,
        w: Float,
        h: Float,
        baseWidth: Float,
        paint: Paint
    ) {
        if (points.size < 2) return
        val path = Path()
        var prev = points[0]
        path.moveTo(prev.x * w, prev.y * h)
        for (i in 1 until points.size) {
            val cur = points[i]
            // 二次贝塞尔平滑到中点，保持与等宽模式一致的圆润度
            val midX = (prev.x + cur.x) / 2f * w
            val midY = (prev.y + cur.y) / 2f * h
            path.quadTo(prev.x * w, prev.y * h, midX, midY)
            paint.strokeWidth = (baseWidth * (prev.w + cur.w) / 2f).coerceAtLeast(0.6f)
            cv.drawPath(path, paint)
            path.reset()
            path.moveTo(midX, midY)
            prev = cur
        }
        // 收尾一段
        paint.strokeWidth = (baseWidth * prev.w).coerceAtLeast(0.6f)
        path.lineTo(prev.x * w, prev.y * h)
        cv.drawPath(path, paint)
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
