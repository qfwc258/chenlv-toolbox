package com.wb.mdgw

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * 陈律工具箱 · 品牌设计令牌
 *
 * 设计意图：
 *  - 调色：朱砂红 + 暖纸 + 金棕 = 中国法律人视觉语言，已在 MdGwTheme 内通过
 *    MaterialTheme.colorScheme 暴露给所有屏；额外在 [BrandTokens] 里集中「语义色」，
 *    避免散落硬编码。
 *  - 字版：默认 Material3 用的是 Roboto / Noto Sans CJK SC，对正文够用但「专业感」
 *    不够。本文件显式覆盖 titleLarge / titleMedium / titleSmall / bodyLarge / labelLarge，
 *    强化标题的字重、字距、行高；中文长文案用稍紧的字距显书卷气。
 *  - 形状：法律文书卡片以「纸页」为意象 — 直角微圆 (8dp)，比 Material3 默认 12dp
 *    略小，显得更稳重。
 *
 * 不引入新字体文件（不增加包体积），仅靠 FontFamily.Serif / SansSerif 切换；
 * 在系统含 Noto Serif CJK SC 的设备上会自动落到衬线字体，达到「印刷品」质感。
 */
object BrandTokens {

    // ----------------------------------------------------------------
    // 字号阶梯（全 App 统一，v5.1.3）——所有屏幕的 fontSize 只取这 6 档
    // ----------------------------------------------------------------
    /** 页标题 / TopAppBar 标题 */
    const val TYPE_TITLE_SP = 20
    /** 章节标题 / 卡片主标题 */
    const val TYPE_SECTION_SP = 16
    /** 正文 / 输入框 / 勾选项 / 表格单元格 */
    const val TYPE_BODY_SP = 14
    /** 字段标签 / 次级标题 */
    const val TYPE_LABEL_SP = 13
    /** 辅助说明 / 按钮 / placeholder */
    const val TYPE_AUX_SP = 11
    /** 角标 / 最小提示 */
    const val TYPE_BADGE_SP = 10

    // ----------------------------------------------------------------
    // 语义化 TextStyle：字号 / 行高 / 字重 / 字距 一次配齐（APP UI 设计规范）
    // 字号沿用上面 6 档不动；行高按 1.3~1.5 倍、字距 0.2~0.5sp，正文克制、标题突出。
    // 调用方只需 `style = BrandTokens.BODY_STYLE`，不再逐个堆 fontSize/lineHeight。
    // ----------------------------------------------------------------
    /** 页标题 20 / 行高 28 / SemiBold / 字距 0.5 */
    val TITLE_STYLE = TextStyle(
        fontSize = TYPE_TITLE_SP.sp, lineHeight = 28.sp,
        fontWeight = FontWeight.SemiBold, letterSpacing = 0.5.sp
    )
    /** 章节标题 16 / 行高 24 / SemiBold / 字距 0.3 */
    val SECTION_STYLE = TextStyle(
        fontSize = TYPE_SECTION_SP.sp, lineHeight = 24.sp,
        fontWeight = FontWeight.SemiBold, letterSpacing = 0.3.sp
    )
    /** 正文 14 / 行高 20 / Normal / 字距 0.2 */
    val BODY_STYLE = TextStyle(
        fontSize = TYPE_BODY_SP.sp, lineHeight = 20.sp,
        fontWeight = FontWeight.Normal, letterSpacing = 0.2.sp
    )
    /** 字段标签 13 / 行高 18 / Normal / 字距 0.2 */
    val LABEL_STYLE = TextStyle(
        fontSize = TYPE_LABEL_SP.sp, lineHeight = 18.sp,
        fontWeight = FontWeight.Normal, letterSpacing = 0.2.sp
    )
    /** 辅助说明 11 / 行高 16 / Normal / 字距 0.2 */
    val AUX_STYLE = TextStyle(
        fontSize = TYPE_AUX_SP.sp, lineHeight = 16.sp,
        fontWeight = FontWeight.Normal, letterSpacing = 0.2.sp
    )
    /** 角标 10 / 行高 14 / Normal / 字距 0.1 */
    val BADGE_STYLE = TextStyle(
        fontSize = TYPE_BADGE_SP.sp, lineHeight = 14.sp,
        fontWeight = FontWeight.Normal, letterSpacing = 0.1.sp
    )

