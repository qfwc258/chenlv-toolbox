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
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.Composable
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
import com.wb.mdgw.BrandTokens
import com.wb.mdgw.UI_RADIUS_MD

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
    contentPadding: PaddingValues = PaddingValues(0.dp),
    initialQuery: String = "",
    registerNestedBack: ((() -> Boolean)?) -> Unit = {}
) {
    val context = LocalContext.current
    // 管理页保存自建法规后 revision +1，强制重建语料与索引
    var revision by remember { mutableIntStateOf(0) }
    val checklists = remember { LawCorpusStore.checklists(context) }
    val nationalCorpus = remember(revision) { NationalLawStore.load(context) }
    val nationalEntries = remember(revision) { NationalLawStore.entries(context) }
    val nationalAsOf = remember(revision) { NationalLawStore.dataAsOf(context) }
    val customLawNames = remember(revision) { UserLawMerge.customLawNames(UserLawStore.load(context)) }
    var showManager by remember { mutableStateOf(false) }

    var tab by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf(initialQuery) }
    var expandedKey by remember { mutableStateOf<String?>(null) }
    // 全国库部门法筛选（空=全部）——法律查询始终只检索全国法规库
    var department by remember { mutableStateOf<String?>(null) }
    // 快速定位面板：null=不显示，否则 lawName
    var directoryLaw by remember { mutableStateOf<String?>(null) }
    // 筛选区折叠：默认收起次要筛选，让首屏直接看到法条
    var filtersExpanded by remember { mutableStateOf(false) }
    // 全文阅读：null=不显示，否则为法名（含初始章节）
    data class FullTextTarget(val law: String, val chapter: String?)
    var fullTextTarget by remember { mutableStateOf<FullTextTarget?>(null) }

    // 统一返回：全文阅读 / 法规管理 / 快速定位面板逐层回退，系统返回键与顶栏一致
    val handleBack: () -> Boolean = {
        when {
            fullTextTarget != null -> { fullTextTarget = null; true }
            showManager -> { showManager = false; true }
            directoryLaw != null -> { directoryLaw = null; true }
            else -> false // 顶层，交还全局返回主页
        }
    }
    val currentBack by rememberUpdatedState(handleBack)
    DisposableEffect(registerNestedBack) {
        registerNestedBack { currentBack() }
        onDispose { registerNestedBack(null) }
    }

    val departments = remember(nationalCorpus) {
        nationalCorpus?.let { NationalLawEngine.departments(it) } ?: emptyList()
    }
    val nationalIndex = remember(nationalCorpus) {
        nationalCorpus?.let { NationalLawEngine.buildIndex(it) }
    }
    val suggestions = remember(query, nationalIndex) {
        if (nationalIndex != null && query.isNotBlank() && query.length <= 12)
            NationalLawEngine.suggestLaws(nationalIndex, query, limit = 8)
        else emptyList()
    }

    val nationalResult = remember(query, department) {
        if (query.isNotBlank())
            NationalLawEngine.search(nationalEntries, query, limit = 80, department = department)
        else emptyList()
    }
    // 法名+条号精确直查：如「民法典 1254」/「刑法第264条」
    val directHit = remember(query, nationalCorpus) {
        if (nationalCorpus != null && query.isNotBlank())
            tryFindDirect(nationalCorpus, query) else null
    }

    // 目录浏览（竖向）：当前部门法下的全部法律名称
    val dirLaws = remember(department, nationalCorpus) {
        nationalCorpus?.laws
            ?.filter { department == null || it.lawDepartment == department }
            ?.map { it.lawName to it.articles.size }
            ?: emptyList()
    }

    fun copyText(text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("法规引文", text))
        Toast.makeText(context, "已复制到剪贴板", Toast.LENGTH_SHORT).show()
    }

    // 全文页覆盖整个查询内容区，避免两个 TopAppBar 叠加
    val target = fullTextTarget
    if (target != null && nationalCorpus != null) {
        LawFullTextScreen(
            corpus = nationalCorpus,
            law = target.law,
            onBack = { fullTextTarget = null },
            embedded = embedded,
            contentPadding = contentPadding,
            initialChapter = target.chapter
        )
        return
    }

    Scaffold(
        containerColor = BrandTokens.BrandPaper,
        topBar = {
            // 嵌入 AI 助手时外层已有 TopAppBar + TabRow，这里不再画自己的标题栏，
            // 否则两层 Scaffold 的 topBar 叠在一起会把搜索框顶出可视区。
            if (!embedded) {
                Column {
                    TopAppBar(
                        title = { Text("法律查询", style = BrandTokens.BrandTopBarTitleStyle.copy(fontSize = BrandTokens.TYPE_TITLE_SP.sp)) },
                        navigationIcon = {
                            IconButton(onClick = onBack) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                            }
                        },
                        actions = {
                            TextButton(onClick = { showManager = true }) {
                                Icon(Icons.Default.AccountBalance, contentDescription = null,
                                    modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(4.dp))
                                Text("法规管理", fontSize = 12.sp)
                            }
                        },
                        colors = BrandTokens.BrandTopAppBarColors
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
        if (embedded) {
            LawSubTabs(tab, { tab = it }, true)
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = { showManager = true }) {
                    Icon(Icons.Default.AccountBalance, contentDescription = null,
                        modifier = Modifier.size(14.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("法规管理", fontSize = 11.sp)
                }
            }
        }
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
                        // 全国法规库库容 + 更多筛选开关
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "全国法规库 ${nationalCorpus?.articleCount ?: 0} 条 · ${nationalCorpus?.lawCount ?: 0} 部法律",
                                fontSize = 11.sp, color = MaterialTheme.colorScheme.outline,
                                modifier = Modifier.weight(1f)
                            )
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
                        // 部门法分类：全国库筛选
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
                                    },
                                    label = { Text(dep, fontSize = 11.sp) }
                                )
                            }
                        }
                    }

                    if (filtersExpanded) {
                    item {
                        // 快速定位：按法律浏览目录（竖向列表，显示当前部门全部法律）
                        Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                            Text("目录浏览：", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                            if (dirLaws.isEmpty()) {
                                Text("（法规库未加载）", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                            } else {
                                Column(
                                    Modifier.fillMaxWidth().heightIn(max = 220.dp)
                                        .background(
                                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                                            UI_RADIUS_MD
                                        )
                                        .verticalScroll(rememberScrollState())
                                        .padding(4.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    dirLaws.forEach { (lawName, count) ->
                                        Row(
                                            Modifier.fillMaxWidth()
                                                .background(
                                                    if (directoryLaw == lawName)
                                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                                                    else Color.Transparent,
                                                    UI_RADIUS_MD
                                                )
                                                .clickable { directoryLaw = lawName }
                                                .padding(horizontal = 8.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                lawName.removePrefix("中华人民共和国"),
                                                fontSize = 11.sp, color = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text("$count 条", fontSize = 10.sp, color = MaterialTheme.colorScheme.outline)
                                        }
                                    }
                                }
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
                                            .background(MaterialTheme.colorScheme.tertiaryContainer, UI_RADIUS_MD)
                                            .padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                        }
                    }

                    if (directoryLaw != null && nationalCorpus != null) {
                        item {
                            // 章节目录面板
                            val chapters = remember(directoryLaw) {
                                NationalLawEngine.chapters(nationalCorpus, directoryLaw!!)
                            }
                            Card(
                                Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f))
                            ) {
                                Column(Modifier.padding(UI_SPACE_CARD)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("目录：${directoryLaw!!.removePrefix("中华人民共和国")}",
                                            fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                        // 全文按钮：直接进全文阅读
                                        Text(
                                            "全文", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.clickable {
                                                fullTextTarget = FullTextTarget(directoryLaw!!, null)
                                            }.background(MaterialTheme.colorScheme.primaryContainer, UI_RADIUS_MD)
                                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        IconButton(onClick = { directoryLaw = null }, modifier = Modifier.size(24.dp)) {
                                            Icon(Icons.Default.Close, contentDescription = "关闭目录")
                                        }
                                    }
                                    chapters.take(40).forEach { ch ->
                                        Text("${ch.name} · 第${ch.firstArticleNo}条起（${ch.articleCount}条）",
                                            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.fillMaxWidth().clickable {
                                                // 进全文并定位到该章节
                                                fullTextTarget = FullTextTarget(directoryLaw!!, ch.name)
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
                                Column(Modifier.padding(UI_SPACE_CARD)) {
                                    Text("🎯 精确命中", fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary)
                                    Text("《${directHit.shortName}》${directHit.articleLabel}",
                                        fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    Text(directHit.text, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                                    Row(modifier = Modifier.padding(top = 6.dp)) {
                                        Text("复制引文", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.clickable {
                                                copyText("《${directHit.lawName}》${directHit.articleLabel}：\n${directHit.text}")
                                            }.background(MaterialTheme.colorScheme.primaryContainer, UI_RADIUS_MD)
                                                .padding(horizontal = 8.dp, vertical = 4.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text("全文", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.clickable {
                                                fullTextTarget = FullTextTarget(directHit.lawName, null)
                                            }.background(MaterialTheme.colorScheme.primaryContainer, UI_RADIUS_MD)
                                                .padding(horizontal = 8.dp, vertical = 4.dp))
                                    }
                                }
                            }
                        }
                    }

                    item {
                        Text(
                            "共 ${nationalResult.size} 条${if (nationalResult.size >= 80) "（仅显示前 80）" else ""} · 全国法规库截至 $nationalAsOf",
                            fontSize = 11.sp, color = MaterialTheme.colorScheme.outline,
                            modifier = Modifier.padding(vertical = 2.dp)
                        )
                    }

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
                            onCopy = { copyText("《${hit.entry.lawName}》${hit.entry.articleLabel}：\n${hit.entry.text}") },
                            onFullText = { fullTextTarget = FullTextTarget(hit.entry.lawName, null) }
                        )
                    }
                    item { Spacer(Modifier.height(16.dp)) }
                }
            }

            1 -> CitationVerifyTab(nationalCorpus, nationalAsOf, customLawNames)
            2 -> ChecklistsTab(checklists)
            3 -> AboutTab(nationalCorpus?.articleCount ?: 0, nationalAsOf, customLawNames.size,
                onOpenManager = { showManager = true })
        }
        }
    }

    if (showManager) {
        UserLawManagerScreen(
            onBack = { showManager = false },
            onChanged = { revision++ }
        )
    }
}

/** 法规检索的四个子 Tab（独立出来，便于独立页与嵌入页复用且位置可控） */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LawSubTabs(selected: Int, onSelect: (Int) -> Unit, embedded: Boolean) {
    PrimaryTabRow(
        selectedTabIndex = selected,
        containerColor = BrandTokens.BrandPaper
    ) {
        Tab(selected = selected == 0, onClick = { onSelect(0) }, text = { Text("法规检索") })
        Tab(selected = selected == 1, onClick = { onSelect(1) }, text = { Text("引用核验") })
        Tab(selected = selected == 2, onClick = { onSelect(2) }, text = { Text("核对清单") })
        Tab(selected = selected == 3, onClick = { onSelect(3) }, text = { Text("说明") })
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
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = UI_SPACE_CARD))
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
                }.background(MaterialTheme.colorScheme.primaryContainer, UI_RADIUS_MD)
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            )
            Spacer(Modifier.height(20.dp))
        }
    }
}

