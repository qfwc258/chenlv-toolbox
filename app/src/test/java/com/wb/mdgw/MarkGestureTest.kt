package com.wb.mdgw

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * 标记交互纯几何逻辑单测。
 * 重点保证「单一手势层」判定正确：坐标变换可逆、手柄命中不串、缩放锚定中心、旋转角度规整。
 */
class MarkGestureTest {

    private val eps = 1e-3f
    private val MIN = 40f
    private val MAX = 900f

    @Test
    fun docToScreen_and_back_roundTrip_scale1() {
        val vw = 1000f; val vh = 1414f; val scale = 1f; val ox = 0f; val oy = 0f
        val (x, y) = MarkGesture.docToScreen(300f, 700f, vw, vh, scale, ox, oy)
        val back = MarkGesture.screenToDoc(x, y, vw, vh, scale, ox, oy)
        assertEquals(300f, back.x, eps)
        assertEquals(700f, back.y, eps)
    }

    @Test
    fun docToScreen_and_back_roundTrip_zoomedPanned() {
        val vw = 1000f; val vh = 1414f; val scale = 2.3f; val ox = 120f; val oy = -80f
        val (x, y) = MarkGesture.docToScreen(250f, 900f, vw, vh, scale, ox, oy)
        val back = MarkGesture.screenToDoc(x, y, vw, vh, scale, ox, oy)
        assertEquals(250f, back.x, eps)
        assertEquals(900f, back.y, eps)
    }

    @Test
    fun docToScreen_centerIsAnchor() {
        // 文档中心 (vw/2,vh/2) 经任意缩放平移后 = 中心 + 平移
        val vw = 1000f; val vh = 1414f
        val p = MarkGesture.docToScreen(vw / 2f, vh / 2f, vw, vh, 3f, 50f, -30f)
        assertEquals(vw / 2f + 50f, p.x, eps)
        assertEquals(vh / 2f - 30f, p.y, eps)
    }

    @Test
    fun hitHandle_topLeft_isDelete() {
        // 标记屏幕中心 (500,500)，半宽200 半高100 → 左上 (300,400)
        assertEquals(
            MarkGestureMode.DELETE,
            MarkGesture.hitHandle(300f, 400f, 500f, 500f, 200f, 100f, 24f)
        )
    }

    @Test
    fun hitHandle_topRight_isScale() {
        assertEquals(
            MarkGestureMode.SCALE,
            MarkGesture.hitHandle(700f, 400f, 500f, 500f, 200f, 100f, 24f)
        )
    }

    @Test
    fun hitHandle_bottomRight_isRotate() {
        assertEquals(
            MarkGestureMode.ROTATE,
            MarkGesture.hitHandle(700f, 600f, 500f, 500f, 200f, 100f, 24f)
        )
    }

    @Test
    fun hitHandle_outsideRadius_returnsNull() {
        assertNull(MarkGesture.hitHandle(500f, 500f, 500f, 500f, 200f, 100f, 24f))
    }

    @Test
    fun hitHandle_nearestWins_onSmallMark() {
        // 很小的标记：三个手柄命中区重叠，应取最近的那个（右下旋转）
        assertEquals(
            MarkGestureMode.ROTATE,
            MarkGesture.hitHandle(510f, 510f, 500f, 500f, 10f, 10f, 24f)
        )
    }

    @Test
    fun hitHandle_sign_disablesScaleAndRotate() {
        // 【取消签名旋转 + 修复误触发】签名只有左上删除手柄：
        // 右上(缩放)/右下(旋转)位置对签名不再命中手柄 → 返回 null → 落入拖动，不误触发缩放/旋转。
        assertNull(
            MarkGesture.hitHandle(700f, 400f, 500f, 500f, 200f, 100f, 24f,
                allowScale = false, allowRotate = false)
        )
        assertNull(
            MarkGesture.hitHandle(700f, 600f, 500f, 500f, 200f, 100f, 24f,
                allowScale = false, allowRotate = false)
        )
        // 左上删除仍有效
        assertEquals(
            MarkGestureMode.DELETE,
            MarkGesture.hitHandle(300f, 400f, 500f, 500f, 200f, 100f, 24f,
                allowScale = false, allowRotate = false)
        )
    }