    // ----------------------------------------------------------------
    // 颜色：语义色（与 MaterialTheme.colorScheme 互补，针对品牌场景）
    // ----------------------------------------------------------------

    /** 当前是否深色主题：跟随 MaterialTheme.colorScheme（由用户 darkMode 开关驱动），
     *  不用 isSystemInDarkTheme，保证与 App 内开关一致。 */
    val isDark: Boolean
        @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.background.luminance() < 0.5f

    /** 主品牌色（朱砂印泥） — 用于标题、关键 CTA、品牌徽标 */
    val BrandRed: Color
        @Composable @ReadOnlyComposable get() = if (isDark) Color(0xFFE57373) else Color(0xFFB03A2E)
    /** 副品牌色（铜金） — 用于点缀、二级标签、分割线 */
    val BrandBronze: Color
        @Composable @ReadOnlyComposable get() = if (isDark) Color(0xFFD4B87D) else Color(0xFF8C6D3F)
    /** 强调色（深墨） — 用于版心文字 */
    val BrandInk: Color
        @Composable @ReadOnlyComposable get() = if (isDark) Color(0xFFF6E3E0) else Color(0xFF2A2622)
    /** 纸张暖白 — 用于页面/Hero 背景；深色下切为暖墨底 */
    val BrandPaper: Color
        @Composable @ReadOnlyComposable get() = if (isDark) Color(0xFF1C1B1A) else Color(0xFFFDFBF8)
    /** 宣纸底色 — 用于卡片背景；深色下切为略亮的暖灰 */
    val BrandParchment: Color
        @Composable @ReadOnlyComposable get() = if (isDark) Color(0xFF2C2A27) else Color(0xFFF1ECE0)
    /**
     * 加深一档的宣纸底色 — 只给高频入口（生成文书）使用，靠明度差把最常用的功能
     * 从宫格里「提」出来，仍保持同一暖纸色系，不引入新的强调色。
     */
    val BrandParchmentStrong: Color
        @Composable @ReadOnlyComposable get() = if (isDark) Color(0xFF3A3631) else Color(0xFFE4D6BE)
    /** 印章泥红（半透明） — 用于选中态、品牌水印 */
    val BrandSealRed: Color
        @Composable @ReadOnlyComposable get() = if (isDark) Color(0x18E57373) else Color(0x1FB03A2E)

    // ----------------------------------------------------------------
    // 语义状态色 + 中性灰：全 App 统一，替代各屏重复的硬编码
    // ----------------------------------------------------------------
    /** 成功（完成、校验通过） */
    val StatusSuccess: Color
        @Composable @ReadOnlyComposable get() = if (isDark) Color(0xFF81C784) else Color(0xFF2E7D32)
    /** 警告（需注意） */
    val StatusWarning: Color
        @Composable @ReadOnlyComposable get() = if (isDark) Color(0xFFFFB74D) else Color(0xFFE65100)
    /** 信息（提示） */
    val StatusInfo: Color
        @Composable @ReadOnlyComposable get() = if (isDark) Color(0xFF64B5F6) else Color(0xFF1976D2)
    /** 中性描边灰（边框、分隔） */
    val Hairline: Color
        @Composable @ReadOnlyComposable get() = if (isDark) Color(0xFF5A5A5A) else Color(0xFFBDBDBD)
    /** 浅灰填充（占位、印章底） */
    val SubtleGray: Color
        @Composable @ReadOnlyComposable get() = if (isDark) Color(0xFF3A3A3A) else Color(0xFFE0E0E0)

