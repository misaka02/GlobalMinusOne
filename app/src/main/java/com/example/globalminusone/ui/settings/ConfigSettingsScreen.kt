package com.example.globalminusone.ui.settings

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.ComponentCategory
import com.example.globalminusone.data.ConfigProfile
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.state.ProfilesSlice
import com.example.globalminusone.data.storage.ConfigurationCodec
import com.example.globalminusone.data.style.GmoAccentPreset
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.data.style.resolveGmoAccentTokens
import com.example.globalminusone.system.copyTextWithToast
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.collectStateSlice
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import com.example.globalminusone.ui.shared.GmoHairlineDivider
import com.example.globalminusone.ui.shared.WorkspaceConfirmDialog
import com.example.globalminusone.ui.shared.WorkspaceDialogFrame

@Composable
internal fun ConfigSettingsScreen(
    repository: MinusOneRepository,
    autoLaunchPageImportToken: Long = 0L,
    onConsumePageImportToken: () -> Unit = {},
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val colors = GmoTheme.colors
    val profilesSlice by repository.collectStateSlice { ProfilesSlice(it.profiles, it.activeProfileId) }
    val livePreviewSource by repository.collectStateSlice("config_profile_live_preview") {
        Triple(it.pages, it.subPanels, it.themeConfig)
    }
    val profiles = profilesSlice.profiles
    val activeProfileId = profilesSlice.activeProfileId
    val configScroll = rememberScrollState()

    var showImportDialog by remember { mutableStateOf(false) }
    var showNewProfileDialog by remember { mutableStateOf(false) }
    var selectedProfileIdForDetail by remember { mutableStateOf<String?>(null) }

    val summaryCache = remember { ConfigProfileSummaryCache() }
    val activeSummary = remember(livePreviewSource) {
        summarizePagesForProfilePreview(
            pages = livePreviewSource.first,
            subPanelCount = livePreviewSource.second.size,
            isDarkTheme = livePreviewSource.third.isDarkMode
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.sheetBg)
    ) {
        SubPageTopBar(title = "配置、备份与迁移", onBack = onBack)

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(configScroll)
                .padding(top = 12.dp, bottom = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                contentPadding = PaddingValues(horizontal = 20.dp)
            ) {
                items(profiles, key = { it.id }) { profile ->
                    val isActive = profile.id == activeProfileId
                    val previewSummary = rememberConfigProfilePreviewSummary(
                        profile = profile,
                        isActive = isActive,
                        activeSummary = activeSummary,
                        fallbackDarkMode = livePreviewSource.third.isDarkMode,
                        summaryCache = summaryCache
                    )
                    ConfigMockupCard(
                        profile = profile,
                        summary = previewSummary,
                        isActive = isActive,
                        onClick = { selectedProfileIdForDetail = profile.id }
                    )
                }
            }
            GmoHairlineDivider(Modifier.padding(horizontal = 16.dp), colors = colors)
            NativeBackupEntry(
                repository,
                autoLaunchPageImportToken = autoLaunchPageImportToken,
                onConsumePageImportToken = onConsumePageImportToken
            )
            GmoHairlineDivider(Modifier.padding(horizontal = 16.dp), colors = colors)
            GitHubSyncEntry(repository)
            GmoHairlineDivider(Modifier.padding(horizontal = 16.dp), colors = colors)
            GoogleDriveSyncEntry(repository)
            GmoHairlineDivider(Modifier.padding(horizontal = 16.dp), colors = colors)
            WebDavSyncEntry(repository)
            GmoHairlineDivider(Modifier.padding(horizontal = 16.dp), colors = colors)
            PanelsImportEntry(repository)
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(if (colors.isDark) colors.sheetBg else colors.surfaceCard)
                .scrollable(configScroll, Orientation.Vertical, reverseDirection = true)
        ) {
            GmoHairlineDivider(colors = colors)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = { showImportDialog = true },
                    modifier = Modifier.weight(1f).height(44.dp),
                    shape = RoundedCornerShape(GmoMetricsDp.CTA_RADIUS.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.surfaceControl,
                        contentColor = colors.textPrimary
                    ),
                    elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp)
                ) {
                    Text(text = "配置码", fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                }

                Button(
                    onClick = { showNewProfileDialog = true },
                    modifier = Modifier.weight(1f).height(44.dp),
                    shape = RoundedCornerShape(GmoMetricsDp.CTA_RADIUS.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.ctaPrimaryBg,
                        contentColor = colors.ctaPrimaryFg
                    ),
                    elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp)
                ) {
                    Text(text = "新建方案", fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }

    if (showImportDialog) {
        LegacyConfigCodeImportDialog(
            repository = repository,
            onDismiss = { showImportDialog = false }
        )
    }

    if (showNewProfileDialog) {
        NewConfigProfileDialog(
            existingProfiles = profiles,
            repository = repository,
            onDismiss = { showNewProfileDialog = false }
        )
    }

    val liveSelectedProfile = resolveLiveSelectedProfile(profiles, selectedProfileIdForDetail)
    LaunchedEffect(selectedProfileIdForDetail, liveSelectedProfile) {
        if (selectedProfileIdForDetail != null && liveSelectedProfile == null) {
            selectedProfileIdForDetail = null
            Toast.makeText(context, "该配置方案已不存在", Toast.LENGTH_SHORT).show()
        }
    }

    liveSelectedProfile?.let { liveProfile ->
        ProfileDetailActionDialog(
            profile = liveProfile,
            allProfiles = profiles,
            isActive = liveProfile.id == activeProfileId,
            repository = repository,
            onDismiss = { selectedProfileIdForDetail = null }
        )
    }
}

