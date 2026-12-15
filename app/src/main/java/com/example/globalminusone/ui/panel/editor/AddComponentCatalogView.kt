package com.example.globalminusone.ui.panel.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.ActionPickerKind
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.policy.AppQuickSearchMatcher
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.PlatformPinyinProvider
import com.example.globalminusone.ui.panel.container.FolderReturnState

@Immutable
internal data class AddCatalogPalette(
    val accent: Color,
    val inputBg: Color,
    val itemBg: Color,
    val itemBorderColor: Color,
    val primaryText: Color,
    val secondaryText: Color
)

@Immutable
internal class AddCatalogHost(
    val repository: MinusOneRepository,
    val targetPageId: String?,
    val targetContainerId: String?,
    val beforeComponentId: String?,
    val targetGridCell: Pair<Int, Int>?,
    val folderReturn: FolderReturnState?,
    val onOpenSubPage: (String) -> Unit,
    val onSelectAction: (ActionPickerKind) -> Unit,
    val onAddAndDismiss: (ComponentItem, String) -> Boolean,
    val onRequestBindWidget: (String) -> Unit,
    val onDismiss: () -> Unit
)

@Suppress("LongParameterList")
@Composable
internal fun AddComponentCatalogView(
    categories: List<AddCategoryItem>,
    query: String,
    selectedGroup: String,
    colors: AddCatalogPalette,
    host: AddCatalogHost,
    onQueryChange: (String) -> Unit,
    onSelectGroup: (String) -> Unit
) {
    val context = LocalContext.current
    val trimmedQuery = query.trim()
    val filtered = rememberFilteredCatalogItems(categories, trimmedQuery, selectedGroup)
    val grouped = remember(filtered, trimmedQuery) {
        if (trimmedQuery.isNotEmpty()) listOf("" to filtered) else filtered.groupBy { it.group }.toList()
    }
    val heroFeatured = remember(categories) {
        listOf(1, 23, 30, 9).mapNotNull { id -> categories.firstOrNull { it.id == id } }
    }
    val onTrigger: (Int) -> Unit = { id -> dispatchCatalogCategory(id, context, host) }

    Column(modifier = Modifier.fillMaxSize()) {
        CatalogSearchField(query = query, onQueryChange = onQueryChange)
        if (trimmedQuery.isEmpty()) {
            CatalogFilterTabRow(selectedGroup = selectedGroup, colors = colors, onSelectGroup = onSelectGroup)
        }
        Spacer(modifier = Modifier.height(8.dp))
        CatalogGridContent(
            filtered = filtered,
            grouped = grouped,
            heroFeatured = heroFeatured,
            showHero = trimmedQuery.isEmpty() && selectedGroup == "全部",
            colors = colors,
            onTrigger = onTrigger,
            modifier = Modifier.weight(1f).fillMaxWidth()
        )
    }
}

@Composable
private fun rememberFilteredCatalogItems(
    categories: List<AddCategoryItem>,
    trimmedQuery: String,
    selectedGroup: String
): List<AddCategoryItem> {
    val categoryKeys = remember(categories) {
        categories.associate { item ->
            val raw = "${item.name} ${item.desc} ${item.group}"
            item.id to PlatformPinyinProvider.instance.buildTextSearchKeys(raw)
        }
    }
    return remember(trimmedQuery, selectedGroup, categories, categoryKeys) {
        when {
            trimmedQuery.isNotEmpty() -> scoreCatalogCategories(categories, categoryKeys, trimmedQuery)
            selectedGroup != "全部" -> categories.filter { it.group == selectedGroup }
            else -> categories
        }
    }
}

private fun scoreCatalogCategories(
    categories: List<AddCategoryItem>,
    categoryKeys: Map<Int, com.example.globalminusone.data.policy.TextSearchKeys>,
    trimmedQuery: String
): List<AddCategoryItem> {
    val clean = AppQuickSearchMatcher.cleanQuery(trimmedQuery)
    val allNumeric = clean.isNotEmpty() && clean.all { it in '0'..'9' }
    return categories.mapNotNull { cat ->
        val literalMatch = cat.name.contains(trimmedQuery, ignoreCase = true) ||
            cat.desc.contains(trimmedQuery, ignoreCase = true) ||
            cat.group.contains(trimmedQuery, ignoreCase = true)
        val pinyinScore = categoryKeys[cat.id]?.let { keys ->
            AppQuickSearchMatcher.scoreTextMatch(keys, trimmedQuery, t9Mode = allNumeric)
        } ?: 0
        val score = maxOf(if (literalMatch) 900 else 0, pinyinScore)
        if (score > 0) cat to score else null
    }.sortedByDescending { it.second }.map { it.first }
}

