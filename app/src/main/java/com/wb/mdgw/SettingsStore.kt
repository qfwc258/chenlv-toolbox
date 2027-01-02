package com.wb.mdgw

import android.content.Context
import android.content.SharedPreferences

/**
 * 公文排版设置的本地持久化。
 *
 * 用 SharedPreferences 保存用户在「公文设置」里的选择，
 * 退出 App 后再次打开仍然保留（默认规范：诉讼文书）。
 *
 * 设计要点：
 *  - 规范只存 specName（字符串），读取时按名字在 ALL_PRESETS 中回查，
 *    这样即使以后调整了某套规范的字号/页边距，老用户也能自动获得新参数。
 *  - 找不到对应名字（比如预设被重命名）时回退到默认的「诉讼文书」，不会崩。
 */
object SettingsStore {

    private const val PREF = "gov_doc_settings"

    private const val K_SPEC = "spec_name"
    private const val K_SMART_QUOTES = "smart_quotes"
    private const val K_PAGE_NUMBER = "page_number"
    private const val K_TITLE_FONT = "title_font"
    private const val K_SIGN_RIGHT_CHARS = "sign_right_chars"
    /** 当前生效的自定义排版方案 id（空表示使用内置规范） */
    private const val K_CURRENT_FORMAT_ID = "current_format_id"
    private const val K_DARK_MODE = "dark_mode"
    private const val K_PPTX_TONE = "pptx_tone"
    private const val K_PPTX_AUTO_PAGINATE = "pptx_auto_paginate"
    private const val K_DOCGEN_TEMPLATE_DIR = "docgen_template_dir"
    private const val K_DOCGEN_SELECTED_TYPES = "docgen_selected_types"
    private const val K_DOCGEN_CASE_TYPE = "docgen_case_type"
    /** Word 编辑器界面偏好：字号、顶栏/底栏折叠状态 */
    private const val K_WORD_FONT_SIZE = "word_font_size"
    private const val K_WORD_TOP_EXPANDED = "word_top_expanded"
    private const val K_WORD_BOTTOM_EXPANDED = "word_bottom_expanded"
    private const val K_WORD_PREVIEW_FIT = "word_preview_fit"
    private const val K_WORD_PREVIEW_FULLSCREEN = "word_preview_fullscreen"
    /** 合并后的「类型」单选 code（旧的两个 key 保留，供一次性迁移读取） */
    private const val K_DOCGEN_SELECTED_TYPE = "docgen_selected_type"
    /** 律师个人执业档案：要素式文书一键带入代理信息 */
    private const val K_LAWYER_NAME = "lawyer_name"
    private const val K_LAWYER_FIRM = "lawyer_firm_name"
    private const val K_LAWYER_LICENSE = "lawyer_license_no"
    private const val K_LAWYER_PHONE = "lawyer_phone"
    private const val K_LAWYER_ADDRESS = "lawyer_address"
    private const val K_LAWYER_EMAIL = "lawyer_email"
    /** 全局默认输出目录（绝对路径，空表示系统「下载/陈律文档」） */
    private const val K_OUTPUT_DIR = "output_dir"
    /** PDF 拆分命名偏好：统一前缀、中文序号、统一后缀 */
    private const val K_PDF_SPLIT_PREFIX = "pdf_split_prefix"
    private const val K_PDF_SPLIT_CN_NUM = "pdf_split_cn_num"
    private const val K_PDF_SPLIT_SUFFIX = "pdf_split_suffix"

    /** 生成文书：默认模板目录（与 PC 端 mb/ 对齐，可在 App 内修改） */
    const val DOCGEN_DEFAULT_TEMPLATE_DIR = "/sdcard/pylaw/mb"

    /** 默认规范：诉讼文书 */
    val DEFAULT_SPEC: GovDocSpec get() = GovDocSpec.COURT_DOC

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    /** 已保存的公文排版规范；无记录时为「诉讼文书」 */
    fun spec(ctx: Context): GovDocSpec {
        val name = prefs(ctx).getString(K_SPEC, null) ?: return DEFAULT_SPEC
        return GovDocSpec.byName(name)
    }