internal fun resolveLiveSelectedProfile(
    profiles: List<ConfigProfile>,
    selectedProfileId: String?
): ConfigProfile? {
    val id = selectedProfileId?.takeIf { it.isNotBlank() } ?: return null
    return profiles.firstOrNull { it.id == id }
}

internal data class ConfigProfilePagePreview(
    val title: String,
    val layoutLabel: String,
    val itemCount: Int,
    val items: List<Pair<String, ComponentCategory>>
)

internal data class ConfigProfilePreviewSummary(
    val pageCount: Int,
    val componentCount: Int,
    val subPanelCount: Int,
    val isDarkTheme: Boolean,
    val pages: List<ConfigProfilePagePreview>,
    val snapshotError: String? = null,
    val isLoading: Boolean = false
)

@androidx.compose.runtime.Stable
internal class ConfigProfileSummaryCache {
    private val entries = LinkedHashMap<String, ConfigProfilePreviewSummary>(16, 0.75f, true)
    private val refEntries = LinkedHashMap<IdentityProfileRef, ConfigProfilePreviewSummary>(16, 0.75f, true)

    @Synchronized
    fun get(key: String): ConfigProfilePreviewSummary? = entries[key]

    @Synchronized
    fun peekByRef(ref: IdentityProfileRef): ConfigProfilePreviewSummary? = refEntries[ref]

    @Synchronized
    fun put(
        key: String,
        summary: ConfigProfilePreviewSummary,
        ref: IdentityProfileRef? = null
    ) {
        entries[key] = summary
        if (entries.size > MAX_CACHE_ENTRIES) {
            val oldest = entries.entries.iterator().next().key
            entries.remove(oldest)
        }
        if (ref != null) {
            refEntries[ref] = summary
            if (refEntries.size > MAX_CACHE_ENTRIES) {
                val oldestRef = refEntries.entries.iterator().next().key
                refEntries.remove(oldestRef)
            }
        }
    }

    private companion object {
        const val MAX_CACHE_ENTRIES = 64
    }
}

