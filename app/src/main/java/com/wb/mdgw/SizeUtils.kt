package com.wb.mdgw

/**
 * 尺寸换算工具：厘米(cm) ↔ PDF 磅(pt)。
 *
 * 换算基准：1 英寸 = 2.54 厘米 = 72 磅(pt)，这是 PDF 与排版领域的通用约定。
 * 所有印章尺寸最终都换算成 pt，才能在 iText/PDFBox 中以页面左下角为原点精确绘制。
 */
object SizeUtils {
    private const val PT_PER_INCH = 72f
    private const val CM_PER_INCH = 2.54f

    /** 厘米 → PDF 磅 */
    fun cmToPt(cm: Float): Float = cm / CM_PER_INCH * PT_PER_INCH

    /** PDF 磅 → 厘米 */
    fun ptToCm(pt: Float): Float = pt * CM_PER_INCH / PT_PER_INCH

    // ===== 预设印章规格（圆/方直径或边长，单位：厘米）=====
    const val COMPANY_SEAL_CM = 4.0f      // 公章（圆形，默认）
    const val FINANCE_SEAL_CM = 3.8f      // 财务章（圆形）
    const val PERSON_SEAL_CM = 1.6f       // 法人章（方形）

    /** 预设规格附带的中文标签与厘米值，供 UI 单选使用 */
    enum class Preset(val label: String, val cm: Float) {
        COMPANY("公章", COMPANY_SEAL_CM),
        FINANCE("财务章", FINANCE_SEAL_CM),
        PERSON("法人章", PERSON_SEAL_CM)
    }

    /** 公章尺寸（pt），圆形/方形统一用同一边长，避免椭圆 */
    val companyPt: Float = cmToPt(COMPANY_SEAL_CM)
    val financePt: Float = cmToPt(FINANCE_SEAL_CM)
    val personPt: Float = cmToPt(PERSON_SEAL_CM)

    /** 拖拽/缩放时允许的最小、最大边长（pt），防止印章过小或过大 */
    val MIN_SEAL_PT: Float = cmToPt(1.0f)
    val MAX_SEAL_PT: Float = cmToPt(6.0f)

    // ===== 手写签名宽度预设（签名是长方形，按宽度设定，高度按图片比例自动算）=====
    /** 签名默认宽度（cm）：新建签名时滑杆默认停在此值 */
    const val SIGN_DEFAULT_CM = 2.5f
    const val SIGN_SMALL_CM = 3.0f
    const val SIGN_MEDIUM_CM = 4.5f
    const val SIGN_LARGE_CM = 6.0f

    enum class SignaturePreset(val label: String, val cm: Float) {
        SMALL("小", SIGN_SMALL_CM),
        MEDIUM("中", SIGN_MEDIUM_CM),
        LARGE("大", SIGN_LARGE_CM)
    }

    /** 签名宽度范围（pt）：比印章宽，长条签名才不会缩成一团 */
    val MIN_SIGN_PT: Float = cmToPt(1.5f)
    val MAX_SIGN_PT: Float = cmToPt(12.0f)
}