    @Test
    fun placedMark_effectiveRotation_signIsZero_sealKeeps() {
        val base = PlacedMark(
            id = "m", source = MarkSource.SIGN, path = "", vector = null, displayName = "s",
            centerX = 0f, centerY = 0f, widthPx = 100f, rotation = 45f
        )
        // 签名恒不旋转；印章保留原角度
        assertEquals(0f, base.effectiveRotation, eps)
        assertEquals(45f, base.copy(source = MarkSource.SEAL).effectiveRotation, eps)
    }

    @Test
    fun scaledWidth_anchorsCenter_andClamps() {
        // 起始宽度200、起始距离100；手指拉到150 → 宽度300
        assertEquals(300f, MarkGesture.scaledWidth(200f, 100f, 150f, 20f, 2000f), eps)
        // 缩到一半 → 100
        assertEquals(100f, MarkGesture.scaledWidth(200f, 100f, 50f, 20f, 2000f), eps)
        // 越界被钳制
        assertEquals(2000f, MarkGesture.scaledWidth(200f, 100f, 5000f, 20f, 2000f), eps)
        assertEquals(20f, MarkGesture.scaledWidth(200f, 100f, 1f, 20f, 2000f), eps)
    }

    @Test
    fun scaledWidth_zeroStartDist_isSafe() {
        assertEquals(200f, MarkGesture.scaledWidth(200f, 0f, 150f, 20f, 2000f), eps)
    }

    @Test
    fun normalizeDelta_cross180() {
        assertEquals(-10f, MarkGesture.normalizeDelta(350f), eps)
        assertEquals(10f, MarkGesture.normalizeDelta(-350f), eps)
        assertEquals(90f, MarkGesture.normalizeDelta(90f), eps)
    }

    @Test
    fun rotated_accumulatesDelta_andClamps() {
        assertEquals(45f, MarkGesture.rotated(30f, 10f, 25f), eps)
        // 跨 0 度：从 350° 到 10° 实际 +20°，起始旋转 100 → 120
        assertEquals(120f, MarkGesture.rotated(100f, 350f, 10f), eps)
        // 结果限制在 [0,360)
        assertEquals(0f, MarkGesture.rotated(350f, 10f, 20f), eps)
    }

    @Test
    fun angleDeg_cardinals() {
        assertEquals(0f, MarkGesture.angleDeg(0f, 0f, 100f, 0f), eps)
        assertEquals(90f, MarkGesture.angleDeg(0f, 0f, 0f, 100f), eps)
        assertEquals(180f, MarkGesture.angleDeg(0f, 0f, -100f, 0f), eps)
        assertEquals(-90f, MarkGesture.angleDeg(0f, 0f, 0f, -100f), eps)
    }

    // ===== 旋转手柄命中：手柄随标记旋转，判定必须用同一角度 =====

    @Test
    fun hitHandle_rotated90_topRightGoesBottomRight() {
        // 中心(500,500) 半宽200半高100，旋转90°（顺时针）：
        // 原右上(700,400)向量(200,-100) → 旋转90°后 (100,200) → 屏幕(600,700)
        assertEquals(
            MarkGestureMode.SCALE,
            MarkGesture.hitHandle(600f, 700f, 500f, 500f, 200f, 100f, 24f, 90f)
        )
    }

    @Test
    fun hitHandle_rotated90_originalSpotMisses() {
        // 旋转90°后，原右上位置(700,400)不再是手柄，应落空
        assertNull(
            MarkGesture.hitHandle(700f, 400f, 500f, 500f, 200f, 100f, 24f, 90f)
        )
    }

    @Test
    fun hitHandle_rotated180_deleteAtBottomRight() {
        // 旋转180°：原左上删除(-200,-100)→(200,100)→(700,600)
        assertEquals(
            MarkGestureMode.DELETE,
            MarkGesture.hitHandle(700f, 600f, 500f, 500f, 200f, 100f, 24f, 180f)
        )
    }

    // ===== 拖动边界：标记不可被拖出页面 =====

    @Test
    fun clampMarkCenter_insidePage_unchanged() {
        assertEquals(500f, MarkGesture.clampMarkCenter(500f, 100f, 1000f), eps)
    }

    @Test
    fun clampMarkCenter_dragLeft_clamped() {
        // 半宽100，minVisible=0.25 → 中心最小 -75，保证标记仍有 25% 可见
        assertEquals(-75f, MarkGesture.clampMarkCenter(-500f, 100f, 1000f), eps)
    }

    @Test
    fun clampMarkCenter_dragRight_clamped() {
        assertEquals(1075f, MarkGesture.clampMarkCenter(2000f, 100f, 1000f), eps)
    }