@NonRestartableComposable
@Composable
private fun CatalogSearchField(query: String, onQueryChange: (String) -> Unit) {
    OutlinedTextField(
        value = query,
        onValueChange = { onQueryChange(it.take(40)) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
        placeholder = { Text("搜索组件、拼音缩写或功能…", fontSize = 12.sp) },
        trailingIcon = if (query.isNotEmpty()) {
            {
                IconButton(onClick = { onQueryChange("") }, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Rounded.Close, "清空搜索", modifier = Modifier.size(16.dp))
                }
            }
        } else null
    )
}

@NonRestartableComposable
@Composable
private fun CatalogFilterTabRow(selectedGroup: String, colors: AddCatalogPalette, onSelectGroup: (String) -> Unit) {
    val filterTabs = listOf(
        "全部" to "全部",
        "常用直达" to "直达",
        "容器与排版" to "容器",
        "系统控制与状态" to "控制",
        "内容与高级工具" to "工具"
    )
    Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        filterTabs.forEach { (groupKey, tabLabel) ->
            val active = selectedGroup == groupKey
            val bg = if (active) colors.accent else colors.inputBg
            val fg = if (active) Color.White else colors.secondaryText
            val weight = if (active) FontWeight.Bold else FontWeight.Medium
            Surface(
                onClick = { onSelectGroup(groupKey) },
                modifier = Modifier.weight(1f).height(32.dp),
                shape = RoundedCornerShape(10.dp),
                color = bg
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(tabLabel, color = fg, fontSize = 11.5.sp, fontWeight = weight)
                }
            }
        }
    }
}

@Suppress("LongParameterList")
@NonRestartableComposable
@Composable
private fun CatalogGridContent(
    filtered: List<AddCategoryItem>,
    grouped: List<Pair<String, List<AddCategoryItem>>>,
    heroFeatured: List<AddCategoryItem>,
    showHero: Boolean,
    colors: AddCatalogPalette,
    onTrigger: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    if (filtered.isEmpty()) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Text("未找到匹配的组件类型", color = colors.secondaryText, fontSize = 13.sp)
        }
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
    ) {
        if (showHero && heroFeatured.isNotEmpty()) {
            item(key = "hero_header", span = { GridItemSpan(2) }) {
                Text("高频推荐", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            item(key = "hero_row", span = { GridItemSpan(2) }) {
                CatalogHeroRow(heroFeatured = heroFeatured, colors = colors, onTrigger = onTrigger)
            }
        }
        grouped.forEach { (groupTitle, groupItems) ->
            if (groupTitle.isNotEmpty()) {
                item(key = "header_$groupTitle", span = { GridItemSpan(2) }) {
                    Text(
                        text = groupTitle,
                        color = colors.accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
                    )
                }
            }
            items(groupItems, key = { it.id }) { cat ->
                CatalogGridCard(cat = cat, colors = colors, onClick = { onTrigger(cat.id) })
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun CatalogHeroRow(heroFeatured: List<AddCategoryItem>, colors: AddCatalogPalette, onTrigger: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        heroFeatured.forEach { hero ->
            Surface(
                onClick = { onTrigger(hero.id) },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
                color = colors.itemBg,
                border = BorderStroke(0.8.dp, colors.accent.copy(alpha = 0.28f))
            ) {
                Column(
                    Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(hero.icon, hero.name, tint = colors.accent, modifier = Modifier.size(20.dp))
                    Text(
                        hero.name,
                        color = colors.primaryText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun CatalogGridCard(cat: AddCategoryItem, colors: AddCatalogPalette, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = colors.itemBg,
        border = BorderStroke(0.8.dp, colors.itemBorderColor)
    ) {
        Row(modifier = Modifier.padding(horizontal = 9.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(colors.accent.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(cat.icon, cat.name, tint = colors.accent, modifier = Modifier.size(18.dp))
            }
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    cat.name,
                    color = colors.primaryText,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    cat.desc,
                    color = colors.secondaryText,
                    fontSize = 10.5.sp,
                    lineHeight = 13.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
