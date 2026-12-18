package com.wb.mdgw

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * ===== 统一设计令牌（APP UI 设计规范 · 4px 模数）=====
 *
 * 圆角三档：小控件 6dp / 常规卡片输入框 10dp / 弹窗浮层大容器 16dp。
 * 间距七档：4 / 8 / 12 / 16 / 20 / 24 / 32dp；2dp 仅作图文微距特例。
 * 阴影三档：弱质感，y 偏移 + 低透明度，避免多重/深色阴影。
 * 最小点击热区 44dp。
 *
 * 兼容别名保持旧名字，指向新档位，业务代码无需立即改名即可生效。
 */

/** 圆角三档（规范 6/10/16） */
val UI_RADIUS_SM = RoundedCornerShape(6.dp)    // 小控件：按钮、标签、内嵌块、小芯片
val UI_RADIUS_MD = RoundedCornerShape(10.dp)   // 常规：卡片、输入框
val UI_RADIUS_LG = RoundedCornerShape(16.dp)   // 大：弹窗、底部浮层、大容器

/** 间距七档（4px 模数） */
val UI_SPACE_2XS = 2.dp                        // 图文微距特例（规范外，仅极紧凑处）
val UI_SPACE_XS = 4.dp                         // 微小间隙、分割线间距
val UI_SPACE_SM = 8.dp                         // 标签内部、小字间距
val UI_SPACE_CARD = 12.dp                      // 卡片内边距、输入框内边距
val UI_SPACE_MD = 16.dp                        // 模块间距、页面边距（高频）
val UI_SPACE_XL = 20.dp                        // 大组件间隔
val UI_SPACE_LG = 24.dp                        // 区块分组间距
val UI_SPACE_XXL = 32.dp                       // 大标题与下方内容间距

/** 弱阴影三档（elevation 近似规范 y2/8%/6、y4/12%/12、y6/16%/18） */
val UI_ELEVATION_LOW = 2.dp
val UI_ELEVATION_MED = 4.dp
val UI_ELEVATION_HIGH = 6.dp

/** 最小点击热区 44dp（规范强制值） */
val UI_TOUCH_TARGET = 44.dp

/** 兼容旧引用：按钮由 16dp 收敛到 6dp，卡片/区块收敛到 10dp */
val UI_SECTION_RADIUS = UI_RADIUS_MD
val UI_CARD_RADIUS = UI_RADIUS_MD
val UI_BTN_RADIUS = UI_RADIUS_SM
val UI_ACTION_HEIGHT = 48.dp

/**
 * 统一主操作按钮高度：M3 FilledButton 规范 48dp（≥ 44dp 热区）。
 */
val UI_PRIMARY_BUTTON_HEIGHT = 48.dp

/**
 * 统一按钮文字：允许换行（softWrap 默认 true）并保留 maxLines=2，
 * 避免长文案在窄屏上被截断成「...」。
 */
const val UI_BUTTON_MAX_LINES = 2

