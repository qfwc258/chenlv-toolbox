package com.wb.mdgw

/**
 * 已放置到 PDF 预览页上的一个标记（手写签名 或 印章）。
 *
 * 每个标记独立持有：数据源（PNG 路径 + 可选矢量）、在文档中的中心与尺寸、
 * 旋转/透明度/层级/笔迹倍率。多个标记可同时存在、混排，互不干扰。
 *
 * 坐标说明：centerX/centerY/widthPx 均基于「文档像素坐标系」——
 * 即与 [PdfCoordinateUtils] 的 viewWidth/viewHeight 同一套（未经 docScale 视图变换）。
 */
data class PlacedMark(
    val id: String,
    val source: MarkSource,
    val path: String,                    // PNG 兜底/印章路径
    val vector: SignatureVector?,        // 矢量签名（印章为 null）
    val displayName: String,
    var centerX: Float,
    var centerY: Float,
    var widthPx: Float,                  // 宽度（文档像素），高度按 bitmapAspect 推导
    var rotation: Float = 0f,
    var alpha: Float = 0.85f,
    var underText: Boolean = false,
    var strokeMultiplier: Float = 1.8f,  // 笔迹粗细倍率（矢量签名用）
    var applyAllPages: Boolean = false,
    // 【修复】位图宽高比必须放进主构造函数，否则 data class 的 copy() 不会保留它，
    // 滑杆每次 copy 替换标记后 bitmapAspect 退回 1f，签名高度计算错乱、滑杆表现为「无变化」。
    var bitmapAspect: Float = 1f
) {
    /** 位图宽高比（宽/高）。印章为正方形=1；签名按 PNG 比例。 */
    val heightPx: Float get() = if (source == MarkSource.SIGN) widthPx / bitmapAspect.coerceAtLeast(0.05f) else widthPx

    /**
     * 实际生效的旋转角。手写签名不需要旋转（已按用户要求取消旋转能力），
     * 恒定 0；仅印章保留旋转。绘制、命中、导出统一走这里，保证三者一致。
     */
    val effectiveRotation: Float get() = if (source == MarkSource.SIGN) 0f else rotation

    /** 命中测试：文档坐标点是否落在该标记范围内（含少量容差），命中后由手势层操作它 */
    fun hit(docX: Float, docY: Float, tolerance: Float = 12f): Boolean =
        kotlin.math.abs(docX - centerX) <= widthPx / 2f + tolerance &&
            kotlin.math.abs(docY - centerY) <= heightPx / 2f + tolerance

    companion object {
        fun newId(): String = "m_${System.nanoTime()}_${(Math.random() * 1e6).toInt()}"
    }
}

/** 标记来源（从 PdfScreen 提升为共享，供模型与导出使用） */
enum class MarkSource { SEAL, SIGN }

/**
 * 单个标记的 PDF 导出规格（纯数据，无 Android 依赖）。
 */
data class MarkDrawSpec(
    val centerXPt: Float,
    val centerYPt: Float,
    val widthPt: Float,
    val heightPt: Float,
    val alpha: Float,
    val underText: Boolean
)

/**
 * 由标记在文档中的像素几何算出导出用 PDF pt 几何。
 * 纯逻辑，便于单测：像素→pt 用横向比例，纵向高度按宽高比同比例换算。
 */
object MarkExportGeometry {
    fun toSpec(
        centerX: Float,
        centerY: Float,
        widthPx: Float,
        heightPx: Float,
        viewW: Float,
        viewH: Float,
        pdfPtW: Float,
        pdfPtH: Float,
        alpha: Float,
        underText: Boolean
    ): MarkDrawSpec {
        val (cxPt, cyPt) = PdfCoordinateUtils.screenToPdfPointNormalized(
            centerX, centerY, viewW, viewH, pdfPtW, pdfPtH
        )
        val wPt = PdfCoordinateUtils.screenSizeToPdfPt(widthPx, viewW, pdfPtW)
        val hPt = PdfCoordinateUtils.screenSizeToPdfPt(heightPx, viewW, pdfPtW)
        return MarkDrawSpec(cxPt, cyPt, wPt, hPt, alpha, underText)
    }
}