    fun saveSpec(ctx: Context, spec: GovDocSpec) {
        prefs(ctx).edit().putString(K_SPEC, spec.specName).apply()
    }

    /** 当前生效的自定义排版方案 id；空表示使用内置规范 */
    fun currentFormatId(ctx: Context): String = prefs(ctx).getString(K_CURRENT_FORMAT_ID, "").orEmpty()

    fun saveCurrentFormatId(ctx: Context, id: String) {
        prefs(ctx).edit().putString(K_CURRENT_FORMAT_ID, id).apply()
    }

    /** 中文直引号转弯引号 */
    fun smartQuotes(ctx: Context): Boolean =
        prefs(ctx).getBoolean(K_SMART_QUOTES, DEFAULT_SPEC.smartQuotes)

    fun saveSmartQuotes(ctx: Context, v: Boolean) {
        prefs(ctx).edit().putBoolean(K_SMART_QUOTES, v).apply()
    }

    /** 是否添加页码 */
    fun pageNumber(ctx: Context): Boolean =
        prefs(ctx).getBoolean(K_PAGE_NUMBER, DEFAULT_SPEC.pageNumber)

    fun savePageNumber(ctx: Context, v: Boolean) {
        prefs(ctx).edit().putBoolean(K_PAGE_NUMBER, v).apply()
    }

    /**
     * 标题字体。
     * 无记录时跟随当前规范的标题字体（诉讼文书=黑体、国标/行政=方正小标宋简体）。
     */
    fun titleFont(ctx: Context): String =
        prefs(ctx).getString(K_TITLE_FONT, null) ?: spec(ctx).mainTitleFont

    fun saveTitleFont(ctx: Context, v: String) {
        prefs(ctx).edit().putString(K_TITLE_FONT, v).apply()
    }

    /**
     * 切换规范时调用：把标题字体重置为新规范的默认值。
     * 避免出现「选了诉讼文书、标题却还是小标宋」的错配。
     */
    fun applySpec(ctx: Context, spec: GovDocSpec) {
        prefs(ctx).edit()
            .putString(K_SPEC, spec.specName)
            .putString(K_TITLE_FONT, spec.mainTitleFont)
            .apply()
    }

    /** 落款块第一行距右边界的汉字数；4 = 缩进四个中文字符宽。后续行与第一行左齐。限 0–8。 */
    fun signRightChars(ctx: Context): Int =
        prefs(ctx).getInt(K_SIGN_RIGHT_CHARS, 4).coerceIn(0, 8)

    fun saveSignRightChars(ctx: Context, v: Int) {
        prefs(ctx).edit().putInt(K_SIGN_RIGHT_CHARS, v.coerceIn(0, 8)).apply()
    }

    /** 深色模式开关。 */
    fun isDarkMode(ctx: Context): Boolean =
        prefs(ctx).getBoolean(K_DARK_MODE, false)

    fun saveDarkMode(ctx: Context, v: Boolean) {
        prefs(ctx).edit().putBoolean(K_DARK_MODE, v).apply()
    }

    /** PPTX 主色调（hex，无 #）。无记录返回 null，由调用方迁移旧草稿。 */
    fun pptxTone(ctx: Context): String? =
        prefs(ctx).getString(K_PPTX_TONE, null)

    fun savePptxTone(ctx: Context, hex: String) {
        prefs(ctx).edit().putString(K_PPTX_TONE, hex).apply()
    }

    /** PPTX 自动分页开关。 */
    fun pptxAutoPaginate(ctx: Context): Boolean =
        prefs(ctx).getBoolean(K_PPTX_AUTO_PAGINATE, true)

    fun savePptxAutoPaginate(ctx: Context, v: Boolean) {
        prefs(ctx).edit().putBoolean(K_PPTX_AUTO_PAGINATE, v).apply()
    }

