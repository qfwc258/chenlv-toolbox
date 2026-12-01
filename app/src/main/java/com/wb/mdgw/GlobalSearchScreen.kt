package com.wb.mdgw

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wb.mdgw.elementdoc.SpcCorpusStore
import com.wb.mdgw.notes.NoteHtml
import com.wb.mdgw.notes.NoteStore
import com.wb.mdgw.notes.ScheduleStore

/**
 * 全局搜索：一个入口搜功能、113 份要素式文书、便签 / 日程、最近文件，
 * 法律查询不在本地建索引，直接带关键词跳转。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GlobalSearchScreen(
    features: List<GlobalSearchItem>,
    onBack: () -> Unit,
    onPick: (GlobalSearchItem) -> Unit
) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }

    // 本地索引只在首次进入时构建：语料有内存缓存，便签/日程/最近文件量小
    val allItems = remember {
        buildList {
            addAll(features)
            SpcCorpusStore.load(context).templates.forEach { t ->
                add(GlobalSearchItem(
                    kind = "template",
                    title = t.displayName.ifBlank { t.docTitle.ifBlank { t.causeName } },
                    subtitle = listOf(t.domainName, t.docTitle, t.causeName).filter { it.isNotBlank() }.distinct().joinToString(" · "),
                    target = t.id,
                    section = "要素式文书"
                ))
            }
            NoteStore.load(context).forEach { n ->
                add(GlobalSearchItem(
                    kind = "note",
                    title = n.title.ifBlank { "无标题便签" },
                    subtitle = NoteHtml.plainText(n.content, 80),
                    target = n.id,
                    section = "便签 / 日程"
                ))
            }
            ScheduleStore.load(context).forEach { s ->
                add(GlobalSearchItem(
                    kind = "schedule",
                    title = s.title.ifBlank { "无标题日程" },
                    subtitle = s.note.take(80),
                    target = s.id,
                    section = "便签 / 日程"
                ))
            }
            listOf(RecentFile.KIND_WORD, RecentFile.KIND_PDF, RecentFile.KIND_TABLEFORM).forEach { kind ->
                RecentFilesStore.list(context, kind).forEach { f ->
                    add(GlobalSearchItem(
                        kind = "recent",
                        title = f.name,
                        subtitle = f.subtitle,
                        target = f.uri,
                        section = "最近文件"
                    ))
                }
            }
        }
    }

    val results = remember(query, allItems) {
        val kw = query.trim()
        val base = allItems.filter { it.matches(kw) }
        if (kw.isBlank()) {
            // 空关键词只展示功能入口，避免一进来就是几百条
            base.filter { it.section == "功能" }
        } else {
            val withLaw = base + GlobalSearchItem(
                kind = "law_query",
                title = "在法律查询中搜索「$kw」",
                subtitle = "跳转到法律法规全文检索",
                target = kw,
                section = "法律查询"
            )
            withLaw.sortedForDisplay(kw)
        }
    }

    Scaffold(
        containerColor = BrandTokens.BrandPaper,
        topBar = {
            TopAppBar(
                title = { Text("全局搜索", style = BrandTokens.BrandTopBarTitleStyle.copy(fontSize = BrandTokens.TYPE_TITLE_SP.sp)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = BrandTokens.BrandTopAppBarColors
            )
        }
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(horizontal = UI_SPACE_MD)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(vertical = UI_SPACE_SM),
                placeholder = { Text("搜功能、文书、便签、日程、文件…", fontSize = 13.sp) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                trailingIcon = {
                    if (query.isNotEmpty()) IconButton(onClick = { query = "" }) {
                        Icon(Icons.Default.Close, contentDescription = "清空")
                    }
                },
                singleLine = true,
                shape = UI_RADIUS_MD
            )

            if (results.isEmpty()) {
                Column(Modifier.fillMaxWidth().padding(top = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("没有匹配结果", fontSize = 13.sp, color = MaterialTheme.colorScheme.outline)
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(UI_SPACE_XS)) {
                    var lastSection = ""
                    results.forEach { item ->
                        if (item.section != lastSection) {
                            lastSection = item.section
                            item(key = "h_$lastSection") {
                                Text(
                                    lastSection,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(top = UI_SPACE_SM, bottom = UI_SPACE_XS)
                                )
                            }
                        }
                        item(key = "${item.kind}_${item.target}_${item.title}") {
                            Column(
                                Modifier.fillMaxWidth().clickable { onPick(item) }.padding(vertical = UI_SPACE_SM, horizontal = UI_SPACE_XS)
                            ) {
                                Text(item.title, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (item.subtitle.isNotBlank()) {
                                    Text(item.subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.outline,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                    item { Spacer(Modifier.size(48.dp)) }
                }
            }
        }
    }
}
