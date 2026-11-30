package com.wb.mdgw.law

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.TextButton
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wb.mdgw.UI_RADIUS_MD
import com.wb.mdgw.BrandTokens

/** 尝试把「民法典1254」「刑法 第264条」「民法典第585条」解析为精确直查命中 */
private fun tryFindDirect(corpus: NationalLawCorpus, query: String): NationalEntry? {
    val q = query.trim()
    // 拆出法名部分与条号部分
    val noPart = Regex("""第?\s*([一二三四五六七八九十百千零〇两0-9]+)\s*条?$""").find(q) ?: return null
    val no = NationalLawEngine.parseArticleNo(noPart.groupValues[1]) ?: return null
    val lawPart = q.removeRange(noPart.range.start, q.length).trim().trim('第', ' ', '《', '》')
    if (lawPart.isBlank()) return null
    return NationalLawEngine.directFind(corpus, lawPart, no)
}

/**
 * 法律查询：离线法规库 + 全国法规（353 部 / 23995 条）+ 引用核验（防幻觉）+ 实务核对清单。
 * 四个 Tab：法规检索 / 引用核验 / 核对清单 / 说明。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LawSearchNewScreen(
    onBack: () -> Unit,
    embedded: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(0.dp)
) {
    val context = LocalContext.current
    val entries = remember { LawCorpusStore.entries(context) }
    val checklists = remember { LawCorpusStore.checklists(context) }
    val dataAsOf = remember { LawCorpusStore.dataAsOf(context) }
    val nationalCorpus = remember { NationalLawStore.load(context) }
    val nationalEntries = remember { NationalLawStore.entries(context) }
    val nationalAsOf = remember { NationalLawStore.dataAsOf(context) }

    var tab by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var scope by remember { mutableStateOf(StatuteEngine.Scope.ALL) }
    var starred by remember { mutableStateOf(LawCorpusStore.getStarred(context)) }
    var expandedKey by remember { mutableStateOf<String?>(null) }
    var copiedKey by remember { mutableStateOf<String?>(null) }
    // 法规检索数据源：false=精炼库（民法典+司法解释，带实务提示），true=全国法规库
    var useNational by remember { mutableStateOf(false) }
    // 全国库部门法筛选（空=全部）
    var department by remember { mutableStateOf<String?>(null) }
    // 快速定位面板：null=不显示，否则 lawName
    var directoryLaw by remember { mutableStateOf<String?>(null) }
    // 筛选区折叠：默认收起次要筛选，让首屏直接看到法条
    var filtersExpanded by remember { mutableStateOf(false) }

    val departments = remember(nationalCorpus) {
        nationalCorpus?.let { NationalLawEngine.departments(it) } ?: emptyList()
    }
    val nationalIndex = remember(nationalCorpus) {
        nationalCorpus?.let { NationalLawEngine.buildIndex(it) }
    }
    val suggestions = remember(query, nationalIndex, useNational) {
        if (useNational && nationalIndex != null && query.isNotBlank() && query.length <= 12)
            NationalLawEngine.suggestLaws(nationalIndex, query, limit = 8)
        else emptyList()
    }

    val result = remember(query, scope, starred) {
        StatuteEngine.search(entries, query, scope, starred, limit = 80)
    }
    val nationalResult = remember(query, useNational, department) {
        if (useNational && query.isNotBlank())
            NationalLawEngine.search(nationalEntries, query, limit = 80, department = department)
        else emptyList()
    }
    // 法名+条号精确直查：如「民法典 1254」/「刑法第264条」
    val directHit = remember(query, useNational, nationalCorpus) {
        if (useNational && nationalCorpus != null && query.isNotBlank())
            tryFindDirect(nationalCorpus, query) else null
    }

    fun copyText(text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("法规引文", text))
        Toast.makeText(context, "已复制到剪贴板", Toast.LENGTH_SHORT).show()
    }

    Scaffold(
        containerColor = if (embedded) Color(0xFFFFFFFF) else BrandTokens.BrandPaper,
        topBar = {
            // 嵌入 AI 助手时外层已有 TopAppBar + TabRow，这里不再画自己的标题栏，
            // 否则两层 Scaffold 的 topBar 叠在一起会把搜索框顶出可视区。
            if (!embedded) {
                Column {
                    TopAppBar(
                        title = { Text("法律查询", style = BrandTokens.BrandTopBarTitleStyle.copy(fontSize = 18.sp)) },
                        navigationIcon = {
                            IconButton(onClick = onBack) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = BrandTokens.BrandPaper)
                    )
                    LawSubTabs(tab, { tab = it }, false)
                }
            }
        }
    ) { pad ->
        // embedded：只用外层传进来的 contentPadding（已含状态栏+TopAppBar+TabRow 高度）；
        // 独立页：用本 Scaffold 的 pad。二者不可叠加，否则顶部会多出一条空白。
        Column(Modifier.fillMaxSize().padding(if (embedded) contentPadding else pad)) {
        // 嵌入模式：子 Tab 放进内容区顶部，避免与外层 TabRow 重叠
        if (embedded) LawSubTabs(tab, { tab = it }, true)
        when (tab) {
            0 -> {
                // 搜索框固定在顶部；筛选区与结果统一放进下方列表，键盘弹出时不会被挤出屏幕
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    placeholder = { Text("法名+条号直查 / 关键词，如 民法典1254、违约金", fontSize = 12.sp) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    trailingIcon = {
                        if (query.isNotBlank()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Default.Close, contentDescription = "清空", modifier = Modifier.size(16.dp))
                            }
                        }
                    },
                    singleLine = true,
                    shape = UI_RADIUS_MD
                )

                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    item {
                        // 数据源切换 + 更多筛选开关（收起次要筛选，首屏直接看到法条）
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Row(
                                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                FilterChip(
                                    selected = !useNational,
                                    onClick = { useNational = false; department = null; directoryLaw = null },
                                    label = { Text("精选 ${entries.size}（含实务提示）", fontSize = 11.sp) }
                                )
                                FilterChip(
                                    selected = useNational,
                                    onClick = { useNational = true; directoryLaw = null },
                                    enabled = nationalCorpus != null,
                                    label = { Text("全国法规 ${nationalCorpus?.articleCount ?: 0}", fontSize = 11.sp) }
                                )
                            }
                            TextButton(
                                onClick = { filtersExpanded = !filtersExpanded },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Icon(
                                    if (filtersExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                    contentDescription = null, modifier = Modifier.size(16.dp)
                                )
                                Text(if (filtersExpanded) "收起" else "更多", fontSize = 11.sp)
                            }
                        }
                    }

                    item {
                        // 部门法分类：始终展示；在精选库下点击会自动切到全国库
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FilterChip(
                                selected = department == null,
                                onClick = { department = null; directoryLaw = null },
                                label = { Text("全部部门", fontSize = 11.sp) }
                            )
                            departments.forEach { dep ->
                                FilterChip(
                                    selected = department == dep,
                                    onClick = {
                                        department = if (department == dep) null else dep
                                        directoryLaw = null
                                        if (department != null) useNational = true
                                    },
                                    label = { Text(dep, fontSize = 11.sp) }
                                )
                            }
                        }
                    }

                    if (filtersExpanded) {
                    item {
                        // 快速定位：按法律浏览目录
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("目录浏览：", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                            val dirLaws = remember(department, nationalCorpus) {
                                nationalCorpus?.laws?.filter { department == null || it.lawDepartment == department }
                                    ?.map { it.lawName } ?: emptyList()
                            }
                            if (dirLaws.isEmpty()) {
                                Text("（法规库未加载）", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                            }
                            dirLaws.take(30).forEach { lawName ->
                                Text(
                                    lawName.removePrefix("中华人民共和国"),
                                    fontSize = 11.sp, color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.clickable { directoryLaw = lawName; useNational = true }
                                        .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(10.dp))
                                        .padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }
                    }

                    if (filtersExpanded && !useNational) {
                        item {
                            // 分类筛选 chips（精选库）
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                StatuteEngine.Scope.entries.forEach { sc ->
                                    FilterChip(
                                        selected = scope == sc,
                                        onClick = { scope = sc },
                                        label = {
                                            Text(
                                                when (sc) {
                                                    StatuteEngine.Scope.ALL -> "全部 ${entries.size}"
                                                    StatuteEngine.Scope.CIVIL -> "民法典 1260"
                                                    StatuteEngine.Scope.STARRED -> "⭐ 常看法条 ${starred.size}"
                                                    else -> sc.label
                                                },
                                                fontSize = 11.sp
                                            )
                                        }
                                    )
                                }
                            }
                        }
                        item {
                            // 高频速跳
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 2.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("高频速跳：", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                                StatuteEngine.QUICK_JUMPS.forEach { (q, label) ->
                                    Text(
                                        label, fontSize = 11.sp, color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.clickable { scope = StatuteEngine.Scope.ALL; query = q }
                                            .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(10.dp))
                                            .padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                        }
                    }

                    if (suggestions.isNotEmpty()) {
                        item {
                            // 法名联想
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 2.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("联想：", fontSize = 11.sp, color = MaterialTheme.colorScheme.tertiary)
                                suggestions.forEach { name ->
                                    Text(
                                        name.removePrefix("中华人民共和国"), fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.clickable { directoryLaw = name; query = "" }
                                            .background(MaterialTheme.colorScheme.tertiaryContainer, RoundedCornerShape(10.dp))
                                            .padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                        }
                    }

                    if (directoryLaw != null && nationalCorpus != null) {
                        item {
                            // 目录浏览面板
                            val chapters = remember(directoryLaw) {
                                NationalLawEngine.chapters(nationalCorpus, directoryLaw!!)
                            }
                            Card(
                                Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f))
                            ) {
                                Column(Modifier.padding(10.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("目录：${directoryLaw!!.removePrefix("中华人民共和国")}",
                                            fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                        IconButton(onClick = { directoryLaw = null }, modifier = Modifier.size(24.dp)) {
                                            Icon(Icons.Default.Close, contentDescription = "关闭目录")
                                        }
                                    }
                                    chapters.take(40).forEach { ch ->
                                        Text("${ch.name} · 第${ch.firstArticleNo}条起（${ch.articleCount}条）",
                                            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.fillMaxWidth().clickable {
                                                query = directoryLaw!! + " " + ch.firstArticleNo
                                                directoryLaw = null
                                            }.padding(vertical = 4.dp))
                                    }
                                }
                            }
                        }
                    }

                    if (directHit != null) {
                        item {
                            // 精确直查命中
                            Card(
                                Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f))
                            ) {
                                Column(Modifier.padding(10.dp)) {
                                    Text("🎯 精确命中", fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary)
                                    Text("《${directHit.shortName}》${directHit.articleLabel}",
                                        fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    Text(directHit.text, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                                    Text("复制引文", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.clickable {
                                            copyText("《${directHit.lawName}》${directHit.articleLabel}：\n${directHit.text}")
                                        }.padding(top = 6.dp))
                                }
                            }
                        }
                    }

                    if (!useNational && (result.uncollectedNotice.isNotBlank() || result.clauseNotice.isNotBlank())) {
                        item {
                            Text(
                                result.uncollectedNotice.ifBlank { result.clauseNotice },
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.tertiaryContainer, RoundedCornerShape(6.dp))
                                    .padding(8.dp)
                            )
                        }
                    }

                    item {
                        Text(
                            if (useNational)
                                "共 ${nationalResult.size} 条${if (nationalResult.size >= 80) "（仅显示前 80）" else ""} · 全国法规库截至 $nationalAsOf"
                            else
                                "共 ${result.hits.size} 条${if (result.hits.size >= 80) "（仅显示前 80）" else ""} · 语料核验截至 $dataAsOf",
                            fontSize = 11.sp, color = MaterialTheme.colorScheme.outline,
                            modifier = Modifier.padding(vertical = 2.dp)
                        )
                    }

                    if (useNational) {
                        if (query.isNotBlank() && nationalResult.isEmpty() && directHit == null) {
                            item {
                                Text("未找到相关条文，试试更短的关键词、切换部门法或清空筛选。",
                                    fontSize = 12.sp, color = MaterialTheme.colorScheme.outline,
                                    modifier = Modifier.fillMaxWidth().padding(12.dp))
                            }
                        }
                        items(nationalResult, key = { it.entry.key }) { hit ->
                            NationalStatuteCard(
                                entry = hit.entry,
                                expanded = expandedKey == hit.entry.key,
                                onToggleExpand = { expandedKey = if (expandedKey == hit.entry.key) null else hit.entry.key },
                                onCopy = { copyText("《${hit.entry.lawName}》${hit.entry.articleLabel}：\n${hit.entry.text}") }
                            )
                        }
                    } else {
                        if (query.isNotBlank() && result.hits.isEmpty()) {
                            item {
                                Text("未找到相关条文，试试关键词或切换部门法。",
                                    fontSize = 12.sp, color = MaterialTheme.colorScheme.outline,
                                    modifier = Modifier.fillMaxWidth().padding(12.dp))
                            }
                        }
                        items(result.hits, key = { it.key }) { entry ->
                            StatuteCard(
                                entry = entry,
                                expanded = expandedKey == entry.key,
                                starred = entry.key in starred,
                                copied = copiedKey == entry.key,
                                onToggleExpand = { expandedKey = if (expandedKey == entry.key) null else entry.key },
                                onToggleStar = { starred = LawCorpusStore.toggleStarred(context, entry.key) },
                                onCopy = { withMeta ->
                                    copyText(StatuteEngine.citation(entry, withMeta, dataAsOf))
                                    copiedKey = entry.key
                                }
                            )
                        }
                    }
                    item { Spacer(Modifier.height(16.dp)) }
                }
            }

            1 -> CitationVerifyTab(nationalCorpus, nationalAsOf)
            2 -> ChecklistsTab(checklists)
            3 -> AboutTab(entries.size, dataAsOf, nationalCorpus?.articleCount ?: 0, nationalAsOf)
        }
        }
    }
}

/** 法规检索的四个子 Tab（独立出来，便于独立页与嵌入页复用且位置可控） */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LawSubTabs(selected: Int, onSelect: (Int) -> Unit, embedded: Boolean) {
    PrimaryTabRow(
        selectedTabIndex = selected,
        containerColor = if (embedded) Color(0xFFFFFFFF) else BrandTokens.BrandPaper
    ) {
        Tab(selected = selected == 0, onClick = { onSelect(0) }, text = { Text("法规检索") })
        Tab(selected = selected == 1, onClick = { onSelect(1) }, text = { Text("引用核验") })
        Tab(selected = selected == 2, onClick = { onSelect(2) }, text = { Text("核对清单") })
        Tab(selected = selected == 3, onClick = { onSelect(3) }, text = { Text("说明") })
    }
}