    /** 一次性读出完整的转换选项，供各页面直接使用 */
    fun options(ctx: Context): MdToGongwen.Options {
        val s = spec(ctx)
        return MdToGongwen.Options(
            spec = s,
            mainTitleFont = titleFont(ctx),
            smartQuotes = smartQuotes(ctx),
            pageNumber = pageNumber(ctx),
            signRightChars = signRightChars(ctx)
        )
    }

    /** 生成文书：当前模板目录路径（默认 /sdcard/pylaw/mb） */
    fun docgenTemplateDir(ctx: Context): String =
        prefs(ctx).getString(K_DOCGEN_TEMPLATE_DIR, null)?.takeIf { it.isNotBlank() }
            ?: DOCGEN_DEFAULT_TEMPLATE_DIR

    /** 生成文书：保存自定义模板目录路径 */
    fun saveDocgenTemplateDir(ctx: Context, path: String) {
        prefs(ctx).edit().putString(K_DOCGEN_TEMPLATE_DIR, path.trim()).apply()
    }

    /** 生成文书：记住上次选中的统一类型 code（单选） */
    fun docgenSelectedType(ctx: Context): String? =
        prefs(ctx).getString(K_DOCGEN_SELECTED_TYPE, null)?.takeIf { it.isNotBlank() }

    fun saveDocgenSelectedType(ctx: Context, code: String) {
        prefs(ctx).edit().putString(K_DOCGEN_SELECTED_TYPE, code).apply()
    }

    /** 兼容升级：旧版多选的文书类型 code（空集合表示全部），不再写入 */
    fun docgenSelectedTypes(ctx: Context): Set<String> =
        prefs(ctx).getString(K_DOCGEN_SELECTED_TYPES, null)
            ?.split(",")?.filter { it.isNotBlank() }?.toSet() ?: emptySet()

    fun saveDocgenSelectedTypes(ctx: Context, codes: Set<String>) {
        prefs(ctx).edit().putString(K_DOCGEN_SELECTED_TYPES, codes.joinToString(",")).apply()
    }

    /**
     * 生成文书当前选中的案件类型 id（决定字段表单用哪套默认结构）。
     * null = 从未选择，由调用方回退到内置首选类型。
     */
    fun docgenCaseType(ctx: Context): String? =
        prefs(ctx).getString(K_DOCGEN_CASE_TYPE, null)?.takeIf { it.isNotBlank() }

    fun saveDocgenCaseType(ctx: Context, caseTypeId: String) {
        prefs(ctx).edit().putString(K_DOCGEN_CASE_TYPE, caseTypeId).apply()
    }

    // ---------- Word 编辑器界面偏好 ----------

    /** 正文字号（sp），范围 12–24，默认 15 */
    fun wordFontSize(ctx: Context): Int =
        prefs(ctx).getInt(K_WORD_FONT_SIZE, 15).coerceIn(12, 24)

    fun saveWordFontSize(ctx: Context, v: Int) {
        prefs(ctx).edit().putInt(K_WORD_FONT_SIZE, v.coerceIn(12, 24)).apply()
    }

    /** 顶部格式工具栏是否展开，默认收起 */
    fun wordTopExpanded(ctx: Context): Boolean =
        prefs(ctx).getBoolean(K_WORD_TOP_EXPANDED, false)

    fun saveWordTopExpanded(ctx: Context, v: Boolean) {
        prefs(ctx).edit().putBoolean(K_WORD_TOP_EXPANDED, v).apply()
    }

    /** 底部操作栏是否展开，默认展开 */
    fun wordBottomExpanded(ctx: Context): Boolean =
        prefs(ctx).getBoolean(K_WORD_BOTTOM_EXPANDED, true)

    fun saveWordBottomExpanded(ctx: Context, v: Boolean) {
        prefs(ctx).edit().putBoolean(K_WORD_BOTTOM_EXPANDED, v).apply()
    }

    /** 预览适配模式：0=适应屏宽（默认，字号清晰），1=原版打印（A4 等比还原） */
    fun wordPreviewFitMode(ctx: Context): Int =
        prefs(ctx).getInt(K_WORD_PREVIEW_FIT, 0)