internal class IdentityProfileRef(
    val profileId: String,
    val updatedAt: Long,
    val stateJson: String,
    val fallbackDarkMode: Boolean
) {
    override fun equals(other: Any?): Boolean =
        other is IdentityProfileRef &&
            profileId == other.profileId &&
            updatedAt == other.updatedAt &&
            fallbackDarkMode == other.fallbackDarkMode &&
            stateJson === other.stateJson

    override fun hashCode(): Int {
        var result = profileId.hashCode()
        result = 31 * result + updatedAt.hashCode()
        result = 31 * result + fallbackDarkMode.hashCode()
        result = 31 * result + System.identityHashCode(stateJson)
        return result
    }
}

@Composable
private fun rememberConfigProfilePreviewSummary(
    profile: ConfigProfile,
    isActive: Boolean,
    activeSummary: ConfigProfilePreviewSummary,
    fallbackDarkMode: Boolean,
    summaryCache: ConfigProfileSummaryCache
): ConfigProfilePreviewSummary {
    if (isActive) return activeSummary
    val refKey = IdentityProfileRef(profile.id, profile.updatedAt, profile.stateJson, fallbackDarkMode)
    val fastCached = remember(refKey, summaryCache) { summaryCache.peekByRef(refKey) }
    val asyncSummary by produceState(
        initialValue = fastCached ?: ConfigProfilePreviewSummary(
            pageCount = 0,
            componentCount = 0,
            subPanelCount = 0,
            isDarkTheme = fallbackDarkMode,
            pages = emptyList(),
            isLoading = true
        ),
        key1 = refKey,
        key2 = fallbackDarkMode
    ) {
        val refHit = summaryCache.peekByRef(refKey)
        if (refHit != null) {
            value = refHit
            return@produceState
        }
        val parsed = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val cacheKey = buildConfigProfileSummaryCacheEntryKey(profile, fallbackDarkMode)
            summaryCache.get(cacheKey)?.also { existing ->
                summaryCache.put(cacheKey, existing, refKey)
            } ?: buildConfigProfilePreviewSummary(
                profile = profile,
                isActive = false,
                livePages = emptyList(),
                liveSubPanelCount = 0,
                liveDarkMode = fallbackDarkMode
            ).also { fresh ->
                summaryCache.put(cacheKey, fresh, refKey)
            }
        }
        value = parsed
    }
    return asyncSummary
}

private const val HEX_DIGITS = "0123456789abcdef"

internal fun buildConfigProfileSnapshotCacheKey(profile: ConfigProfile): String {
    val digest = java.security.MessageDigest.getInstance("SHA-256")
        .digest(profile.stateJson.toByteArray(Charsets.UTF_8))
    val hex = StringBuilder(digest.size * 2)
    for (byte in digest) {
        val v = byte.toInt() and 0xFF
        hex.append(HEX_DIGITS[v ushr 4])
        hex.append(HEX_DIGITS[v and 0x0F])
    }
    return "${profile.id}|${profile.updatedAt}|${profile.stateJson.length}|$hex"
}

internal fun buildConfigProfileSummaryCacheEntryKey(
    profile: ConfigProfile,
    fallbackDarkMode: Boolean
): String = "${buildConfigProfileSnapshotCacheKey(profile)}|$fallbackDarkMode"

internal fun buildConfigProfilePreviewSummary(
    profile: ConfigProfile,
    isActive: Boolean,
    livePages: List<PageConfig>,
    liveSubPanelCount: Int,
    liveDarkMode: Boolean
): ConfigProfilePreviewSummary {
    if (isActive) {
        return summarizePagesForProfilePreview(livePages, liveSubPanelCount, liveDarkMode)
    }
    val raw = profile.stateJson.trim()
    if (raw.isEmpty()) {
        return ConfigProfilePreviewSummary(
            pageCount = 0,
            componentCount = 0,
            subPanelCount = 0,
            isDarkTheme = liveDarkMode,
            pages = emptyList(),
            snapshotError = "方案快照为空"
        )
    }
    val decoded = runCatchingCancellable {
        ConfigurationCodec.decodeValidatedState(raw, isProfileSnapshot = true)
    }.getOrNull() ?: return ConfigProfilePreviewSummary(
        pageCount = 0,
        componentCount = 0,
        subPanelCount = 0,
        isDarkTheme = liveDarkMode,
        pages = emptyList(),
        snapshotError = "快照无法解析，点击查看详情"
    )
    return summarizePagesForProfilePreview(decoded.pages, decoded.subPanels.size, decoded.themeConfig.isDarkMode)
}

