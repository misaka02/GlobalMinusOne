package com.example.globalminusone.ui.settings

import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.policy.AppQuickSearchMatcher
import com.example.globalminusone.data.policy.PinyinIndexProvider
import java.io.InputStream

/** Searchable setting descriptor used by the home settings search bar for direct jump navigation. */
data class SettingsSearchEntry(
    val id: String,
    val title: String,
    val subtitle: String,
    val category: String,
    val targetScreen: String,
    val keywords: List<String>,
    val expandOcrSection: Boolean = false,
    val targetGroup: String = ""
)

/**
 * Complete catalog and relevance-ranked (Chinese, English, Pinyin, initials & composite query)
 * search filter covering every settings page, collapsible group, and action dialog.
 */
object SettingsSearchIndex {
    private val defaultPinyinProvider = PinyinIndexProvider()

    val entries: List<SettingsSearchEntry> by lazy {
        loadSettingsSearchEntries {
            SettingsSearchIndex::class.java.getResourceAsStream("/gmo_catalog/catalog.tsv")
        }
    }

    fun search(query: String): List<SettingsSearchEntry> = search(query, defaultPinyinProvider)

    fun search(query: String, pinyinProvider: PinyinIndexProvider): List<SettingsSearchEntry> {
        val clean = query.trim().lowercase()
        if (clean.isEmpty()) return emptyList()
        val tokens = clean.split(Regex("""[\s/·,，、]+""")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return emptyList()
        return entries.mapNotNull { entry ->
            val titleLower = entry.title.lowercase()
            val subLower = entry.subtitle.lowercase()
            val catLower = entry.category.lowercase()
            val kwLower = entry.keywords.map { it.lowercase() }
            val titleKeys = pinyinProvider.buildTextSearchKeys(entry.title)
            val kwKeys = kwLower.map { pinyinProvider.buildTextSearchKeys(it) }
            val subKeys = pinyinProvider.buildTextSearchKeys(entry.subtitle)
            val combinedTitleKw = buildString {
                append(titleKeys.compactLower)
                append(pinyinProvider.buildTextSearchKeys(entry.category).compactLower)
                for (kw in kwLower) append(kw)
            }
            val combinedAll = combinedTitleKw + subKeys.compactLower

            var totalScore = 0
            for (tok in tokens) {
                var score = when {
                    titleLower == tok -> 140
                    titleLower.startsWith(tok) -> 110
                    titleLower.contains(tok) -> 90
                    kwLower.any { it == tok } -> 85
                    kwLower.any { it.contains(tok) } -> 68
                    subLower.contains(tok) -> 42
                    catLower.contains(tok) -> 28
                    else -> 0
                }
                if (score == 0) {
                    val titlePinyin = AppQuickSearchMatcher.scoreTextMatch(titleKeys, tok)
                    val kwPinyin = kwKeys.maxOfOrNull { AppQuickSearchMatcher.scoreTextMatch(it, tok) } ?: 0
                    val subPinyin = AppQuickSearchMatcher.scoreTextMatch(subKeys, tok)
                    score = when {
                        titlePinyin >= 800 -> 66
                        kwPinyin >= 800 -> 60
                        titlePinyin >= 600 -> 50
                        kwPinyin >= 600 -> 44
                        subPinyin >= 800 -> 34
                        titlePinyin > 0 || kwPinyin > 0 -> 26
                        else -> 0
                    }
                }
                if (score == 0 && tok.length >= 2) {
                    val tokCompact = AppQuickSearchMatcher.cleanQuery(tok)
                    if (tokCompact.length >= 2) {
                        score = when {
                            AppQuickSearchMatcher.isOrderedSubsequence(combinedTitleKw, tokCompact) -> 30
                            tokCompact.all { it in combinedTitleKw } -> 24
                            tokCompact.all { it in combinedAll } -> 16
                            else -> 0
                        }
                    }
                }
                if (score == 0) return@mapNotNull null
                totalScore += score
            }
            entry to totalScore
        }.sortedByDescending { it.second }.map { it.first }
    }
}

internal fun loadSettingsSearchEntries(openStream: () -> InputStream?): List<SettingsSearchEntry> =
    runCatching {
        val stream = openStream() ?: run {
            AppRuntimeLogStore.error(
                RuntimeLogCategory.STORAGE,
                "SEARCH_CATALOG_MISSING",
                "Missing /gmo_catalog/catalog.tsv resource; search index degraded to empty list"
            )
            return emptyList()
        }
        val raw = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        parseSettingsSearchTable(raw.split('\u001C')[0])
    }.getOrElse { err ->
        AppRuntimeLogStore.error(
            RuntimeLogCategory.STORAGE,
            "SEARCH_CATALOG_LOAD_FAIL",
            "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
        )
        emptyList()
    }

internal fun parseSettingsSearchTable(raw: String): List<SettingsSearchEntry> =
    raw.lineSequence().mapNotNull { line ->
        if (line.isEmpty()) return@mapNotNull null
        val cols = line.split('\t')
        if (cols.size < 8) return@mapNotNull null
        SettingsSearchEntry(
            id = cols[0],
            title = cols[1],
            subtitle = cols[2],
            category = cols[3],
            targetScreen = cols[4],
            keywords = if (cols[7].isEmpty()) emptyList() else cols[7].split(';'),
            expandOcrSection = cols[6] == "1",
            targetGroup = cols[5]
        )
    }.toList()
