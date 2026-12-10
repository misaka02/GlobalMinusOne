package com.example.globalminusone.data.policy

import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.operations.flattenComponents

internal enum class QuickSearchResultKind(val badge: String) {
    CALC("计算"),
    ACTION("动作"),
    COMMAND("指令"),
    PAGE("页面"),
    NOTE("便签"),
    CLIPBOARD("剪贴板"),
    STASH("中转"),
    WEBSITE("网页"),
    FILE("文件"),
    TODO("待办")
}

internal data class UnifiedSearchSourceItem(
    val id: String,
    val kind: QuickSearchResultKind,
    val title: String,
    val subtitle: String,
    val payload: String,
    val sourceComponent: ComponentItem? = null,
    val pinned: Boolean = false,
    val searchText: String = ""
)

internal fun collectUnifiedSearchSources(
    state: GlobalMinusOneState,
    stashTexts: List<Pair<String, String>> = emptyList()
): List<UnifiedSearchSourceItem> {
    val components = state.pages.flatMap { it.components.flattenComponents() }
    return buildList {
        collectPageSources(state, this)
        collectNoteSources(state.noteText, components, this)
        collectTodoSources(state, this)
        collectClipboardSources(state, this)
        collectStashSources(stashTexts, this)
        collectWebsiteSources(components, this)
        collectFileSources(components, this)
    }
}

private fun collectPageSources(
    state: GlobalMinusOneState,
    out: MutableList<UnifiedSearchSourceItem>
) {
    val subById = state.subPanels.associateBy { it.id }
    state.pages.forEachIndexed { idx, p ->
        val sub = subById[p.subPanelId]
        val subLabel = sub?.let { "子面板·${it.name}" } ?: "第 ${idx + 1} 页"
        out += UnifiedSearchSourceItem(
            id = "page:${p.id}",
            kind = QuickSearchResultKind.PAGE,
            title = p.name.ifBlank { "第 ${idx + 1} 页" },
            subtitle = subLabel,
            payload = "page:$idx:${p.subPanelId}",
            searchText = "${p.name} $subLabel"
        )
    }
    state.subPanels.forEach { sp ->
        out += UnifiedSearchSourceItem(
            id = "subpanel:${sp.id}",
            kind = QuickSearchResultKind.PAGE,
            title = sp.name,
            subtitle = "子面板·${sp.kind.label}",
            payload = "subpanel:${sp.id}",
            searchText = "${sp.name} ${sp.kind.label}"
        )
    }
}

private fun collectStashSources(
    stashTexts: List<Pair<String, String>>,
    out: MutableList<UnifiedSearchSourceItem>
) {
    stashTexts.asSequence().take(30).forEach { (id, text) ->
        val clean = text.trim().replace('\n', ' ')
        if (clean.isEmpty()) return@forEach
        out += UnifiedSearchSourceItem(
            id = "stash:$id",
            kind = QuickSearchResultKind.STASH,
            title = clean.take(48),
            subtitle = "中转站文本",
            payload = text,
            searchText = clean.take(1500)
        )
    }
}

private fun collectNoteSources(
    globalNoteText: String,
    components: List<ComponentItem>,
    out: MutableList<UnifiedSearchSourceItem>
) {
    globalNoteText.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .take(30)
        .forEachIndexed { idx, line ->
            out += UnifiedSearchSourceItem(
                id = "note:global:$idx",
                kind = QuickSearchResultKind.NOTE,
                title = line.take(48),
                subtitle = "全局便签",
                payload = line,
                searchText = line.take(2000)
            )
        }
    components.asSequence()
        .filter { (it.type == ComponentType.NOTE_CARD || it.type == ComponentType.TEXT_LABEL) && it.textContent.isNotBlank() }
        .forEach { comp ->
            val fullText = comp.textContent.trim()
            val clean = fullText.replace('\n', ' ')
            val label = comp.title.ifBlank { clean.take(48) }
            out += UnifiedSearchSourceItem(
                id = "note:card:${comp.id}",
                kind = QuickSearchResultKind.NOTE,
                title = label.take(48),
                subtitle = clean.take(40),
                payload = fullText,
                searchText = clean.take(2000)
            )
        }
}