private fun summarizePagesForProfilePreview(
    pages: List<PageConfig>,
    subPanelCount: Int,
    isDarkTheme: Boolean
): ConfigProfilePreviewSummary {
    val rootPages = pages.filter { it.subPanelId.isBlank() }
    val displayPages = if (rootPages.isNotEmpty()) rootPages else pages
    val totalComponents = pages.sumOf { it.components.size }
    val previewPages = displayPages.take(4).mapIndexed { idx, page ->
        val pageTitle = page.name.trim().ifBlank { "第 ${idx + 1} 页" }
        val labels = page.components.take(4).map { comp ->
            comp.title.trim().ifBlank { comp.type.label } to comp.type.category
        }
        ConfigProfilePagePreview(
            title = pageTitle,
            layoutLabel = page.layoutType.label,
            itemCount = page.components.size,
            items = labels
        )
    }
    return ConfigProfilePreviewSummary(
        pageCount = displayPages.size,
        componentCount = totalComponents,
        subPanelCount = subPanelCount,
        isDarkTheme = isDarkTheme,
        pages = previewPages
    )
}

@Composable
internal fun ConfigMockupCard(
    profile: ConfigProfile,
    summary: ConfigProfilePreviewSummary,
    isActive: Boolean,
    onClick: () -> Unit
) {
    val colors = GmoTheme.colors
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text = if (isActive) "当前生效方案摘要" else "方案结构摘要",
            color = colors.textMuted,
            fontSize = 11.5.sp,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        Box(
            modifier = Modifier
                .width(222.dp)
                .height(364.dp)
                .clip(RoundedCornerShape(GmoMetricsDp.CARD_RADIUS.dp))
                .background(colors.surfaceCard)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ConfigProfileSummaryHeader(summary = summary)
                ConfigProfileSummaryBody(summary = summary, modifier = Modifier.fillMaxWidth().weight(1f))
                ConfigProfileSummaryFooter(summary = summary)
            }
            if (isActive) {
                ConfigProfileActiveRibbon(modifier = Modifier.align(Alignment.TopEnd))
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = profile.name,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.textPrimary
        )
    }
}