    @Test
    fun clampMarkCenter_zeroView_safe() {
        assertEquals(123f, MarkGesture.clampMarkCenter(123f, 100f, 0f), eps)
    }

    // ===== 级联位置：连续添加不重叠 =====

    @Test
    fun cascadedPosition_stepsThenWraps() {
        val p0 = MarkGesture.cascadedPosition(0, 100f, 200f, 20f, 30f, 4)
        assertEquals(100f, p0.first, eps); assertEquals(200f, p0.second, eps)
        val p2 = MarkGesture.cascadedPosition(2, 100f, 200f, 20f, 30f, 4)
        assertEquals(140f, p2.first, eps); assertEquals(200f, p2.second, eps)
        // 第4个换行
        val p4 = MarkGesture.cascadedPosition(4, 100f, 200f, 20f, 30f, 4)
        assertEquals(100f, p4.first, eps); assertEquals(230f, p4.second, eps)
    }

    @Test
    fun cascadedPosition_negativeIndex_safe() {
        val p = MarkGesture.cascadedPosition(-3, 100f, 200f, 20f, 30f, 4)
        assertEquals(100f, p.first, eps); assertEquals(200f, p.second, eps)
    }

    // ===== 双指缩放：抬起一指不回缩（本次修复的核心回归测试） =====

    @Test
    fun pinchWidth_scalesBySpanRatio() {
        // 起始跨度 100 → 200（放大 2 倍），宽度从 200 → 400
        assertEquals(400f, MarkGesture.pinchWidth(200f, 100f, 200f, MIN, MAX), eps)
        // 跨度回到 100 → 宽度回到起始宽度（这才是"捏合"该有的可逆行为）
        assertEquals(200f, MarkGesture.pinchWidth(200f, 100f, 100f, MIN, MAX), eps)
    }

    @Test
    fun pinchWidth_clampsWithinBounds() {
        assertEquals(MAX, MarkGesture.pinchWidth(200f, 100f, 10000f, MIN, MAX), eps)
        assertEquals(MIN, MarkGesture.pinchWidth(200f, 100f, 1f, MIN, MAX), eps)
    }

    @Test
    fun pinchWidth_zeroStartSpan_safe() {
        // 首帧起始跨度为 0 时，不应除零、不应跳变，返回起始宽度
        assertEquals(200f, MarkGesture.pinchWidth(200f, 0f, 300f, MIN, MAX), eps)
    }

    @Test
    fun shouldExitPinchScale_twoFingersToSingle_exits() {
        // 核心：双指捏合中（SCALE + pinch）从 2 指降到 1 指 → 必须切回 DRAG
        assertTrue(MarkGesture.shouldExitPinchScale(
            MarkGestureMode.SCALE, scaleByPinch = true, prevCount = 2, curCount = 1))
    }

    @Test
    fun shouldExitPinchScale_singleFingerHandleScale_stays() {
        // 单指拖手柄缩放（非 pinch）时降到 1 指不应误切
        assertFalse(MarkGesture.shouldExitPinchScale(
            MarkGestureMode.SCALE, scaleByPinch = false, prevCount = 1, curCount = 1))
    }

    @Test
    fun shouldExitPinchScale_stillTwoFingers_stays() {
        // 仍是双指 → 保持 SCALE 继续缩放
        assertFalse(MarkGesture.shouldExitPinchScale(
            MarkGestureMode.SCALE, scaleByPinch = true, prevCount = 2, curCount = 2))
    }

    @Test
    fun shouldExitPinchScale_wasNotScale_noExit() {
        assertFalse(MarkGesture.shouldExitPinchScale(
            MarkGestureMode.DRAG, scaleByPinch = true, prevCount = 2, curCount = 1))
    }

    // ===== 边界钳制：标记大于页面不崩溃 =====

    @Test
    fun clampCenterInView_markBiggerThanPage_centers() {
        // half=300, view=200 → low=300 > high=-100，旧 coerceIn 会抛异常，现返回页面中心
        assertEquals(100f, MarkGesture.clampCenterInView(500f, 300f, 200f), eps)
    }

    @Test
    fun clampCenterInView_normal_clamps() {
        assertEquals(50f, MarkGesture.clampCenterInView(-10f, 50f, 500f), eps)
        assertEquals(450f, MarkGesture.clampCenterInView(999f, 50f, 500f), eps)
        assertEquals(200f, MarkGesture.clampCenterInView(200f, 50f, 500f), eps)
    }
}