@Composable
private fun StatuteCard(
    entry: StatuteEntry,
    expanded: Boolean,
    starred: Boolean,
    copied: Boolean,
    onToggleExpand: () -> Unit,
    onToggleStar: () -> Unit,
    onCopy: (Boolean) -> Unit
) {
    Column(
        Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
            .clickable(onClick = onToggleExpand)
            .padding(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "《${entry.lawTitle}》${entry.articleLabel}",
                fontSize = 13.sp, fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onToggleStar, modifier = Modifier.size(28.dp)) {
                Icon(
                    Icons.Default.Star, contentDescription = "收藏",
                    tint = if (starred) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        if (entry.breadcrumb.isNotBlank()) {
            Text(entry.breadcrumb, fontSize = 10.sp, color = MaterialTheme.colorScheme.outline,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (entry.summary.isNotBlank()) {
            Text(entry.summary, fontSize = 11.sp, color = MaterialTheme.colorScheme.secondary,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(
            entry.text, fontSize = 12.sp,
            maxLines = if (expanded) Int.MAX_VALUE else 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp)
        )

        if (expanded) {
            if (entry.litTips.isNotEmpty()) {
                Text("诉讼实务提示", fontSize = 11.sp, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.padding(top = 8.dp))
                entry.litTips.forEach { Text("· $it", fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp)) }
            }
            if (entry.nonLitTips.isNotEmpty()) {
                Text("非诉审查提示", fontSize = 11.sp, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.padding(top = 6.dp))
                entry.nonLitTips.forEach { Text("· $it", fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp)) }
            }
            if (entry.interpRefs.isNotEmpty()) {
                Text("配套司法解释（${entry.interpRefs.size}）", fontSize = 11.sp, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.padding(top = 6.dp))
                entry.interpRefs.forEach {
                    Text("· ${it.docTitle} ${it.label}：${it.snippet}", fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(top = 2.dp))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                Text("复制引文", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable { onCopy(false) }
                        .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp))
                Text(if (copied) "已复制✓" else "规范引注", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable { onCopy(true) }
                        .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp))
            }
        }
    }
}

@Composable
private fun ChecklistsTab(checklists: List<PracticeChecklist>) {
    var selected by remember { mutableIntStateOf(0) }
    val current = checklists.getOrNull(selected)
    val context = LocalContext.current
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            checklists.forEachIndexed { idx, c ->
                FilterChip(
                    selected = selected == idx,
                    onClick = { selected = idx },
                    label = { Text(c.tag, fontSize = 11.sp) }
                )
            }
        }
        if (current == null) {
            Text("暂无核对清单", modifier = Modifier.padding(16.dp))
            return
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
            Text(current.title, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text(current.subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(top = 4.dp))
            Spacer(Modifier.height(8.dp))
            current.sections.forEach { sec ->
                Text(sec.heading, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 10.dp))
                sec.items.forEachIndexed { i, item ->
                    Row(modifier = Modifier.padding(top = 6.dp)) {
                        Text("${i + 1}. ", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                        Text(item, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                "复制全部核查项",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clickable {
                    val text = buildString {
                        append("【${current.title}】\n")
                        current.sections.forEach { sec ->
                            append("\n${sec.heading}\n")
                            sec.items.forEachIndexed { i, it -> append("${i + 1}. $it\n") }
                        }
                    }
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("核对清单", text))
                    Toast.makeText(context, "已复制核对清单", Toast.LENGTH_SHORT).show()
                }.background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(6.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            )
            Spacer(Modifier.height(20.dp))
        }
    }
}

/** 全国法规卡片（与精选库卡片同语言，但不带实务提示/收藏） */
@Composable
private fun NationalStatuteCard(
    entry: NationalEntry,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onCopy: () -> Unit
) {
    Column(
        Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
            .clickable(onClick = onToggleExpand)
            .padding(10.dp)
    ) {
        Text(
            "《${entry.shortName}》${entry.articleLabel}",
            fontSize = 13.sp, fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
        if (entry.chapter.isNotBlank()) {
            Text(entry.chapter, fontSize = 10.sp, color = MaterialTheme.colorScheme.outline,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(modifier = Modifier.padding(top = 2.dp)) {
            Text(entry.department, fontSize = 10.sp, color = MaterialTheme.colorScheme.outline)
            Spacer(Modifier.width(8.dp))
            Text(entry.status, fontSize = 10.sp, color = MaterialTheme.colorScheme.tertiary)
        }
        Text(
            entry.text, fontSize = 12.sp,
            maxLines = if (expanded) Int.MAX_VALUE else 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp)
        )
        if (expanded) {
            Text("复制引文", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clickable(onClick = onCopy)
                    .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .padding(top = 2.dp))
        }
    }
}

/** 引用核验：把一段文字里的《法》第N条逐条核验，列出不存在/编造的引用 */
@Composable
private fun CitationVerifyTab(corpus: NationalLawCorpus?, dataAsOf: String) {
    var text by remember { mutableStateOf("") }
    var report by remember { mutableStateOf<CitationReport?>(null) }
    var expanded by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
        Text("引用核验 · 防幻觉", fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Text(
            "粘贴法律分析或文书草稿，自动抽取其中《法律》第 N 条并逐条核验是否存在、是否已废止。",
            fontSize = 11.sp, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(top = 4.dp)
        )
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp).heightIn(min = 130.dp),
            placeholder = { Text("例：依据《民法典》第1254条与《刑法》第264条……", fontSize = 12.sp) },
            shape = UI_RADIUS_MD
        )
        Row(modifier = Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "开始核验",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.clickable {
                    report = if (corpus == null || text.isBlank()) null
                    else NationalLawEngine.checkText(corpus, text)
                    expanded = null
                }.background(MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp))
                    .padding(horizontal = 16.dp, vertical = 7.dp)
            )
            if (text.isNotBlank()) {
                Text("清空", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.clickable { text = ""; report = null }
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(6.dp))
                        .padding(horizontal = 12.dp, vertical = 7.dp))
            }
        }

        report?.let { r ->
            Spacer(Modifier.height(12.dp))
            Text(
                "共 ${r.total} 条引用 · ✅ 有效 ${r.valid} · ⚠ 无效 ${r.invalid}",
                fontSize = 13.sp, fontWeight = FontWeight.Bold,
                color = if (r.invalid > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
            )
            if (r.invalid > 0) {
                Text(
                    "编造/不存在的引用：${r.invalidCitations.joinToString("、")}",
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.fillMaxWidth()
                        .background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(6.dp))
                        .padding(8.dp).padding(top = 6.dp)
                )
            }
            r.details.forEach { d ->
                val key = d.citation
                Column(
                    Modifier.fillMaxWidth().padding(top = 8.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
                        .clickable { expanded = if (expanded == key) null else key }
                        .padding(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (d.verified) "✅" else "⚠", fontSize = 14.sp,
                            modifier = Modifier.padding(end = 6.dp)
                        )
                        Text(d.citation, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                            color = if (d.verified) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f))
                    }
                    Text(d.message, fontSize = 11.sp, color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(top = 3.dp))
                    if (expanded == key && d.articleText.isNotBlank()) {
                        Text("【${d.chapter}】", fontSize = 10.sp, color = MaterialTheme.colorScheme.outline,
                            modifier = Modifier.padding(top = 6.dp))
                        Text(d.articleText, fontSize = 11.sp, modifier = Modifier.padding(top = 3.dp))
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
        Text("语料库截至 $dataAsOf · 以国家法律法规数据库 flk.npc.gov.cn 现行有效文本为准",
            fontSize = 10.sp, color = MaterialTheme.colorScheme.outline)
    }
}

@Composable
private fun AboutTab(entries: Int, dataAsOf: String, nationalCount: Int, nationalAsOf: String) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("法律查询 · 离线法规库", fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        listOf(
            "离线收录 $entries 条法规：民法典 1260 条 + 40 份民商事核心司法解释。",
            "全国法规库收录 $nationalCount 条现行条文（353 部法律，截至 $nationalAsOf），来自 china-law-mcp（MIT）：github.com/thu-lawyer/china-law-mcp。",
            "引用核验：粘贴任意文本，自动抽取《法》第N条逐条核验，列出编造或不存在的引用——防止 AI 幻觉。",
            "支持简称：民法典、刑法、消保法、劳动合同法、个保法等 300+ 别名。",
            "支持自然检索式：585、第五百八十五条、民法典第585条、民法典 第1165条 第2款。",
            "严格禁止未收录法规的母法静默替代（如查「刑法第264条」不会返回民法典条文）。",
            "⭐ 常看法条收藏本地保存，默认收藏 585/561/577/1195。",
            "规范引注附带文号、核验日期与国家法律法规数据库（flk.npc.gov.cn）核对提示。",
            "核对清单共 6 套，覆盖立案保全、执行回款、行政诉讼、刑事辩护、刑拘 37 天与年度合规。",
            "语料核验截至 $dataAsOf。法规以国家法律法规数据库现行有效文本为准。"
        ).forEach {
            Text("· $it", fontSize = 12.sp, modifier = Modifier.padding(bottom = 8.dp))
        }
    }
}