/** 全国法规卡片：展开显示全文（单条），可复制引文、进入整部法律全文 */
@Composable
private fun NationalStatuteCard(
    entry: NationalEntry,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onCopy: () -> Unit,
    onFullText: () -> Unit
) {
    Column(
        Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f), UI_RADIUS_MD)
            .clickable(onClick = onToggleExpand)
            .padding(UI_SPACE_CARD)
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
            Row(modifier = Modifier.padding(top = 6.dp)) {
                Text("复制引文", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable(onClick = onCopy)
                        .background(MaterialTheme.colorScheme.primaryContainer, UI_RADIUS_MD)
                        .padding(horizontal = 8.dp, vertical = 4.dp))
                Spacer(Modifier.width(8.dp))
                Text("查看全文", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable(onClick = onFullText)
                        .background(MaterialTheme.colorScheme.primaryContainer, UI_RADIUS_MD)
                        .padding(horizontal = 8.dp, vertical = 4.dp))
            }
        }
    }
}

/** 引用核验：把一段文字里的《法》第N条逐条核验，列出不存在/编造的引用 */
@Composable
private fun CitationVerifyTab(corpus: NationalLawCorpus?, dataAsOf: String, customLawNames: Set<String>) {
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
            modifier = Modifier.fillMaxWidth().padding(top = UI_SPACE_CARD).heightIn(min = 130.dp),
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
                }.background(MaterialTheme.colorScheme.primary, UI_RADIUS_MD)
                    .padding(horizontal = 16.dp, vertical = 7.dp)
            )
            if (text.isNotBlank()) {
                Text("清空", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.clickable { text = ""; report = null }
                        .background(MaterialTheme.colorScheme.surfaceVariant, UI_RADIUS_MD)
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
                        .background(MaterialTheme.colorScheme.errorContainer, UI_RADIUS_MD)
                        .padding(8.dp).padding(top = 6.dp)
                )
            }
            r.details.forEach { d ->
                val key = d.citation
                Column(
                    Modifier.fillMaxWidth().padding(top = 8.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f), UI_RADIUS_MD)
                        .clickable { expanded = if (expanded == key) null else key }
                        .padding(UI_SPACE_CARD)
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
                    if (d.verified && d.resolvedLaw in customLawNames) {
                        Text("自定义法规 · 非官方现行文本", fontSize = BrandTokens.TYPE_BADGE_SP.sp, color = BrandTokens.BrandBronze,
                            modifier = Modifier.padding(top = 3.dp))
                    }
                    if (expanded == key && d.articleText.isNotBlank()) {
                        Text("【${d.chapter}】", fontSize = 10.sp, color = MaterialTheme.colorScheme.outline,
                            modifier = Modifier.padding(top = 6.dp))
                        Text(d.articleText, fontSize = 11.sp, modifier = Modifier.padding(top = 3.dp))
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
        Text(
            "语料库截至 $dataAsOf · 内置法规以 flk.npc.gov.cn 现行有效文本为准；自定义法规由用户录入，不代表官方文本",
            fontSize = 10.sp, color = MaterialTheme.colorScheme.outline
        )
    }
}