@Composable
private fun ConfigProfileSummaryHeader(summary: ConfigProfilePreviewSummary) {
    val colors = GmoTheme.colors
    val headerLabel = when {
        summary.isLoading -> "解析方案中…"
        summary.snapshotError != null -> summary.snapshotError
        else -> buildString {
            append(if (summary.isDarkTheme) "深色" else "亮色")
            append(" · ")
            append("${summary.pageCount}页 ${summary.componentCount}卡")
            if (summary.subPanelCount > 0) append(" · ${summary.subPanelCount}子面板")
        }
    }
    val hasError = summary.snapshotError != null
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(24.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(if (hasError) colors.destructiveSoft else colors.accentSoft)
            .padding(horizontal = 7.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Text(
            text = headerLabel,
            color = if (hasError) colors.destructive else colors.accentText,
            fontSize = 8.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ConfigProfileSummaryBody(
    summary: ConfigProfilePreviewSummary,
    modifier: Modifier = Modifier
) {
    val colors = GmoTheme.colors
    val sageAccent = Color(resolveGmoAccentTokens(GmoAccentPreset.SAGE, isDark = true).accentArgb)
    val mistAccent = Color(resolveGmoAccentTokens(GmoAccentPreset.MIST_BLUE, isDark = true).accentArgb)
    val amberAccent = Color(resolveGmoAccentTokens(GmoAccentPreset.AMBER, isDark = true).accentArgb)
    when {
        summary.isLoading -> Box(
            modifier = modifier.clip(RoundedCornerShape(8.dp)).background(colors.surfaceWell).padding(12.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(text = "正在解析方案摘要…", color = colors.textMuted, fontSize = 11.sp)
        }
        summary.snapshotError != null -> Box(
            modifier = modifier.clip(RoundedCornerShape(8.dp)).background(colors.surfaceWell).padding(12.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(text = summary.snapshotError, color = colors.textSecondary, fontSize = 11.sp)
        }
        summary.pages.isEmpty() -> Box(
            modifier = modifier.clip(RoundedCornerShape(8.dp)).background(colors.surfaceWell).padding(12.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(text = "暂无页面", color = colors.textMuted, fontSize = 11.sp)
        }
        else -> Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            summary.pages.forEach { pagePreview ->
                ProfilePageSummaryMiniCard(
                    page = pagePreview,
                    categoryTint = { cat -> resolveCategoryPreviewTint(cat, mistAccent, sageAccent, amberAccent, colors.accent) }
                )
            }
        }
    }
}

private fun resolveCategoryPreviewTint(
    category: ComponentCategory,
    mistAccent: Color,
    sageAccent: Color,
    amberAccent: Color,
    defaultAccent: Color
): Color = when (category) {
    ComponentCategory.APP, ComponentCategory.APP_DRAWER, ComponentCategory.RECENT_APPS -> mistAccent
    ComponentCategory.SHORTCUT, ComponentCategory.SYSTEM_ACTION, ComponentCategory.SWITCH -> sageAccent
    ComponentCategory.CONTAINER, ComponentCategory.FILES, ComponentCategory.WIDGET -> amberAccent
    else -> defaultAccent
}

@Composable
private fun ConfigProfileSummaryFooter(summary: ConfigProfilePreviewSummary) {
    val colors = GmoTheme.colors
    val remainingPages = (summary.pageCount - summary.pages.size).coerceAtLeast(0)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(20.dp)
            .clip(RoundedCornerShape(5.dp))
            .background(colors.surfaceControl)
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = if (remainingPages > 0) "另有 $remainingPages 页 · 点击切换或管理" else "点击切换、重命名或分享方案",
            color = colors.textSecondary,
            fontSize = 8.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ConfigProfileActiveRibbon(modifier: Modifier = Modifier) {
    val colors = GmoTheme.colors
    Box(modifier = modifier.size(54.dp)) {
        Box(
            modifier = Modifier
                .offset(x = 14.dp, y = (-2).dp)
                .rotate(45f)
                .background(colors.accent)
                .width(66.dp)
                .padding(vertical = 1.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "使用中",
                color = colors.accentFg,
                fontSize = 8.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun ProfilePageSummaryMiniCard(
    page: ConfigProfilePagePreview,
    categoryTint: (ComponentCategory) -> Color
) {
    val gmo = GmoTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(gmo.surfaceWell)
            .padding(horizontal = 7.dp, vertical = 5.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = page.title,
                    fontSize = 8.sp,
                    color = gmo.textPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "${page.layoutLabel} · ${page.itemCount}",
                    fontSize = 7.sp,
                    color = gmo.textMuted,
                    maxLines = 1
                )
            }
            if (page.items.isEmpty()) {
                Text(text = "空白页", fontSize = 7.sp, color = gmo.textMuted)
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    page.items.forEach { (lbl, cat) ->
                        val tint = categoryTint(cat)
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(14.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(tint),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = lbl.take(1),
                                    color = Color.White,
                                    fontSize = 6.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Text(
                                text = lbl,
                                fontSize = 6.sp,
                                color = gmo.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Single-submit re-entry guard for synchronous form dialogs: stays locked after success while the
 * dialog animates out, and unlocks automatically on validation failure, persistence failure, or exception.
 */
@androidx.compose.runtime.Stable
internal class FormSubmitReentryGuard {
    var isLocked by mutableStateOf(false)
        private set

    inline fun runSubmit(action: () -> Boolean): Boolean {
        if (isLocked) return false
        isLocked = true
        var succeeded = false
        try {
            succeeded = action()
            return succeeded
        } finally {
            if (!succeeded) {
                isLocked = false
            }
        }
    }
}

@Composable
internal fun NewConfigProfileDialog(
    existingProfiles: List<ConfigProfile> = emptyList(),
    repository: MinusOneRepository,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val colors = GmoTheme.colors
    var profileName by remember { mutableStateOf("") }
    var attemptedSubmit by remember { mutableStateOf(false) }
    val submitGuard = remember { FormSubmitReentryGuard() }
    val nameError = validateConfigProfileName(profileName, existingProfiles)
    val hasDraft = profileName.isNotBlank()

    WorkspaceDialogFrame(
        title = "新建配置方案",
        subtitle = "将当前设置与卡片排版保存为新方案",
        onDismiss = { if (!submitGuard.isLocked) onDismiss() },
        dismissOnClickOutside = !hasDraft && !submitGuard.isLocked,
        dismissOnBackPress = !submitGuard.isLocked,
        scrollableContent = true,
        confirmButton = {
            FilledTonalButton(
                enabled = !submitGuard.isLocked,
                onClick = {
                    submitGuard.runSubmit {
                        attemptedSubmit = true
                        val err = validateConfigProfileName(profileName, existingProfiles)
                        if (err != null) return@runSubmit false
                        val name = profileName.trim()
                        runCatchingCancellable { repository.createConfigProfile(name = name) }
                            .fold(
                                onSuccess = {
                                    Toast.makeText(context, "已新建方案：$name", Toast.LENGTH_SHORT).show()
                                    onDismiss()
                                    true
                                },
                                onFailure = {
                                    Toast.makeText(
                                        context,
                                        repository.persistenceError.value ?: it.message ?: "方案未保存，请重试",
                                        Toast.LENGTH_LONG
                                    ).show()
                                    repository.acknowledgePersistenceError()
                                    false
                                }
                            )
                    }
                },
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = colors.ctaPrimaryBg,
                    contentColor = colors.ctaPrimaryFg
                )
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(enabled = !submitGuard.isLocked, onClick = { if (!submitGuard.isLocked) onDismiss() }) {
                Text("取消", color = colors.textSecondary)
            }
        }
    ) {
        com.example.globalminusone.ui.shared.GmoTextField(
            value = profileName,
            onValueChange = { profileName = it },
            enabled = !submitGuard.isLocked,
            placeholder = { Text("例如：极简工作风、游戏模式...") },
            isError = (attemptedSubmit || profileName.isNotEmpty()) && nameError != null,
            supportingText = if (attemptedSubmit || profileName.isNotEmpty()) {
                nameError?.let { err -> { Text(err, color = colors.destructive) } }
            } else null,
            colors = colors,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )
    }
}

internal data class ProfileDeleteFeedback(
    val message: String,
    val dismissDetailDialog: Boolean
)

internal fun resolveProfileDeleteFeedback(
    deleted: Boolean,
    profileName: String,
    persistenceError: String?
): ProfileDeleteFeedback = if (deleted) {
    ProfileDeleteFeedback(message = "已删除配置方案：$profileName", dismissDetailDialog = true)
} else {
    val detail = persistenceError?.takeIf { it.isNotBlank() }
        ?: "无法删除配置方案「$profileName」，请确认方案未启用且存储可写后重试"
    ProfileDeleteFeedback(message = detail, dismissDetailDialog = false)
}

@Composable
internal fun ProfileDetailActionDialog(
    profile: ConfigProfile,
    allProfiles: List<ConfigProfile> = emptyList(),
    isActive: Boolean,
    repository: MinusOneRepository,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val colors = GmoTheme.colors
    var showDeleteConfirm by remember(profile.id) { mutableStateOf(false) }
    var deleteConfirmNonce by remember(profile.id) { mutableLongStateOf(0L) }
    var showRenameDialog by remember(profile.id) { mutableStateOf(false) }
    var deleteError by remember(profile.id) { mutableStateOf<String?>(null) }

    WorkspaceDialogFrame(
        title = profile.name,
        subtitle = "作者：${profile.author} · ${if (isActive) "当前正在使用" else "未启用"}",
        onDismiss = onDismiss,
        scrollableContent = true,
        dismissButton = {
            ProfileDetailDismissActions(
                canDelete = !isActive && profile.id != "default",
                onRequestDelete = {
                    deleteError = null
                    deleteConfirmNonce += 1L
                    showDeleteConfirm = true
                },
                onRequestRename = { showRenameDialog = true },
                onExportCode = { exportProfileCodeWithFeedback(context, repository, profile.id, onDismiss) }
            )
        },
        confirmButton = {
            ProfileDetailConfirmAction(
                isActive = isActive,
                onApply = { applyProfileWithFeedback(context, repository, profile, onDismiss) },
                onClose = onDismiss
            )
        }
    ) {
        if (profile.description.isNotBlank()) {
            Text("说明：${profile.description}", fontSize = 13.sp, color = colors.textSecondary)
        }
        deleteError?.let { err ->
            Text(err, fontSize = 12.sp, color = colors.destructive)
        }
    }

    if (showRenameDialog) {
        RenameConfigProfileDialog(
            profile = profile,
            allProfiles = allProfiles,
            repository = repository,
            onDismiss = { showRenameDialog = false }
        )
    }

    if (showDeleteConfirm) {
        WorkspaceConfirmDialog(
            spec = GmoConfirmSpec(
                title = "删除配置方案？",
                message = "确认永久删除配置方案「${profile.name}」吗？删除后无法撤销。",
                confirmLabel = "确认删除",
                destructive = true,
                instanceKey = deleteConfirmNonce,
                onConfirm = {
                    val deleted = repository.deleteConfigProfile(profile.id)
                    val feedback = resolveProfileDeleteFeedback(
                        deleted = deleted,
                        profileName = profile.name,
                        persistenceError = repository.persistenceError.value
                    )
                    if (!deleted && repository.persistenceError.value != null) {
                        repository.acknowledgePersistenceError()
                    }
                    Toast.makeText(context, feedback.message, Toast.LENGTH_SHORT).show()
                    if (feedback.dismissDetailDialog) {
                        onDismiss()
                    } else {
                        deleteError = feedback.message
                    }
                }
            ),
            onDismiss = { showDeleteConfirm = false }
        )
    }
}

@Composable
private fun ProfileDetailDismissActions(
    canDelete: Boolean,
    onRequestDelete: () -> Unit,
    onRequestRename: () -> Unit,
    onExportCode: () -> Unit
) {
    val colors = GmoTheme.colors
    if (canDelete) {
        TextButton(onClick = onRequestDelete) { Text("删除", color = colors.destructive) }
    }
    TextButton(onClick = onRequestRename) { Text("重命名", color = colors.textPrimary) }
    TextButton(onClick = onExportCode) { Text("导出配置码", color = colors.accentText) }
}

@Composable
private fun ProfileDetailConfirmAction(
    isActive: Boolean,
    onApply: () -> Unit,
    onClose: () -> Unit
) {
    val colors = GmoTheme.colors
    if (!isActive) {
        FilledTonalButton(
            onClick = onApply,
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = colors.ctaPrimaryBg,
                contentColor = colors.ctaPrimaryFg
            )
        ) { Text("使用此配置") }
    } else {
        TextButton(onClick = onClose) { Text("关闭", color = colors.textSecondary) }
    }
}

private fun exportProfileCodeWithFeedback(
    context: android.content.Context,
    repository: MinusOneRepository,
    profileId: String,
    onSuccess: () -> Unit
) {
    val code = repository.exportConfigProfileCode(profileId)
    if (code == null) {
        Toast.makeText(context, "配置方案无效，无法导出", Toast.LENGTH_SHORT).show()
        return
    }
    if (copyTextWithToast(
            context = context,
            label = "Config Code",
            text = code,
            successMessage = "已复制配置码到剪贴板！",
            failureMessage = "复制失败：配置码过长或剪贴板受限，请改用文件导出",
            truncateOnOverflow = false
        )
    ) {
        onSuccess()
    }
}

private fun applyProfileWithFeedback(
    context: android.content.Context,
    repository: MinusOneRepository,
    profile: ConfigProfile,
    onSuccess: () -> Unit
) {
    if (!repository.applyConfigProfile(profile.id)) {
        val msg = if (repository.state.value.advancedConfig.layoutLocked) "请先解锁布局，再切换方案" else "配置方案无效，无法切换"
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        return
    }
    Toast.makeText(context, "已切换为：${profile.name}", Toast.LENGTH_SHORT).show()
    onSuccess()
}

@Composable
private fun RenameConfigProfileDialog(
    profile: ConfigProfile,
    allProfiles: List<ConfigProfile>,
    repository: MinusOneRepository,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val colors = GmoTheme.colors
    var nameDraft by remember(profile.id, profile.name) { mutableStateOf(profile.name) }
    val submitGuard = remember(profile.id) { FormSubmitReentryGuard() }
    val nameError = validateConfigProfileName(nameDraft, allProfiles, excludingProfileId = profile.id)
    val unchanged = nameDraft.trim() == profile.name.trim()
    val hasDraft = !unchanged
    WorkspaceDialogFrame(
        title = "重命名配置方案",
        subtitle = "当前名称：${profile.name}",
        onDismiss = { if (!submitGuard.isLocked) onDismiss() },
        dismissOnClickOutside = !hasDraft && !submitGuard.isLocked,
        dismissOnBackPress = !submitGuard.isLocked,
        scrollableContent = true,
        dismissButton = {
            TextButton(enabled = !submitGuard.isLocked, onClick = { if (!submitGuard.isLocked) onDismiss() }) {
                Text("取消", color = colors.textSecondary)
            }
        },
        confirmButton = {
            FilledTonalButton(
                enabled = nameError == null && !unchanged && !submitGuard.isLocked,
                onClick = {
                    submitGuard.runSubmit {
                        val trimmed = nameDraft.trim()
                        if (repository.renameConfigProfile(profile.id, trimmed)) {
                            Toast.makeText(context, "已重命名为：$trimmed", Toast.LENGTH_SHORT).show()
                            onDismiss()
                            true
                        } else {
                            Toast.makeText(context, "重命名失败，请检查名称是否重复或存储状态", Toast.LENGTH_SHORT).show()
                            false
                        }
                    }
                },
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = colors.ctaPrimaryBg,
                    contentColor = colors.ctaPrimaryFg
                )
            ) { Text("保存") }
        }
    ) {
        com.example.globalminusone.ui.shared.GmoTextField(
            value = nameDraft,
            onValueChange = { nameDraft = it },
            enabled = !submitGuard.isLocked,
            label = { Text("新方案名称") },
            isError = nameError != null,
            supportingText = nameError?.let { err -> { Text(err, color = colors.destructive) } },
            singleLine = true,
            colors = colors,
            modifier = Modifier.fillMaxWidth()
        )
    }
}