/**
 * 分段控件（胶囊背景 + 选中态主色填充 + 图标），用于「编辑/预览」「加页码/盖章」等二选一切换。
 * 视觉语言与 WORD tab 对齐。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SegmentedTabs(
    items: List<Pair<String, ImageVector>>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    /** 长按某一格（传 index）的可选回调；仅 Word 编辑页传入，其它调用方保持普通点击行为 */
    onLongClickAt: ((Int) -> Unit)? = null
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        shape = UI_SECTION_RADIUS,
        modifier = modifier
    ) {
        Row(Modifier.fillMaxWidth().padding(UI_SPACE_XS)) {
            items.forEachIndexed { i, (label, icon) ->
                val selected = selectedIndex == i
                val cellMod = Modifier.weight(1f).height(UI_TOUCH_TARGET).then(
                    if (onLongClickAt != null) Modifier.combinedClickable(
                        onClick = { onSelect(i) },
                        onLongClick = { onLongClickAt(i) }
                    ) else Modifier.clickable { onSelect(i) }
                )
                if (selected) {
                    Surface(color = MaterialTheme.colorScheme.primary, shape = UI_RADIUS_SM, modifier = cellMod) {
                        Row(
                            Modifier.fillMaxSize(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(icon, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(UI_SPACE_SM / 2))
                            Text(label, style = BrandTokens.BODY_STYLE.copy(
                                color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold),
                                maxLines = 1, softWrap = false)
                        }
                    }
                } else {
                    Box(cellMod, contentAlignment = Alignment.Center) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(UI_SPACE_SM / 2))
                            Text(label, style = BrandTokens.BODY_STYLE.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant),
                                maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}

/**
 * 沉浸式切换条 —— 三个 Tab 唯一常驻的一行控件，最大化编辑 / 预览区。
 *
 * 布局：`[顶栏折叠开关] [编辑 | 预览 分段切换] [底栏折叠开关]`。
 * 顶 / 底工具栏默认收起，点两侧开关展开（展开后箭头方向反转）；中间分段切换编辑 / 预览。
 */
@Composable
fun EditPreviewBar(
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    topExpanded: Boolean,
    onToggleTop: () -> Unit,
    bottomExpanded: Boolean,
    onToggleBottom: () -> Unit,
    onHome: () -> Unit,
    modifier: Modifier = Modifier,
    /** 长按「编辑」格的可选回调（Word 页用于快速清空编辑器） */
    onLongEdit: (() -> Unit)? = null
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onHome, modifier = Modifier.size(UI_TOUCH_TARGET)) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "返回主页",
                modifier = Modifier.size(24.dp),
                tint = MaterialTheme.colorScheme.primary
            )
        }
        IconButton(onClick = onToggleTop, modifier = Modifier.size(UI_TOUCH_TARGET)) {
            Icon(
                if (topExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                contentDescription = "编辑工具栏",
                modifier = Modifier.size(24.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        SegmentedTabs(
            items = listOf("编辑" to Icons.Default.Edit, "预览" to Icons.Default.Visibility),
            selectedIndex = selectedIndex,
            onSelect = onSelect,
            modifier = Modifier.weight(1f),
            onLongClickAt = onLongEdit?.let { cb -> { i -> if (i == 0) cb() } }
        )
        IconButton(onClick = onToggleBottom, modifier = Modifier.size(UI_TOUCH_TARGET)) {
            Icon(
                if (bottomExpanded) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
                contentDescription = "操作栏",
                modifier = Modifier.size(24.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * 统一的导出结果弹窗，用于 Word / PDF / PPTX 等模块。
 * 提供文件名预览、保存路径、打开与分享按钮，替代各模块中重复的 AlertDialog 实现。
 */
@Composable
fun ExportResultDialog(
    visible: Boolean,
    onDismiss: () -> Unit,
    title: String,
    fileName: String,
    savePath: String,
    fileIcon: ImageVector,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    extraActionText: String? = null,
    onExtraAction: (() -> Unit)? = null
) {
    if (visible) {
        AlertDialog(
            onDismissRequest = onDismiss,
            icon = { Icon(Icons.Default.CheckCircle, null, tint = BrandTokens.StatusSuccess, modifier = Modifier.size(24.dp)) },
            title = { Text(title, style = BrandTokens.SECTION_STYLE.copy(fontWeight = FontWeight.Bold)) },
            text = {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(UI_SPACE_SM)) {
                    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = UI_RADIUS_SM, modifier = Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(UI_SPACE_CARD)) {
                            Icon(fileIcon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(UI_SPACE_SM / 2))
                            Text(fileName, style = BrandTokens.BODY_STYLE.copy(fontWeight = FontWeight.Medium), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Text("保存位置：$savePath", style = BrandTokens.AUX_STYLE, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(UI_SPACE_2XS))
                    OutlinedButton(onClick = onOpen, modifier = Modifier.fillMaxWidth().height(UI_ACTION_HEIGHT), shape = UI_BTN_RADIUS) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, null, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(UI_SPACE_SM))
                        Text("用其他应用打开", style = BrandTokens.BODY_STYLE, maxLines = UI_BUTTON_MAX_LINES)
                    }
                    Button(onClick = onShare, modifier = Modifier.fillMaxWidth().height(UI_ACTION_HEIGHT), shape = UI_BTN_RADIUS) {
                        Icon(Icons.Default.Share, null, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(UI_SPACE_SM))
                        Text("分享文件", style = BrandTokens.BODY_STYLE.copy(fontWeight = FontWeight.SemiBold), maxLines = UI_BUTTON_MAX_LINES)
                    }
                    if (extraActionText != null && onExtraAction != null) {
                        OutlinedButton(onClick = onExtraAction, modifier = Modifier.fillMaxWidth().height(UI_ACTION_HEIGHT), shape = UI_BTN_RADIUS) {
                            Icon(Icons.Default.PictureAsPdf, null, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(UI_SPACE_SM))
                            Text(extraActionText, style = BrandTokens.BODY_STYLE, maxLines = UI_BUTTON_MAX_LINES)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
        )
    }
}
