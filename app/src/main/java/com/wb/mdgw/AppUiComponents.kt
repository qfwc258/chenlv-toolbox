package com.wb.mdgw

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 全 App 统一的 UI 组件（v5.1.3）。
 *
 * 目标：同类内容用同一套字号 / 间距 / 圆角 / 对齐，消除各屏硬编码差异。
 * 字号统一取 [BrandTokens] 的 6 档阶梯：
 *   TITLE 20 / SECTION 16 / BODY 14 / LABEL 13 / AUX 11 / BADGE 10。
 * 圆角取 [UI_RADIUS_SM/MD/LG]，间距取 [UI_SPACE_*]。
 *
 * 这些组件是「可选复用」——新页面优先使用，旧页面逐步迁移，不强制重写全部布局。
 */

/** 统一顶栏：20sp 标题 + 品牌配色 + 返回键 + 可选操作，下方细分割线 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppTopBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
    showDivider: Boolean = true
) {
    Column(modifier) {
        TopAppBar(
            title = {
                Column {
                    Text(title, style = BrandTokens.TITLE_STYLE.copy(
                        fontFamily = BrandTokens.BrandTopBarTitleStyle.fontFamily),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!subtitle.isNullOrBlank()) {
                        Text(subtitle, style = BrandTokens.AUX_STYLE,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            },
            navigationIcon = {
                IconButton(onClick = onBack, modifier = Modifier.size(UI_TOUCH_TARGET)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                }
            },
            actions = actions,
            colors = BrandTokens.BrandTopAppBarColors
        )
        if (showDivider) {
            HorizontalDivider(
                color = BrandTokens.BrandBronze.copy(alpha = 0.35f), thickness = 1.dp
            )
        }
    }
}

/** 统一表单输入框：14sp 正文 + 13sp 标签 + 统一圆角与高度 */
@Composable
fun FormField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    minLines: Int = 1,
    keyboardType: KeyboardType = KeyboardType.Text,
    enabled: Boolean = true,
    placeholder: String? = null
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth()
            .then(if (singleLine) Modifier.heightIn(min = UI_ACTION_HEIGHT) else Modifier)
            .padding(vertical = UI_SPACE_XS / 2),
        label = {
            Text(label, style = BrandTokens.LABEL_STYLE, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
        },
        placeholder = placeholder?.let {
            { Text(it, style = BrandTokens.AUX_STYLE) }
        },
        textStyle = LocalTextStyle.current.copy(
            fontSize = BrandTokens.BODY_STYLE.fontSize,
            lineHeight = BrandTokens.BODY_STYLE.lineHeight
        ),
        singleLine = singleLine,
        minLines = minLines,
        enabled = enabled,
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = keyboardType),
        shape = UI_RADIUS_MD
    )
}

/** 统一卡片容器：10dp 圆角 + 12dp 内边距 + 浅层弱阴影 */
@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    tonal: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = UI_RADIUS_MD,
        elevation = CardDefaults.cardElevation(defaultElevation = UI_ELEVATION_LOW),
        colors = CardDefaults.cardColors(
            containerColor = if (tonal) MaterialTheme.colorScheme.surfaceVariant
            else MaterialTheme.colorScheme.surface
        )
    ) {
        Column(Modifier.padding(UI_SPACE_CARD), content = content)
    }
}

/** 统一主操作按钮：48dp 高 + 6dp 圆角 + 14sp 文字 */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    loading: Boolean = false
) {
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        modifier = modifier.fillMaxWidth().height(UI_PRIMARY_BUTTON_HEIGHT),
        shape = UI_BTN_RADIUS
    ) {
        if (loading) {
            CircularProgressIndicator(Modifier.size(20.dp),
                color = MaterialTheme.colorScheme.onPrimary, strokeWidth = 2.dp)
            Spacer(Modifier.width(UI_SPACE_SM))
            Text("处理中…", style = BrandTokens.BODY_STYLE)
        } else {
            if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(UI_SPACE_SM))
            }
            Text(text, style = BrandTokens.BODY_STYLE.copy(fontWeight = FontWeight.Medium))
        }
    }
}

/** 统一辅助说明文字：11sp + onSurfaceVariant */
@Composable
fun SubtleText(
    text: String,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE
) {
    Text(text, modifier = modifier, style = BrandTokens.AUX_STYLE,
        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = maxLines,
        overflow = TextOverflow.Ellipsis)
}

/**
 * 内嵌操作条 —— 当子屏被父级聚合页嵌入（showTopBar=false）时，顶栏入口不可用，
 * 用本组件在内容区顶部提供等价的精简入口（AI 填表 / 清空等）。
 *
 * 紧凑单行：左侧说明文字 + 右侧操作图标按钮（44dp 热区，符合规范）。
 */
@Composable
fun InlineActionBar(
    hint: String,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        shape = UI_RADIUS_MD,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(UI_TOUCH_TARGET).padding(horizontal = UI_SPACE_MD),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(hint, style = BrandTokens.AUX_STYLE,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f, fill = false))
            Row(verticalAlignment = Alignment.CenterVertically, content = actions)
        }
    }
}

/** 统一章节标题：16sp 加粗 */
@Composable
fun SectionTitle(
    text: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = BrandTokens.SECTION_STYLE.copy(fontWeight = FontWeight.Bold),
            modifier = Modifier.weight(1f))
        trailing?.invoke()
    }
}
