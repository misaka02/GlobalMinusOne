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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.core.ports.ActionPickerKind
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.policy.AppQuickSearchMatcher
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.theme.GmoColors
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.PlatformPinyinProvider
import com.example.globalminusone.ui.panel.FolderReturnState
import com.example.globalminusone.ui.shared.GmoSegmentOption
import com.example.globalminusone.ui.shared.GmoSegmentedControl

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
    val gmo = GmoTheme.colors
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
        CatalogSearchField(query = query, colors = colors, gmo = gmo, onQueryChange = onQueryChange)
        if (trimmedQuery.isEmpty()) {
            CatalogFilterTabRow(selectedGroup = selectedGroup, gmo = gmo, onSelectGroup = onSelectGroup)
        }
        Spacer(modifier = Modifier.height(10.dp))
        CatalogGridContent(
            filtered = filtered,
            grouped = grouped,
            heroFeatured = heroFeatured,
            showHero = trimmedQuery.isEmpty() && selectedGroup == "全部",
            colors = colors,
            gmo = gmo,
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
private fun CatalogSearchField(
    query: String,
    colors: AddCatalogPalette,
    gmo: GmoColors,
    onQueryChange: (String) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp))
            .background(colors.inputBg)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(Icons.Rounded.Search, contentDescription = null, tint = gmo.textMuted, modifier = Modifier.size(17.dp))
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) {
                Text("搜索组件、拼音缩写或功能…", color = gmo.textMuted, fontSize = 12.5.sp, maxLines = 1)
            }
            BasicTextField(
                value = query,
                onValueChange = { onQueryChange(it.take(40)) },
                singleLine = true,
                textStyle = TextStyle(color = colors.primaryText, fontSize = 13.sp),
                cursorBrush = SolidColor(colors.accent),
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (query.isNotEmpty()) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(gmo.surfaceControl)
                    .clickable { onQueryChange("") }
            ) {
                Icon(Icons.Rounded.Close, "清空搜索", tint = colors.secondaryText, modifier = Modifier.size(13.dp))
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun CatalogFilterTabRow(
    selectedGroup: String,
    gmo: GmoColors,
    onSelectGroup: (String) -> Unit
) {
    val options = remember {
        listOf(
            GmoSegmentOption("全部", "全部"),
            GmoSegmentOption("常用直达", "直达"),
            GmoSegmentOption("容器与排版", "容器"),
            GmoSegmentOption("系统控制与状态", "控制"),
            GmoSegmentOption("内容与高级工具", "工具")
        )
    }
    GmoSegmentedControl(
        options = options,
        selected = selectedGroup,
        onSelect = onSelectGroup,
        modifier = Modifier.padding(top = 8.dp),
        colors = gmo
    )
}

@NonRestartableComposable
@Composable
private fun CatalogGridContent(
    filtered: List<AddCategoryItem>,
    grouped: List<Pair<String, List<AddCategoryItem>>>,
    heroFeatured: List<AddCategoryItem>,
    showHero: Boolean,
    colors: AddCatalogPalette,
    gmo: GmoColors,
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
                Text(
                    text = "高频推荐",
                    color = colors.secondaryText,
                    style = GmoTypography.sectionCaption,
                    modifier = Modifier.padding(start = 4.dp)
                )
            }
            item(key = "hero_row", span = { GridItemSpan(2) }) {
                CatalogHeroRow(heroFeatured = heroFeatured, colors = colors, gmo = gmo, onTrigger = onTrigger)
            }
        }
        grouped.forEach { (groupTitle, groupItems) ->
            if (groupTitle.isNotEmpty()) {
                item(key = "header_$groupTitle", span = { GridItemSpan(2) }) {
                    Text(
                        text = groupTitle,
                        color = colors.secondaryText,
                        style = GmoTypography.sectionCaption,
                        modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 1.dp)
                    )
                }
            }
            items(groupItems, key = { it.id }) { cat ->
                CatalogGridCard(cat = cat, colors = colors, gmo = gmo, onClick = { onTrigger(cat.id) })
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun CatalogHeroRow(
    heroFeatured: List<AddCategoryItem>,
    colors: AddCatalogPalette,
    gmo: GmoColors,
    onTrigger: (Int) -> Unit
) {
    val cardBorder = if (gmo.isDark) null else BorderStroke(0.5.dp, gmo.cardBorder)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        heroFeatured.forEach { hero ->
            Surface(
                onClick = { onTrigger(hero.id) },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp),
                color = colors.itemBg,
                border = cardBorder
            ) {
                Column(
                    Modifier.padding(vertical = 10.dp, horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(gmo.accentSoft),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(hero.icon, hero.name, tint = colors.accent, modifier = Modifier.size(18.dp))
                    }
                    Text(
                        text = hero.name,
                        color = colors.primaryText,
                        fontSize = 11.5.sp,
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
private fun CatalogGridCard(
    cat: AddCategoryItem,
    colors: AddCatalogPalette,
    gmo: GmoColors,
    onClick: () -> Unit
) {
    val cardBorder = if (gmo.isDark) null else BorderStroke(0.5.dp, colors.itemBorderColor)
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = colors.itemBg,
        border = cardBorder
    ) {
        Row(modifier = Modifier.padding(horizontal = 9.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(gmo.accentSoft),
                contentAlignment = Alignment.Center
            ) {
                Icon(cat.icon, cat.name, tint = colors.accent, modifier = Modifier.size(18.dp))
            }
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = cat.name,
                    color = colors.primaryText,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = cat.desc,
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
