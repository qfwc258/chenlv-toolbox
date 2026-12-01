package com.wb.mdgw.law

import com.wb.mdgw.UI_SPACE_CARD

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wb.mdgw.BrandTokens
import com.wb.mdgw.FileUtils
import com.wb.mdgw.UI_RADIUS_MD
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope

/**
 * 法律全文阅读页。
 *
 * 展示整部法律的全部条文（按章名分组），支持章节导航、条号跳转、
 * 复制全文与导出 TXT。可在独立页与 AI 助手内嵌两种模式下复用。
 *
 * @param law 法名（简称或全名，由 [NationalLawEngine.resolveLaw] 解析）
 * @param initialArticleNo 可选：进入时定位到该条（章节目录点进来时传章首条号）
 * @param initialChapter 可选：进入时高亮的章节名
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LawFullTextScreen(
    corpus: NationalLawCorpus,
    law: String,
    onBack: () -> Unit,
    embedded: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    initialArticleNo: Int? = null,
    initialChapter: String? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val full = remember(corpus, law) { NationalLawEngine.fullText(corpus, law) }

    val articles = remember(full) {
        full?.articles?.sortedBy { it.no } ?: emptyList()
    }
    // 按章名聚合：chapter 名 -> 该章条文（保持条号顺序）
    val chapters = remember(articles) {
        val linked = LinkedHashMap<String, MutableList<NationalArticle>>()
        for (a in articles) {
            val name = a.chapter.ifBlank { "正文" }
            linked.getOrPut(name) { ArrayList() } += a
        }
        linked.map { it.key to it.value.toList() }
    }

    val listState = rememberLazyListState()
    var activeChapter by remember { mutableStateOf(initialChapter ?: chapters.firstOrNull()?.first ?: "") }
    var jumpNo by remember { mutableStateOf("") }

    // 进入时定位到指定条 / 指定章
    LaunchedEffect(initialArticleNo, initialChapter, chapters) {
        if (chapters.isEmpty()) return@LaunchedEffect
        val targetNo = initialArticleNo
        if (targetNo != null) {
            val idx = articles.indexOfFirst { it.no == targetNo }
            if (idx >= 0) {
                // 每条前面有一个章标题项，计算偏移
                var offset = 0
                var lastChapter = ""
                for (i in 0 until idx) {
                    val ch = articles[i].chapter.ifBlank { "正文" }
                    if (ch != lastChapter) { offset++; lastChapter = ch }
                }
                listState.scrollToItem(offset + idx + 1)
            }
        } else if (!initialChapter.isNullOrBlank()) {
            val idx = chapters.indexOfFirst { it.first == initialChapter }
            if (idx >= 0) listState.scrollToItem(idx)
        }
    }

    val shortName = full?.lawName?.removePrefix("中华人民共和国") ?: law.removePrefix("中华人民共和国")

    fun fullTextString(): String = buildString {
        val l = full
        append("《${l?.lawName ?: law}》\n")
        if (l != null) {
            append("部门：${l.lawDepartment}  效力级别：${l.level}  状态：${l.status}\n")
            if (l.effectiveDate.isNotBlank()) append("施行日期：${l.effectiveDate}\n")
        }
        append("\n")
        chapters.forEach { (name, arts) ->
            append("【$name】\n")
            arts.forEach { a ->
                append("${a.label}\n${a.text}\n\n")
            }
        }
    }

    fun copyAll() {
        val text = fullTextString()
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("法律全文", text))
        Toast.makeText(context, "已复制全文", Toast.LENGTH_SHORT).show()
    }

    fun exportTxt() {
        val fileName = "${shortName.replace(Regex("[\\\\/:*?\"<>|]"), "_")}.txt"
        FileUtils.saveTextAsFile(context, fileName, fullTextString())
        Toast.makeText(context, "已保存到下载/陈律文档：$fileName", Toast.LENGTH_SHORT).show()
    }

    Box(
        Modifier.fillMaxSize()
            .background(if (embedded) Color(0xFFFFFFFF) else BrandTokens.BrandPaper)
            .padding(contentPadding)
    ) {
        Column(Modifier.fillMaxSize()) {
            // 顶部标题栏（自带返回，独立/嵌入两用）
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        "《$shortName》全文",
                        fontSize = 16.sp, fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Serif,
                        maxLines = 1
                    )
                    Text(
                        "共 ${articles.size} 条 · ${full?.status ?: ""}",
                        fontSize = 10.sp, color = MaterialTheme.colorScheme.outline
                    )
                }
                Text(
                    "复制", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable { copyAll() }
                        .background(MaterialTheme.colorScheme.primaryContainer, UI_RADIUS_MD)
                        .padding(horizontal = UI_SPACE_CARD, vertical = 6.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    "导出", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable { exportTxt() }
                        .background(MaterialTheme.colorScheme.primaryContainer, UI_RADIUS_MD)
                        .padding(horizontal = UI_SPACE_CARD, vertical = 6.dp)
                )
            }

            if (full == null || articles.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("未能读取《$shortName》全文", fontSize = 13.sp, color = MaterialTheme.colorScheme.outline)
                }
            } else {
                // 章节导航：横向 chips，点击滚到该章
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    chapters.forEachIndexed { idx, (name, arts) ->
                        FilterChip(
                            selected = activeChapter == name,
                            onClick = {
                                activeChapter = name
                                scope.launch { listState.animateScrollToItem(idx) }
                            },
                            label = { Text("$name(${arts.size})", fontSize = 11.sp) }
                        )
                    }
                }

                // 条号直跳
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = jumpNo,
                        onValueChange = { jumpNo = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("输入条号，如 1254 或 第一千二百五十四条", fontSize = 11.sp) },
                        singleLine = true,
                        shape = UI_RADIUS_MD
                    )
                    Spacer(Modifier.width(6.dp))
                    Button(
                        onClick = {
                            val no = NationalLawEngine.parseArticleNo(jumpNo)
                            if (no != null) {
                                val idx = articles.indexOfFirst { it.no == no }
                                if (idx >= 0) {
                                    var offset = 0
                                    var lastChapter = ""
                                    for (i in 0 until idx) {
                                        val ch = articles[i].chapter.ifBlank { "正文" }
                                        if (ch != lastChapter) { offset++; lastChapter = ch }
                                    }
                                    val destination = offset + idx + 1
                                    activeChapter = articles[idx].chapter.ifBlank { "正文" }
                                    scope.launch { listState.animateScrollToItem(destination) }
                                }
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) { Text("跳转", fontSize = 12.sp) }
                }

                // 按章分组的正文：章标题项 + 条文项
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    chapters.forEach { (name, arts) ->
                        item(key = "chapter:$name") {
                            Text(
                                "【$name】",
                                fontSize = 13.sp, fontWeight = FontWeight.Bold,
                                color = BrandTokens.BrandRed,
                                modifier = Modifier.fillMaxWidth().padding(top = UI_SPACE_CARD, bottom = 2.dp)
                            )
                        }
                        itemsIndexed(arts, key = { _, a -> "art:${a.no}" }) { _, a ->
                            Card(
                                Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                                )
                            ) {
                                Column(Modifier.padding(UI_SPACE_CARD)) {
                                    Text(a.label, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary)
                                    Text(a.text, fontSize = 12.sp, modifier = Modifier.padding(top = 3.dp))
                                    Row(modifier = Modifier.padding(top = 6.dp)) {
                                        Text(
                                            "复制本条", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.clickable {
                                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                cm.setPrimaryClip(ClipData.newPlainText("法律条文", "《${full?.lawName ?: law}》${a.label}：\n${a.text}"))
                                                Toast.makeText(context, "已复制本条", Toast.LENGTH_SHORT).show()
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                    item { Spacer(Modifier.height(16.dp)) }
                }
            }
        }
    }
}