    // ----------------------------------------------------------------
    // TopAppBar 配色（品牌版）
    // ----------------------------------------------------------------
    /**
     * 给所有屏的 TopAppBar 套上品牌色：
     *  - 容器 = BrandPaper 暖纸色，与卡片同色系
     *  - 标题 / 返回按钮 = onBackground（深墨色，非默认纯黑）
     *  - actions = onSurfaceVariant（次级灰色，避免主操作与次操作同色）
     *
     * 各屏统一调用 `TopAppBar(..., colors = BrandTokens.BrandTopAppBarColors)`
     * 即可，省去在每个屏重复写 TopAppBarDefaults 配置。
     */
    @OptIn(ExperimentalMaterial3Api::class)
    val BrandTopAppBarColors: TopAppBarColors
        @Composable
        get() = TopAppBarDefaults.topAppBarColors(
            containerColor = BrandPaper,
            scrolledContainerColor = BrandPaper,
            navigationIconContentColor = MaterialTheme.colorScheme.onBackground,
            titleContentColor = MaterialTheme.colorScheme.onBackground,
            actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant
        )

    /** 品牌 TopAppBar 标题样式：Serif + SemiBold + 字距 ——
     *  给所有屏的 `Text(title, ...)` 直接套用 */
    val BrandTopBarTitleStyle: TextStyle
        @Composable
        get() = TextStyle(
            fontFamily = FontFamily.Serif,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.5.sp
        )

    // ----------------------------------------------------------------
    // 字版：自定义 Typography，叠加到 MaterialTheme
    // ----------------------------------------------------------------

    /** 衬线字体族：标题 / Hero / 法律正文 — 系统含 Noto Serif CJK SC 时自动渲染为衬线 */
    private val BrandSerif = FontFamily.Serif
    /** 无衬线字体族：UI 标签、按钮 */
    private val BrandSans  = FontFamily.SansSerif

    /**
     * 自定义字版 — 重点强化标题层级：
     *  - title 系列用 Serif + 较重字重，传达「印刷品 / 公文标题」意象
     *  - body 系列用 SansSerif 但加重 lineHeight，中文长段落更舒展
     *  - label 系列收紧字距 + Medium，提升按钮/标签的精致度
     */
    /**
     * 字版 — 严格遵循 Material 3 文字层级规范。
     * 用户规范 → Compose 层级映射：
     *   Display Medium 28/500/36 → displayMedium
     *   Headline Small 24/500/32 → headlineMedium
     *   Title Large    22/500/28 → titleLarge
     *   Title Medium   16/500/24 → titleMedium
     *   Body Large     16/400/24 → bodyLarge
     *   Body Medium    14/400/20 → bodyMedium
     *   Label Large    14/500/20 → labelLarge
     *   Label Medium   12/400/16 → labelMedium
     *   Label Small    11/400/16 → labelSmall
     * 字体族保留品牌 Serif（公文印刷感）+ Sans（UI），仅对齐 size / weight / lineHeight。
     */
    val BrandTypography = Typography(
        displayMedium = TextStyle(
            fontFamily = BrandSerif, fontWeight = FontWeight.Medium,
            fontSize = 28.sp, lineHeight = 36.sp
        ),
        headlineMedium = TextStyle(
            fontFamily = BrandSerif, fontWeight = FontWeight.Medium,
            fontSize = 24.sp, lineHeight = 32.sp
        ),
        titleLarge = TextStyle(
            fontFamily = BrandSerif, fontWeight = FontWeight.Medium,
            fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = 0.sp
        ),
        titleMedium = TextStyle(
            fontFamily = BrandSerif, fontWeight = FontWeight.Medium,
            fontSize = 16.sp, lineHeight = 24.sp, letterSpacing = 0.1.sp
        ),
        bodyLarge = TextStyle(
            fontFamily = BrandSans, fontWeight = FontWeight.Normal,
            fontSize = 16.sp, lineHeight = 24.sp, letterSpacing = 0.15.sp
        ),
        bodyMedium = TextStyle(
            fontFamily = BrandSans, fontWeight = FontWeight.Normal,
            fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.15.sp
        ),
        labelLarge = TextStyle(
            fontFamily = BrandSans, fontWeight = FontWeight.Medium,
            fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.5.sp
        ),
        labelMedium = TextStyle(
            fontFamily = BrandSans, fontWeight = FontWeight.Normal,
            fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.5.sp
        ),
        labelSmall = TextStyle(
            fontFamily = BrandSans, fontWeight = FontWeight.Normal,
            fontSize = 11.sp, lineHeight = 16.sp, letterSpacing = 0.5.sp
        )
    )
}