private fun collectTodoSources(
    state: GlobalMinusOneState,
    out: MutableList<UnifiedSearchSourceItem>
) {
    state.todos.asSequence()
        .filter { !it.done && it.content.isNotBlank() }
        .take(30)
        .forEach { todo ->
            val clean = todo.content.trim()
            out += UnifiedSearchSourceItem(
                id = "todo:${todo.id}",
                kind = QuickSearchResultKind.TODO,
                title = clean.take(48),
                subtitle = "待办事项",
                payload = clean
            )
        }
}

private fun collectClipboardSources(
    state: GlobalMinusOneState,
    out: MutableList<UnifiedSearchSourceItem>
) {
    state.clipboardHistory.asSequence()
        .filter { it.text.isNotBlank() }
        .sortedByDescending { it.pinned }
        .take(40)
        .forEach { rec ->
            val compact = rec.text.trim().replace('\n', ' ')
            out += UnifiedSearchSourceItem(
                id = "clip:${rec.id}",
                kind = QuickSearchResultKind.CLIPBOARD,
                title = compact.take(48),
                subtitle = if (rec.pinned) "已置顶剪贴板" else "剪贴板历史",
                payload = rec.text,
                pinned = rec.pinned,
                searchText = compact.take(2000)
            )
        }
}

private fun collectWebsiteSources(
    components: List<ComponentItem>,
    out: MutableList<UnifiedSearchSourceItem>
) {
    val seenUrls = HashSet<String>()
    components.asSequence()
        .filter { it.type == ComponentType.WEBSITE_LINK && it.intentUri.isNotBlank() }
        .forEach { comp ->
            val url = comp.intentUri.trim()
            if (!seenUrls.add(url.lowercase())) return@forEach
            val host = url.removePrefix("https://").removePrefix("http://").take(40)
            out += UnifiedSearchSourceItem(
                id = "web:${comp.id}",
                kind = QuickSearchResultKind.WEBSITE,
                title = comp.title.ifBlank { host },
                subtitle = host,
                payload = url
            )
        }
}

private fun collectFileSources(
    components: List<ComponentItem>,
    out: MutableList<UnifiedSearchSourceItem>
) {
    components.asSequence()
        .filter { it.type == ComponentType.FILE_SHORTCUT && it.intentUri.isNotBlank() }
        .forEach { comp ->
            out += UnifiedSearchSourceItem(
                id = "file:${comp.id}",
                kind = QuickSearchResultKind.FILE,
                title = comp.title.ifBlank { "快捷文件" },
                subtitle = comp.subtitle.ifBlank { "快捷文件" },
                payload = comp.intentUri,
                sourceComponent = comp
            )
        }
}

internal fun indexUnifiedSources(
    sources: List<UnifiedSearchSourceItem>,
    provider: PinyinIndexProvider
): List<IndexedSearchApp<UnifiedSearchSourceItem>> = AppQuickSearchMatcher.indexApps(
    apps = sources,
    label = { "${it.title} ${it.subtitle} ${it.searchText}".trim() },
    packageName = { it.id },
    provider = provider
)

internal fun matchUnifiedExtras(
    indexed: List<IndexedSearchApp<UnifiedSearchSourceItem>>,
    rawQuery: String,
    t9Mode: Boolean = false,
    maxResults: Int = 8,
    customPrefixes: List<CustomSpotlightPrefix> = emptyList()
): List<UnifiedSearchSourceItem> {
    if (rawQuery.trim().isEmpty() || maxResults <= 0) return emptyList()
    val effectiveLimit = if (!t9Mode && rawQuery.trim().startsWith("/")) {
        maxOf(maxResults, SpotlightCommandPolicy.defaultLocalActions.size)
    } else maxResults
    val instant = if (t9Mode) emptyList() else resolveSpotlightInstantItems(rawQuery, customPrefixes)
    val matched = AppQuickSearchMatcher.matchApps(
        indexed = indexed,
        rawQuery = rawQuery,
        t9Mode = t9Mode,
        maxResults = effectiveLimit
    )
    return (instant + matched).distinctBy { it.id }.take(effectiveLimit)
}