    fun saveWordPreviewFitMode(ctx: Context, v: Int) {
        prefs(ctx).edit().putInt(K_WORD_PREVIEW_FIT, if (v == 1) 1 else 0).apply()
    }

    /** 全屏沉浸预览：隐藏切换条与工具栏，把整个屏幕让给文档 */
    fun wordPreviewFullscreen(ctx: Context): Boolean =
        prefs(ctx).getBoolean(K_WORD_PREVIEW_FULLSCREEN, false)

    fun saveWordPreviewFullscreen(ctx: Context, v: Boolean) {
        prefs(ctx).edit().putBoolean(K_WORD_PREVIEW_FULLSCREEN, v).apply()
    }

    // ---------- 全局默认输出目录 ----------

    /** 自定义输出目录；空字符串表示系统「下载 / 陈律文档」（默认）。读取时做合法性校验。 */
    fun outputDir(ctx: Context): String =
        FileUtils.normalizeOutputDir(prefs(ctx).getString(K_OUTPUT_DIR, "").orEmpty()) ?: ""

    /** 保存自定义输出目录；非法路径会被拒绝并恢复默认。 */
    fun saveOutputDir(ctx: Context, path: String) {
        val normalized = FileUtils.normalizeOutputDir(path) ?: ""
        prefs(ctx).edit().putString(K_OUTPUT_DIR, normalized).apply()
    }

    // ---------- PDF 拆分命名偏好 ----------

    /** 拆分文件名统一前缀，默认「证据」；空字符串表示只保留序号 */
    fun pdfSplitPrefix(ctx: Context): String =
        prefs(ctx).getString(K_PDF_SPLIT_PREFIX, "证据").orEmpty()

    fun savePdfSplitPrefix(ctx: Context, v: String) {
        prefs(ctx).edit().putString(K_PDF_SPLIT_PREFIX, v).apply()
    }

    /** 拆分序号使用中文（一、二）还是数字（1、2），默认中文 */
    fun pdfSplitChineseNumber(ctx: Context): Boolean =
        prefs(ctx).getBoolean(K_PDF_SPLIT_CN_NUM, true)

    fun savePdfSplitChineseNumber(ctx: Context, v: Boolean) {
        prefs(ctx).edit().putBoolean(K_PDF_SPLIT_CN_NUM, v).apply()
    }

    /** 拆分文件名统一后缀，默认空 */
    fun pdfSplitSuffix(ctx: Context): String =
        prefs(ctx).getString(K_PDF_SPLIT_SUFFIX, "").orEmpty()

    fun savePdfSplitSuffix(ctx: Context, v: String) {
        prefs(ctx).edit().putString(K_PDF_SPLIT_SUFFIX, v).apply()
    }

    // ---------- 律师个人执业档案 ----------

    /** 读取已保存的律师执业档案；各字段独立读取，缺省为空 */
    fun lawyerProfile(ctx: Context): LawyerProfile = LawyerProfile(
        name = prefs(ctx).getString(K_LAWYER_NAME, "").orEmpty(),
        firmName = prefs(ctx).getString(K_LAWYER_FIRM, "").orEmpty(),
        licenseNo = prefs(ctx).getString(K_LAWYER_LICENSE, "").orEmpty(),
        phone = prefs(ctx).getString(K_LAWYER_PHONE, "").orEmpty(),
        address = prefs(ctx).getString(K_LAWYER_ADDRESS, "").orEmpty(),
        email = prefs(ctx).getString(K_LAWYER_EMAIL, "").orEmpty()
    )

    /** 保存律师执业档案；各字段 trim 后写入 */
    fun saveLawyerProfile(ctx: Context, p: LawyerProfile) {
        prefs(ctx).edit()
            .putString(K_LAWYER_NAME, p.name.trim())
            .putString(K_LAWYER_FIRM, p.firmName.trim())
            .putString(K_LAWYER_LICENSE, p.licenseNo.trim())
            .putString(K_LAWYER_PHONE, p.phone.trim())
            .putString(K_LAWYER_ADDRESS, p.address.trim())
            .putString(K_LAWYER_EMAIL, p.email.trim())
            .apply()
    }
}
