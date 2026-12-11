package com.wb.mdgw

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * 标记交互的纯几何逻辑（无 Android / Compose 依赖，便于单测）。
 *
 * 背景：此前把「手势层」与「旋转/缩放手柄」分成多个 pointerInput，
 * Compose 的事件按「下层先、上层后」分发，下层手势层总是先 consume 掉 down，
 * 导致上层手柄的 detectDragGestures 永远拿不到按下事件 —— 这就是签名
 * 移动/缩放/旋转长期不跟手、时灵时不灵的根因。
 *
 * 彻底修复：全场只保留一个手势处理器，由本对象判定按下点落在哪个交互目标上；
 * 手柄只负责绘制，不再各自监听事件。
 */

/** 一次按下所对应的交互模式 */
enum class MarkGestureMode {
    PAGE,    // 空白处：平移/缩放 PDF 页面
    DRAG,    // 标记体：拖动
    SCALE,   // 右上手柄：缩放
    ROTATE,  // 右下手柄：旋转
    DELETE   // 左上手柄：删除
}

/** 轻量二维点，避免单测依赖 Compose 的 Offset */
data class FPoint(val x: Float, val y: Float)

object MarkGesture {

    /** 文档坐标 → 预览框屏幕坐标（graphicsLayer 以中心缩放 + 平移） */
    fun docToScreen(
        docX: Float, docY: Float,
        vw: Float, vh: Float, scale: Float, offX: Float, offY: Float
    ): FPoint = FPoint(
        (docX - vw / 2f) * scale + vw / 2f + offX,
        (docY - vh / 2f) * scale + vh / 2f + offY
    )

    /** 预览框屏幕坐标 → 文档坐标（docToScreen 的逆） */
    fun screenToDoc(
        sx: Float, sy: Float,
        vw: Float, vh: Float, scale: Float, offX: Float, offY: Float
    ): FPoint = FPoint(
        (sx - vw / 2f - offX) / scale + vw / 2f,
        (sy - vh / 2f - offY) / scale + vh / 2f
    )

    /** 点到点距离 */
    fun dist(ax: Float, ay: Float, bx: Float, by: Float): Float =
        hypot(ax - bx, ay - by)

    /** 以 (cx,cy) 为轴，点 (px,py) 的极角（度）。与 SignatureRender.angleDeg 同语义。 */
    fun angleDeg(cx: Float, cy: Float, px: Float, py: Float): Float =
        Math.toDegrees(atan2(py - cy, px - cx).toDouble()).toFloat()

    /** 把角度差规整到 (-180, 180]，处理跨 ±180° 的跳变 */
    fun normalizeDelta(delta: Float): Float {
        var d = delta
        while (d > 180f) d -= 360f
        while (d <= -180f) d += 360f
        return d
    }

    /**
     * 判定按下点是否落在选中标记的三个手柄之一。
     *
     * 手柄位置（屏幕坐标）：左上=删除、右上=缩放、右下=旋转。
     * 取「最近且不超过半径」的手柄，天然避免小标记上三个手柄命中区重叠时误判。
     *
     * @return 命中的手柄模式；都不在半径内返回 null
     */
    fun hitHandle(
        px: Float, py: Float,
        cx: Float, cy: Float,          // 标记屏幕中心
        halfW: Float, halfH: Float,    // 标记屏幕半宽/半高
        radius: Float                  // 手柄命中半径（屏幕 px）
    ): MarkGestureMode? {
        val dDelete = dist(px, py, cx - halfW, cy - halfH) // 左上
        val dScale = dist(px, py, cx + halfW, cy - halfH)  // 右上
        val dRotate = dist(px, py, cx + halfW, cy + halfH) // 右下
        val best = minOf(dDelete, dScale, dRotate)
        if (best > radius) return null
        return when (best) {
            dDelete -> MarkGestureMode.DELETE
            dScale -> MarkGestureMode.SCALE
            else -> MarkGestureMode.ROTATE
        }
    }

    /** 缩放：按手指到中心的距离比计算新宽度，并以中心为锚点（中心坐标不变） */
    fun scaledWidth(startWidth: Float, startDist: Float, curDist: Float, min: Float, max: Float): Float {
        if (startDist <= 0.001f) return startWidth.coerceIn(min, max)
        return (startWidth * (curDist / startDist)).coerceIn(min, max)
    }

    /** 旋转：起始旋转 + 角度差，结果规整到 [0,360) */
    fun rotated(startRotation: Float, startAngle: Float, curAngle: Float): Float {
        val r = startRotation + normalizeDelta(curAngle - startAngle)
        return ((r % 360f) + 360f) % 360f
    }
}