@Composable
private fun AboutTab(nationalCount: Int, nationalAsOf: String, customCount: Int,
                     onOpenManager: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("法律查询 · 全国法规库", fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        listOf(
            "搜索仅检索全国法规库：$nationalCount 条条文（截至 $nationalAsOf），内置 353 部法律，另含 $customCount 部用户自建法规。",
            "数据来源 china-law-mcp（MIT）：github.com/thu-lawyer/china-law-mcp，底层为国家法律法规数据库现行条文快照。",
            "引用核验：粘贴任意文本，自动抽取《法》第N条逐条核验，列出编造或不存在的引用——防止 AI 幻觉。",
            "支持简称：民法典、刑法、消保法、劳动合同法、个保法等 300+ 别名。",
            "支持自然检索式：585、第五百八十五条、民法典第585条、民法典 第1165条 第2款、刑法263条。",
            "快速定位：按部门法筛选，或点「更多」按法律名称竖向浏览目录、查看章节、进入全文阅读。",
            "全文阅读：整部法律按章分组展示全部条文，支持章节导航、条号跳转、复制全文与导出 TXT。",
            "内置法规以国家法律法规数据库（flk.npc.gov.cn）现行有效文本为准；自建法规由用户录入，仅供本地检索与核验，不代表官方文本。",
            "法规管理：可新增/编辑/删除自建法规，或隐藏无需显示的内置法规（可随时恢复）。"
        ).forEach {
            Text("· $it", fontSize = 12.sp, modifier = Modifier.padding(bottom = 8.dp))
        }
        Spacer(Modifier.height(12.dp))
        Button(onClick = onOpenManager, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.AccountBalance, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.size(6.dp))
            Text("打开发规管理")
        }
    }
}
