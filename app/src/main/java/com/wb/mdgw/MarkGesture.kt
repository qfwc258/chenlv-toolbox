package com.wb.mdgw

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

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
     * 【修复】手柄视觉位置会随标记旋转（整个标记框 rotate），命中判定必须同步旋转，
     * 否则旋转后点手柄会落空。旧版永远按正交三个角点算，旋转后完全错位。
     *
     * @param rotation 标记当前旋转角（度）；缺省 0 保持旧调用/单测兼容
     * @param allowScale 是否启用缩放手柄（手写签名 false：无缩放手柄，点该处按拖动处理）
     * @param allowRotate 是否启用旋转手柄（手写签名 false：无旋转手柄，已取消旋转能力）
     * @return 命中的手柄模式；都不在半径内返回 null
     */
    fun hitHandle(
        px: Float, py: Float,
        cx: Float, cy: Float,          // 标记屏幕中心
        halfW: Float, halfH: Float,    // 标记屏幕半宽/半高
        radius: Float,                 // 手柄命中半径（屏幕 px）
        rotation: Float = 0f,
        allowScale: Boolean = true,
        allowRotate: Boolean = true
    ): MarkGestureMode? {
        val rad = Math.toRadians((rotation % 360f).toDouble())
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        // 把未旋转的角点向量绕中心旋转到屏幕位置
        fun corner(dx: Float, dy: Float): FPoint =
            FPoint(cx + dx * c - dy * s, cy + dx * s + dy * c)
        // 删除手柄（左上）始终有效；缩放/旋转手柄按来源开关。
        // 用候选列表取最近，天然避免小标记上多手柄命中区重叠时误判。
        data class Cand(val d: Float, val mode: MarkGestureMode)
        val del = corner(-halfW, -halfH)
        val cands = mutableListOf(Cand(dist(px, py, del.x, del.y), MarkGestureMode.DELETE))
        if (allowScale) {
            val sca = corner(halfW, -halfH)
            cands += Cand(dist(px, py, sca.x, sca.y), MarkGestureMode.SCALE)
        }
        if (allowRotate) {
            val rot = corner(halfW, halfH)
            cands += Cand(dist(px, py, rot.x, rot.y), MarkGestureMode.ROTATE)
        }
        val best = cands.minByOrNull { it.d } ?: return null
        if (best.d > radius) return null
        return best.mode
    }

    /**
     * 把标记中心钳制在页面范围内，保证标记至少保留 minVisible 比例可见，
     * 防止签名被拖到页面外找不回来。
     *
     * @param center   当前中心（文档坐标）
     * @param halfSize 该方向的半尺寸（文档坐标）
     * @param viewSize 预览在该方向的尺寸（文档坐标）
     * @param minVisible 允许移出后至少保留的可见比例（0~1）
     */
    fun clampMarkCenter(
        center: Float,
        halfSize: Float,
        viewSize: Float,
        minVisible: Float = 0.25f
    ): Float {
        if (viewSize <= 0f) return center
        val k = 1f - minVisible.coerceIn(0f, 1f)
        val low = -k * halfSize
        val high = viewSize + k * halfSize
        return center.coerceIn(low, high)
    }

    /**
     * 多标记级联错开：第 index 个标记在基准位置 (baseX,baseY) 上按 (dx,dy) 阶梯偏移，
     * 并在 countPerRow 个后换行，避免连续添加签名全部叠在同一点。
     */
    fun cascadedPosition(
        index: Int,
        baseX: Float, baseY: Float,
        dx: Float, dy: Float,
        countPerRow: Int = 4
    ): Pair<Float, Float> {
        val n = index.coerceAtLeast(0)
        val col = n % countPerRow.coerceAtLeast(1)
        val row = n / countPerRow.coerceAtLeast(1)
        return (baseX + col * dx) to (baseY + row * dy)
    }

    /** 缩放：按手指到中心的距离比计算新宽度，并以中心为锚点（中心坐标不变） */
    fun scaledWidth(startWidth: Float, startDist: Float, curDist: Float, min: Float, max: Float): Float {
        if (startDist <= 0.001f) return startWidth.coerceIn(min, max)
        return (startWidth * (curDist / startDist)).coerceIn(min, max)
    }

    /**
     * 双指捏合缩放：按「当前跨度 / 起始跨度」算宽度。
     * 与单指 scaledWidth 分开：双指抬起一指后绝不能再用单指距离比重算，
     * 否则会以放大前的 startWidth 为基准，把已放大的签名瞬间缩回原尺寸。
     */
    fun pinchWidth(startWidth: Float, startSpan: Float, span: Float, min: Float, max: Float): Float {
        if (startSpan <= 0.001f) return startWidth.coerceIn(min, max)
        return (startWidth * (span / startSpan)).coerceIn(min, max)
    }

    /**
     * 双指捏合是否应结束：SCALE 由双指进入，且手指数从 >=2 降到 <2（抬起一指）。
     * 满足时必须切回 DRAG 并 rebase 质心，否则剩余手指会被当成单指缩放，签名跳回原尺寸且拖不动。
     */
    fun shouldExitPinchScale(
        mode: MarkGestureMode, scaleByPinch: Boolean, prevCount: Int, curCount: Int
    ): Boolean = mode == MarkGestureMode.SCALE && scaleByPinch && prevCount >= 2 && curCount < 2

    /**
     * 把中心钳制在页面内；当标记比页面还大（low>high）时固定在页面中心，
     * 避免 coerceIn(low,high) 在 low>high 时抛 IllegalArgumentException。
     */
    fun clampCenterInView(center: Float, half: Float, view: Float): Float {
        val low = half
        val high = view - half
        return if (low > high) view / 2f else center.coerceIn(low, high)
    }

    /** 旋转：起始旋转 + 角度差，结果规整到 [0,360) */
    fun rotated(startRotation: Float, startAngle: Float, curAngle: Float): Float {
        val r = startRotation + normalizeDelta(curAngle - startAngle)
        return ((r % 360f) + 360f) % 360f
    }
}
