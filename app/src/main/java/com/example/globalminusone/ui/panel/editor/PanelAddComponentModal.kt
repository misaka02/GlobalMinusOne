package com.example.globalminusone.ui.panel.editor

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.core.ports.ActionPickerKind
import com.example.globalminusone.core.ports.ActionPickerRequest
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.policy.TabletAdaptiveUiPolicy
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.system.AppAndIntentLauncher
import com.example.globalminusone.system.DeviceShortcutDiscovery
import com.example.globalminusone.system.DeviceShortcutsSnapshot
import com.example.globalminusone.system.InstalledAppInfo
import com.example.globalminusone.system.file.PanelFileBrowser
import com.example.globalminusone.theme.GlobalMinusOneTheme
import com.example.globalminusone.theme.GmoColors
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.collectStateSlice
import com.example.globalminusone.ui.motion.overlayScrim
import com.example.globalminusone.ui.motion.overlaySheetMotion
import com.example.globalminusone.ui.panel.LocalFolderReturnState
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.PanelOverlayRadii
import com.example.globalminusone.ui.panel.currentPanelOverlayTokens
import com.example.globalminusone.ui.shared.GmoSectionCaption
import com.example.globalminusone.ui.shared.GmoSectionCard
import com.example.globalminusone.ui.shared.activityEntryRequestsOrNull
import java.net.IDN
import java.net.URI
import java.net.URL
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal sealed interface AddModalScanState<out T> {
    data object Idle : AddModalScanState<Nothing>
    data object Loading : AddModalScanState<Nothing>
    data class Ready<T>(val data: T) : AddModalScanState<T>
    data class Failed(val message: String) : AddModalScanState<Nothing>
}

internal suspend fun <T> runSafeAddModalScan(
    logCode: String,
    failureMessage: String,
    block: suspend () -> T
): AddModalScanState<T> = runCatchingCancellable {
    block()
}.fold(
    onSuccess = { AddModalScanState.Ready(it) },
    onFailure = { err ->
        AppRuntimeLogStore.warn(
            RuntimeLogCategory.OVERLAY,
            logCode,
            "$failureMessage: ${err.javaClass.simpleName}: ${err.message.orEmpty()}"
        )
        AddModalScanState.Failed(failureMessage)
    }
)

/**
 * Manages a sub-page scan lifecycle so cancelling mid-scan resets [AddModalScanState.Loading]
 * back to [AddModalScanState.Idle] without letting an older cancelled run clobber a newer run.
 */
internal class AddModalScanController<T>(
    initialState: AddModalScanState<T> = AddModalScanState.Idle
) {
    var state by mutableStateOf(initialState)
        private set

    private var activeRunToken: Any? = null

    suspend fun runIfNeeded(
        logCode: String,
        failureMessage: String,
        block: suspend () -> T
    ) {
        if (state is AddModalScanState.Ready) return
        val token = Any()
        activeRunToken = token
        state = AddModalScanState.Loading
        var settled = false
        try {
            val result = runSafeAddModalScan(
                logCode = logCode,
                failureMessage = failureMessage,
                block = block
            )
            settled = true
            if (activeRunToken === token) {
                state = result
            }
        } finally {
            if (!settled && activeRunToken === token) {
                activeRunToken = null
                if (state is AddModalScanState.Loading) {
                    state = AddModalScanState.Idle
                }
            }
        }
    }
}

internal fun consumePendingCustomCardImportOnExit(
    pending: com.example.globalminusone.data.customcard.PanelCustomCardImportResult?
): Boolean = pending?.let {
    com.example.globalminusone.data.customcard.CustomCardPanelImportBridge.consume(it.sequence)
} ?: false

internal enum class AddActionPickerOutcome {
    LAUNCHED,
    LAYOUT_LOCKED,
    INVALID_TARGET_PAGE,
    LAUNCH_FAILED
}

internal fun launchAddComponentActionPicker(
    repository: MinusOneRepository,
    targetPageId: String?,
    launchPicker: (pageId: String) -> Boolean,
    onLaunched: () -> Unit
): AddActionPickerOutcome {
    val latest = repository.state.value
    if (latest.advancedConfig.layoutLocked) return AddActionPickerOutcome.LAYOUT_LOCKED
    val pageId = targetPageId?.takeIf { id -> latest.pages.any { it.id == id } }
        ?: return AddActionPickerOutcome.INVALID_TARGET_PAGE
    if (!launchPicker(pageId)) return AddActionPickerOutcome.LAUNCH_FAILED
    onLaunched()
    return AddActionPickerOutcome.LAUNCHED
}

private val BOOKMARK_SCHEME_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
private val BOOKMARK_HOST_PORT_REGEX = Regex("^[^ /:@]+:[0-9]+(?:[/?#].*)?$")
private val BOOKMARK_IPV4_REGEX = Regex("^(?:[0-9]{1,3}\\.){3}[0-9]{1,3}(?:[:/?#].*)?$")

/** Validates and normalizes user bookmark input, strictly permitting only http/https destinations. */
internal fun normalizeWebsiteBookmarkUrl(rawInput: String): String? {
    val candidate = buildWebsiteBookmarkCandidate(rawInput) ?: return null
    return canonicalizeHttpBookmarkUrl(candidate)
}

private fun sanitizeBookmarkRawInput(rawInput: String): String? {
    if (rawInput.length > 8192 || rawInput.any { it.code < 32 || it.code == 127 }) return null
    val trimmed = rawInput.trim()
    return trimmed.takeIf { it.isNotEmpty() && !it.any(Char::isWhitespace) }
}

private fun buildWebsiteBookmarkCandidate(rawInput: String): String? {
    val trimmed = sanitizeBookmarkRawInput(rawInput) ?: return null
    if (trimmed.startsWith("https://", ignoreCase = true)) {
        val rest = trimmed.substring(8)
        return rest.takeIf { it.isNotEmpty() }?.let { "https://$it" }
    }
    if (trimmed.startsWith("http://", ignoreCase = true)) {
        val rest = trimmed.substring(7)
        return rest.takeIf { it.isNotEmpty() }?.let { "http://$it" }
    }
    val hostPort = BOOKMARK_HOST_PORT_REGEX.matches(trimmed)
    if (!hostPort && BOOKMARK_SCHEME_REGEX.containsMatchIn(trimmed)) return null
    if (!hostPort && !looksLikeBookmarkHost(trimmed)) return null
    val scheme = if (hostPort || isLocalBookmarkHost(trimmed)) "http" else "https"
    return "$scheme://$trimmed"
}

private fun looksLikeBookmarkHost(hostCandidate: String): Boolean {
    val segment = hostCandidate.substringBefore('/').substringBefore('?').substringBefore('#')
    return '.' in segment ||
        segment.substringBefore(':').equals("localhost", ignoreCase = true) ||
        segment.startsWith("[")
}

private fun isLocalBookmarkHost(hostCandidate: String): Boolean =
    hostCandidate.startsWith("localhost", ignoreCase = true) ||
        BOOKMARK_IPV4_REGEX.matches(hostCandidate) ||
        hostCandidate.startsWith("[")

private fun canonicalizeHttpBookmarkUrl(candidate: String): String? = runCatchingCancellable {
    val parsed = URL(candidate)
    val protocol = parsed.protocol.lowercase(Locale.ROOT)
    val rawHost = parsed.host
    val invalidMeta = (protocol != "http" && protocol != "https") ||
        rawHost.isNullOrBlank() ||
        parsed.userInfo != null ||
        parsed.port !in -1..65535
    if (invalidMeta || hasMalformedHostDots(rawHost!!)) return@runCatchingCancellable null
    val asciiHost = if (rawHost.startsWith("[")) rawHost else IDN.toASCII(rawHost, IDN.USE_STD3_ASCII_RULES)
    if (asciiHost.isBlank()) return@runCatchingCancellable null
    val suffix = candidate.substring(candidate.indexOf("://") + 3 + parsed.authority.length)
    val portSuffix = if (parsed.port >= 0) ":${parsed.port}" else ""
    val uri = URI("$protocol://$asciiHost$portSuffix$suffix")
    if (uri.host.isNullOrBlank()) null else uri.toASCIIString()
}.getOrNull()

private fun hasMalformedHostDots(host: String): Boolean =
    host.startsWith(".") || host.endsWith(".") || ".." in host

data class AddCategoryItem(
    val id: Int,
    val name: String,
    val icon: ImageVector,
    val desc: String = "",
    val group: String = "常用直达"
)

@Composable
fun AddComponentModal(
    currentPageIndex: Int,
    repository: MinusOneRepository,
    onRequestBindWidget: (pageId: String) -> Unit,
    onDismiss: () -> Unit,
    lockedTargetPageId: String? = null,
    targetContainerId: String? = null,
    beforeComponentId: String? = null,
    targetGridCell: Pair<Int, Int>? = null,
    onComplete: () -> Unit = onDismiss
) {
    val context = LocalContext.current
    val folderReturn = LocalFolderReturnState.current
    val pages by repository.collectStateSlice("add_component_pages") { it.pages }
    val pendingCustomCardImport by com.example.globalminusone.data.customcard.CustomCardPanelImportBridge
        .pending
        .collectAsState()
    val targetPageId = remember(pages, currentPageIndex, lockedTargetPageId, pendingCustomCardImport?.target?.pageId) {
        resolveAddComponentTargetPageId(
            pages = pages,
            pendingImportPageId = pendingCustomCardImport?.target?.pageId,
            lockedTargetPageId = lockedTargetPageId,
            fallbackPageIndex = currentPageIndex
        )
    }
    var activeSubPage by remember {
        mutableStateOf(if (pendingCustomCardImport != null) "CUSTOM_CARD" else null)
    }
    LaunchedEffect(pendingCustomCardImport) {
        if (pendingCustomCardImport != null) activeSubPage = "CUSTOM_CARD"
    }
    var categoryQuery by remember { mutableStateOf("") }
    val shortcutScan = remember { AddModalScanController<DeviceShortcutsSnapshot>() }
    var shortcutRetryToken by remember { mutableIntStateOf(0) }
    var selectedGroup by rememberSaveable { mutableStateOf("全部") }
    val appsScan = remember { AddModalScanController<List<InstalledAppInfo>>() }
    var appsRetryToken by remember { mutableIntStateOf(0) }
    LaunchedEffect(activeSubPage, shortcutRetryToken) {
        if (activeSubPage == "SHORTCUT") {
            shortcutScan.runIfNeeded(
                logCode = "ADD_MODAL_SHORTCUT_SCAN_FAIL",
                failureMessage = "扫描本机快捷方式失败，已保留内置预设，点击可重试"
            ) {
                withContext(Dispatchers.IO) { DeviceShortcutDiscovery.scan(context) }
            }
        }
    }
    var websiteTitle by remember { mutableStateOf("") }
    var websiteUrl by remember { mutableStateOf("https://") }

    LaunchedEffect(activeSubPage, appsRetryToken) {
        if (activeSubPage == "APP") {
            appsScan.runIfNeeded(
                logCode = "ADD_MODAL_APP_SCAN_FAIL",
                failureMessage = "读取已安装应用失败，请检查系统权限后重试"
            ) {
                withContext(Dispatchers.IO) { AppAndIntentLauncher.getInstalledApps(context) }
            }
        }
    }

    val categories = remember { buildAddCatalogCategories() }

    val dismissWithCleanup: () -> Unit = {
        consumePendingCustomCardImportOnExit(pendingCustomCardImport)
        onDismiss()
    }

    val completeWithCleanup: () -> Unit = {
        consumePendingCustomCardImportOnExit(pendingCustomCardImport)
        onComplete()
    }

    fun addAndDismiss(item: ComponentItem, toastMsg: String): Boolean {
        val pageId = targetPageId
        val pageIndex = repository.state.value.pages.indexOfFirst { it.id == pageId }
        val prepared = if (pageIndex >= 0) repository.prepareNewComponent(pageIndex, item, targetContainerId) else item
        if (pageId == null || !repository.placeMenuComponent(pageId, targetContainerId, prepared, beforeComponentId, targetGridCell)) {
            Toast.makeText(context, "原页面、容器或插入位置已失效，未添加卡片", Toast.LENGTH_SHORT).show()
            return false
        }
        repository.selectComponent(prepared.id)
        Toast.makeText(context, toastMsg, Toast.LENGTH_SHORT).show()
        completeWithCleanup()
        return true
    }

    fun selectAction(kind: ActionPickerKind, shortcutComponent: String? = null) {
        val outcome = launchAddComponentActionPicker(
            repository = repository,
            targetPageId = targetPageId,
            launchPicker = { pageId ->
                context.activityEntryRequestsOrNull()?.openActionPicker(
                    ActionPickerRequest(
                        kind, pageId, targetContainerId, beforeComponentId, shortcutComponent,
                        targetGridCell?.first ?: -1, targetGridCell?.second ?: -1
                    )
                ) == true
            },
            onLaunched = {
                folderReturn?.clear()
                completeWithCleanup()
                com.example.globalminusone.service.OverlayService.start(
                    context,
                    com.example.globalminusone.service.OverlayService.ACTION_CLOSE_PANEL
                )
            }
        )
        when (outcome) {
            AddActionPickerOutcome.LAUNCHED -> Unit
            AddActionPickerOutcome.LAYOUT_LOCKED ->
                Toast.makeText(context, "布局已锁定，请先解锁", Toast.LENGTH_SHORT).show()
            AddActionPickerOutcome.INVALID_TARGET_PAGE ->
                Toast.makeText(context, "原页面已失效，请重新打开", Toast.LENGTH_SHORT).show()
            AddActionPickerOutcome.LAUNCH_FAILED ->
                Toast.makeText(context, "无法打开选择器页面", Toast.LENGTH_SHORT).show()
        }
    }

    val palette = LocalPanelPalette.current
    val tokens = currentPanelOverlayTokens(palette)
    PropertyModalBack { if (activeSubPage != null) activeSubPage = null else dismissWithCleanup() }

    GlobalMinusOneTheme(darkTheme = palette.isDark) {
        val colors = GmoTheme.colors
        val sheetShape = RoundedCornerShape(topStart = PanelOverlayRadii.Sheet, topEnd = PanelOverlayRadii.Sheet)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .overlayScrim(Color.Black, 0.36f)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { dismissWithCleanup() }
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding(),
                contentAlignment = Alignment.BottomCenter
            ) {
                val modalMaxWidthDp = TabletAdaptiveUiPolicy.resolveModalSheetMaxWidthDp(maxWidth.value)
                Surface(
                    modifier = Modifier
                        .then(if (modalMaxWidthDp != null) Modifier.widthIn(max = modalMaxWidthDp.dp) else Modifier)
                        .fillMaxWidth()
                        .fillMaxHeight(0.82f)
                        .overlaySheetMotion()
                        .clip(sheetShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {},
                    color = colors.sheetBg,
                    contentColor = colors.textPrimary,
                    border = null,
                    shadowElevation = 12.dp,
                    shape = sheetShape
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = GmoMetricsDp.SHEET_HORIZONTAL_PADDING.dp, vertical = 12.dp)
                    ) {
                        Box(
                            Modifier
                                .align(Alignment.CenterHorizontally)
                                .padding(bottom = 8.dp)
                                .size(width = 36.dp, height = 4.dp)
                                .clip(CircleShape)
                                .background(tokens.handle)
                        )
                        AddComponentHeaderRow(
                            activeSubPage = activeSubPage,
                            targetContainerId = targetContainerId,
                            targetGridCell = targetGridCell,
                            colors = colors,
                            onBack = { activeSubPage = null },
                            onDismiss = dismissWithCleanup
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            AddComponentModalBody(
                                activeSubPage = activeSubPage,
                                categories = categories,
                                categoryQuery = categoryQuery,
                                selectedGroup = selectedGroup,
                                appsScanState = appsScan.state,
                                shortcutScanState = shortcutScan.state,
                                websiteTitle = websiteTitle,
                                websiteUrl = websiteUrl,
                                pendingCustomCardImport = pendingCustomCardImport,
                                repository = repository,
                                targetPageId = targetPageId,
                                targetContainerId = targetContainerId,
                                beforeComponentId = beforeComponentId,
                                targetGridCell = targetGridCell,
                                folderReturn = folderReturn,
                                colors = colors,
                                onQueryChange = { categoryQuery = it },
                                onSelectGroup = { selectedGroup = it },
                                onRetryApps = { appsRetryToken += 1 },
                                onRetryShortcuts = { shortcutRetryToken += 1 },
                                onWebsiteTitleChange = { websiteTitle = it },
                                onWebsiteUrlChange = { websiteUrl = it },
                                onOpenSubPage = { activeSubPage = it },
                                onSelectAction = ::selectAction,
                                onAddAndDismiss = ::addAndDismiss,
                                onRequestBindWidget = onRequestBindWidget,
                                onDismiss = dismissWithCleanup
                            )
                        }
                    }
                }
            }
        }
    }
}

private val ADD_SUB_PAGE_TITLES = mapOf(
    "APP" to "选择应用",
    "SHORTCUT" to "选择或读取本机快捷方式",
    "SYSTEM_ACTION" to "识屏与系统动作",
    "SWITCH" to "通知栏开关",
    "STAT" to "系统与硬件统计",
    "WEBSITE" to "添加网址",
    "FILE" to "选择文件组件",
    "SHELL" to "添加 Shell 命令卡",
    "SUB_PANEL_ENTRY" to "添加子面板入口",
    "CUSTOM_CARD" to "选择自定义卡片",
    "VOLUME_STYLE" to "选择音量样式",
    "BRIGHTNESS_STYLE" to "选择亮度样式"
)

@Composable
private fun AddComponentHeaderRow(
    activeSubPage: String?,
    targetContainerId: String?,
    targetGridCell: Pair<Int, Int>?,
    colors: GmoColors,
    onBack: () -> Unit,
    onDismiss: () -> Unit
) {
    val title = activeSubPage?.let { ADD_SUB_PAGE_TITLES[it] } ?: when {
        targetContainerId != null -> "向容器添加项目"
        targetGridCell != null -> "添加至第${targetGridCell.second + 1}行 · 第${targetGridCell.first + 1}列"
        else -> "添加组件"
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (activeSubPage != null) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(colors.surfaceCard)
                    .clickable(onClick = onBack)
            ) {
                Icon(Icons.Rounded.ArrowBack, contentDescription = "返回", tint = colors.textPrimary, modifier = Modifier.size(16.dp))
            }
        }
        Text(
            text = title,
            color = colors.textPrimary,
            style = GmoTypography.sheetTitle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(colors.surfaceCard)
                .clickable(onClick = onDismiss)
        ) {
            Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = colors.textSecondary, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun AddComponentModalBody(
    activeSubPage: String?,
    categories: List<AddCategoryItem>,
    categoryQuery: String,
    selectedGroup: String,
    appsScanState: AddModalScanState<List<InstalledAppInfo>>,
    shortcutScanState: AddModalScanState<DeviceShortcutsSnapshot>,
    websiteTitle: String,
    websiteUrl: String,
    pendingCustomCardImport: com.example.globalminusone.data.customcard.PanelCustomCardImportResult?,
    repository: MinusOneRepository,
    targetPageId: String?,
    targetContainerId: String?,
    beforeComponentId: String?,
    targetGridCell: Pair<Int, Int>?,
    folderReturn: com.example.globalminusone.ui.panel.FolderReturnState?,
    colors: GmoColors,
    onQueryChange: (String) -> Unit,
    onSelectGroup: (String) -> Unit,
    onRetryApps: () -> Unit,
    onRetryShortcuts: () -> Unit,
    onWebsiteTitleChange: (String) -> Unit,
    onWebsiteUrlChange: (String) -> Unit,
    onOpenSubPage: (String) -> Unit,
    onSelectAction: (ActionPickerKind, String?) -> Unit,
    onAddAndDismiss: (ComponentItem, String) -> Boolean,
    onRequestBindWidget: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val addUnit: (ComponentItem, String) -> Unit = { item, msg -> onAddAndDismiss(item, msg) }
    val installedApps = (appsScanState as? AddModalScanState.Ready)?.data.orEmpty()
    val loadingApps = appsScanState is AddModalScanState.Loading
    val appsError = (appsScanState as? AddModalScanState.Failed)?.message
    val shortcutSnapshot = (shortcutScanState as? AddModalScanState.Ready)?.data
    val loadingShortcuts = shortcutScanState is AddModalScanState.Loading
    val shortcutError = (shortcutScanState as? AddModalScanState.Failed)?.message
    when (activeSubPage) {
        "CUSTOM_CARD" -> com.example.globalminusone.ui.panel.customcard.AddComponentCustomCardSubPage(
            repository = repository,
            accent = colors.accent,
            primaryText = colors.textPrimary,
            secondaryText = colors.textSecondary,
            itemBg = colors.surfaceCard,
            itemBorderColor = colors.hairline,
            onAdd = onAddAndDismiss,
            onDismissModal = onDismiss,
            targetPageId = targetPageId,
            targetContainerId = targetContainerId,
            beforeComponentId = beforeComponentId,
            targetGridCell = targetGridCell,
            initialImport = pendingCustomCardImport,
            onConsumeInitialImport = {
                pendingCustomCardImport?.let {
                    com.example.globalminusone.data.customcard.CustomCardPanelImportBridge.consume(it.sequence)
                }
            }
        )
        "SHELL" -> AddComponentShellSubPage(onAdd = addUnit)
        "SUB_PANEL_ENTRY" -> SubPanelAddEntrySubPage(repository = repository, onAddEntry = onAddAndDismiss)
        "VOLUME_STYLE" -> AddComponentSliderStyleSubPage(isVolume = true, onAdd = onAddAndDismiss)
        "BRIGHTNESS_STYLE" -> AddComponentSliderStyleSubPage(isVolume = false, onAdd = onAddAndDismiss)
        "FILE" -> AddComponentFileSubPage(
            repository = repository,
            targetPageId = targetPageId,
            targetContainerId = targetContainerId,
            beforeComponentId = beforeComponentId,
            targetGridCell = targetGridCell,
            folderReturn = folderReturn,
            colors = colors,
            onAddAndDismiss = onAddAndDismiss,
            onDismiss = onDismiss
        )
        "APP" -> AddComponentAppSubPage(
            installedApps = installedApps,
            loadingApps = loadingApps,
            loadError = appsError,
            onRetryLoad = onRetryApps,
            onAdd = addUnit
        )
        "SHORTCUT" -> AddComponentShortcutSubPage(
            shortcutSnapshot = shortcutSnapshot,
            loadingShortcuts = loadingShortcuts,
            scanError = shortcutError,
            onRetryScan = onRetryShortcuts,
            onSelectAction = onSelectAction,
            onOpenShell = { onOpenSubPage("SHELL") },
            onAdd = addUnit
        )
        "SYSTEM_ACTION" -> AddComponentSystemActionSubPage(colors = colors, onAddAndDismiss = onAddAndDismiss)
        "SWITCH", "STAT" -> AddComponentQuickListSubPage(
            isSwitch = activeSubPage == "SWITCH",
            colors = colors,
            onAddAndDismiss = onAddAndDismiss
        )
        "WEBSITE" -> AddComponentWebsiteSubPage(
            websiteTitle = websiteTitle,
            websiteUrl = websiteUrl,
            colors = colors,
            onTitleChange = onWebsiteTitleChange,
            onUrlChange = onWebsiteUrlChange,
            onAddAndDismiss = onAddAndDismiss
        )
        else -> AddComponentCatalogView(
            categories = categories,
            query = categoryQuery,
            selectedGroup = selectedGroup,
            colors = AddCatalogPalette(
                accent = colors.accent,
                inputBg = colors.surfaceWell,
                itemBg = colors.surfaceCard,
                itemBorderColor = colors.hairline,
                primaryText = colors.textPrimary,
                secondaryText = colors.textSecondary
            ),
            host = AddCatalogHost(
                repository = repository,
                targetPageId = targetPageId,
                targetContainerId = targetContainerId,
                beforeComponentId = beforeComponentId,
                targetGridCell = targetGridCell,
                folderReturn = folderReturn,
                onOpenSubPage = onOpenSubPage,
                onSelectAction = { onSelectAction(it, null) },
                onAddAndDismiss = onAddAndDismiss,
                onRequestBindWidget = onRequestBindWidget,
                onDismiss = onDismiss
            ),
            onQueryChange = onQueryChange,
            onSelectGroup = onSelectGroup
        )
    }
}

@Composable
private fun AddComponentFileSubPage(
    repository: MinusOneRepository,
    targetPageId: String?,
    targetContainerId: String?,
    beforeComponentId: String?,
    targetGridCell: Pair<Int, Int>?,
    folderReturn: com.example.globalminusone.ui.panel.FolderReturnState?,
    colors: GmoColors,
    onAddAndDismiss: (ComponentItem, String) -> Boolean,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("文件在当前负一屏面板内浏览和预览。", color = colors.textSecondary, style = GmoTypography.hint)
        GmoSectionCard(
            modifier = Modifier
                .clip(RoundedCornerShape(GmoMetricsDp.CARD_RADIUS.dp))
                .clickable {
                    onAddAndDismiss(
                        ComponentItem(type = ComponentType.FILE_BROWSER, title = "文件浏览", iconName = "folder", w = 32, h = 8),
                        "已添加文件浏览入口"
                    )
                },
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
            colors = colors
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    modifier = Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(colors.accentSoft),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Folder, null, tint = colors.accent, modifier = Modifier.size(20.dp))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("文件浏览器 · 浏览已授权目录", color = colors.textPrimary, style = GmoTypography.rowLabel, fontWeight = FontWeight.SemiBold)
                    Text("在负一屏内嵌可拖拽小窗浏览目录与文件", color = colors.textSecondary, style = GmoTypography.hint)
                }
            }
        }
        GmoSectionCard(
            modifier = Modifier
                .clip(RoundedCornerShape(GmoMetricsDp.CARD_RADIUS.dp))
                .clickable {
                    val latest = repository.state.value
                    if (latest.advancedConfig.layoutLocked) {
                        Toast.makeText(context, "布局已锁定，请先解锁", Toast.LENGTH_SHORT).show()
                    } else latest.pages.firstOrNull { it.id == targetPageId }?.let { page ->
                        folderReturn?.clear()
                        onDismiss()
                        PanelFileBrowser.requestFile(
                            context,
                            page.id,
                            targetContainerId = targetContainerId,
                            beforeId = beforeComponentId,
                            targetGridCell = targetGridCell
                        )
                    }
                },
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
            colors = colors
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    modifier = Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(colors.accentSoft),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Add, null, tint = colors.accent, modifier = Modifier.size(20.dp))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("选择具体文件 · 创建文件快捷卡", color = colors.textPrimary, style = GmoTypography.rowLabel, fontWeight = FontWeight.SemiBold)
                    Text("系统选择器仅用于选取文件，取消不会创建卡片", color = colors.textSecondary, style = GmoTypography.hint)
                }
            }
        }
    }
}

@Composable
private fun AddComponentSystemActionSubPage(
    colors: GmoColors,
    onAddAndDismiss: (ComponentItem, String) -> Boolean
) {
    val systemActions = remember {
        listOf(
            ComponentType.ACTION_REGION_SCREENSHOT to "自由框选区域、标注、保存、识字、原位翻译或提图",
            ComponentType.ACTION_SCREEN_ASSISTANT to "仿 ColorOS 小布识屏：屏幕选字、局部翻译、多图提取",
            ComponentType.ACTION_BREENO_TOUCH to "探测并调用系统小布识屏（无障碍 / Shizuku / Root，与内置独立）",
            ComponentType.ACTION_SCREENSHOT to "触发系统整屏截屏",
            ComponentType.ACTION_LOCK to "一键锁屏",
            ComponentType.ACTION_HOME to "返回系统桌面",
            ComponentType.ACTION_BACK to "收起面板",
            ComponentType.ACTION_RECENTS to "打开最近任务多任务界面",
            ComponentType.ACTION_NOTIFICATIONS to "下拉展开系统通知栏",
            ComponentType.ACTION_VOICE_ASSIST to "唤起系统默认语音助手",
            ComponentType.ACTION_WECHAT_SCAN to "直达微信扫一扫界面"
        )
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items(systemActions, key = { it.first.cnum }) { (actionType, desc) ->
            GmoSectionCard(
                modifier = Modifier
                    .clip(RoundedCornerShape(GmoMetricsDp.CARD_RADIUS.dp))
                    .clickable {
                        onAddAndDismiss(
                            ComponentItem(
                                type = actionType,
                                title = actionType.label,
                                w = actionType.defaultW,
                                h = actionType.defaultH
                            ),
                            "已添加「${actionType.label}」"
                        )
                    },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                colors = colors
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(actionType.label, color = colors.textPrimary, style = GmoTypography.rowLabel, fontWeight = FontWeight.SemiBold)
                        Text(desc, color = colors.textSecondary, style = GmoTypography.hint)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Icon(Icons.Rounded.Add, contentDescription = null, tint = colors.accent, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun AddComponentQuickListSubPage(
    isSwitch: Boolean,
    colors: GmoColors,
    onAddAndDismiss: (ComponentItem, String) -> Boolean
) {
    val items = remember(isSwitch) {
        if (isSwitch) {
            listOf(
                ComponentType.SWITCH_WIFI, ComponentType.SWITCH_BLUETOOTH, ComponentType.SWITCH_TORCH,
                ComponentType.SWITCH_RINGER, ComponentType.SWITCH_MUTE, ComponentType.SWITCH_VIBRATE,
                ComponentType.SWITCH_LOCATION, ComponentType.SWITCH_HOTSPOT, ComponentType.SWITCH_NFC,
                ComponentType.SWITCH_AIRPLANE, ComponentType.SWITCH_AUTO_BRIGHTNESS, ComponentType.SWITCH_AUTO_ROTATE,
                ComponentType.SWITCH_KEEP_AWAKE, ComponentType.SWITCH_EYE_CARE
            )
        } else {
            listOf(
                ComponentType.STAT_BATTERY_BAR, ComponentType.STAT_BATTERY_DETAIL, ComponentType.STAT_RAM,
                ComponentType.STAT_ROM, ComponentType.STAT_UPTIME, ComponentType.STAT_SCREEN_TIME,
                ComponentType.STAT_DATA_TRAFFIC, ComponentType.STAT_APP_COUNT, ComponentType.STAT_NOTIF_COUNT,
                ComponentType.STAT_UNLOCK_COUNT
            )
        }
    }
    val prefix = if (isSwitch) "已添加开关" else "已添加统计卡"
    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items(items, key = { it.cnum }) { compType ->
            GmoSectionCard(
                modifier = Modifier
                    .clip(RoundedCornerShape(GmoMetricsDp.CARD_RADIUS.dp))
                    .clickable {
                        onAddAndDismiss(
                            ComponentItem(
                                type = compType,
                                title = compType.label,
                                w = compType.defaultW,
                                h = compType.defaultH
                            ),
                            "$prefix「${compType.label}」"
                        )
                    },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 11.dp),
                colors = colors
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(compType.label, color = colors.textPrimary, style = GmoTypography.rowLabel, modifier = Modifier.weight(1f))
                    Icon(Icons.Rounded.Add, contentDescription = null, tint = colors.accent, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun AddComponentWebsiteSubPage(
    websiteTitle: String,
    websiteUrl: String,
    colors: GmoColors,
    onTitleChange: (String) -> Unit,
    onUrlChange: (String) -> Unit,
    onAddAndDismiss: (ComponentItem, String) -> Boolean
) {
    val context = LocalContext.current
    val wellShape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GmoSectionCaption(title = "书签信息")
            GmoSectionCard(colors = colors) {
                Text("网站标题", style = GmoTypography.hint, color = colors.textSecondary)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 40.dp)
                        .clip(wellShape)
                        .background(colors.surfaceWell)
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (websiteTitle.isEmpty()) Text("自定义网址", color = colors.textMuted, fontSize = 13.sp)
                    BasicTextField(
                        value = websiteTitle,
                        onValueChange = onTitleChange,
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        textStyle = TextStyle(color = colors.textPrimary, fontSize = 13.sp),
                        cursorBrush = SolidColor(colors.accent)
                    )
                }
                Text("网址 URL", style = GmoTypography.hint, color = colors.textSecondary)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 40.dp)
                        .clip(wellShape)
                        .background(colors.surfaceWell)
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    BasicTextField(
                        value = websiteUrl,
                        onValueChange = onUrlChange,
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        textStyle = TextStyle(color = colors.textPrimary, fontSize = 13.sp),
                        cursorBrush = SolidColor(colors.accent)
                    )
                }
            }
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 42.dp)
                .clip(RoundedCornerShape(GmoMetricsDp.CTA_RADIUS.dp))
                .background(colors.ctaPrimaryBg)
                .clickable {
                    val normalizedUrl = normalizeWebsiteBookmarkUrl(websiteUrl)
                    if (normalizedUrl == null) {
                        Toast.makeText(context, "请输入有效的 http/https 网址", Toast.LENGTH_SHORT).show()
                        return@clickable
                    }
                    val title = if (websiteTitle.isNotBlank()) websiteTitle.trim() else "自定义网址"
                    onAddAndDismiss(
                        ComponentItem(type = ComponentType.WEBSITE_LINK, title = title, intentUri = normalizedUrl, w = 32, h = 6),
                        "已添加网站「$title」"
                    )
                }
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            Text("确认添加", style = GmoTypography.ctaLabel, color = colors.ctaPrimaryFg)
        }
    }
}

internal fun resolveAddComponentTargetPageId(
    pages: List<com.example.globalminusone.data.PageConfig>,
    pendingImportPageId: String?,
    lockedTargetPageId: String?,
    fallbackPageIndex: Int
): String? {
    if (!pendingImportPageId.isNullOrBlank() && pages.any { it.id == pendingImportPageId }) {
        return pendingImportPageId
    }
    if (!lockedTargetPageId.isNullOrBlank()) {
        return lockedTargetPageId.takeIf { id -> pages.any { it.id == id } }
    }
    return pages.getOrNull(fallbackPageIndex)?.id
}

private fun buildAddCatalogCategories(): List<AddCategoryItem> = listOf(
    // 常用直达
    AddCategoryItem(1, "应用", Icons.Rounded.Apps, "已安装的应用与小窗入口", "常用直达"),
    AddCategoryItem(23, "文件夹", Icons.Rounded.Folder, "缩略图标预览，点击展开子卡片", "常用直达"),
    AddCategoryItem(3, "快捷方式", Icons.Rounded.FlashlightOn, "读取本机快捷入口与实用动作", "常用直达"),
    AddCategoryItem(7, "Shell 命令", Icons.Rounded.Bolt, "一键执行脚本（普通/Shizuku/Root）", "常用直达"),
    AddCategoryItem(28, "识屏与系统动作", Icons.Rounded.CropFree, "区域截屏/全局识屏/小布识屏/锁屏/截图等", "常用直达"),
    AddCategoryItem(9, "桌面小部件", Icons.Rounded.Widgets, "嵌入系统桌面 AppWidget", "常用直达"),
    AddCategoryItem(4, "网站书签", Icons.Rounded.Language, "网址快捷入口与独立浏览器", "常用直达"),
    AddCategoryItem(6, "文件与目录", Icons.Rounded.Folder, "面板内文件浏览或文件快捷卡", "常用直达"),
    // 容器与排版
    AddCategoryItem(24, "网格容器", Icons.Rounded.GridView, "页面内多列网格自动排布子项", "容器与排版"),
    AddCategoryItem(10, "自由容器", Icons.Rounded.Dashboard, "页面内自由坐标与缩放摆放子项", "容器与排版"),
    AddCategoryItem(33, "子面板入口", Icons.Rounded.Layers, "点击切换至独立/继承尺寸子面板，支持嵌套", "容器与排版"),
    AddCategoryItem(16, "应用抽屉", Icons.Rounded.Apps, "带首字母索引的全部应用网格", "容器与排版"),
    AddCategoryItem(30, "键盘快启", Icons.Rounded.Keyboard, "免系统输入法，按首字母/拼写/数字/九宫格快速定位启动应用", "容器与排版"),
    AddCategoryItem(20, "最近运行", Icons.Rounded.History, "快速切换近期使用的应用", "容器与排版"),
    AddCategoryItem(11, "底部操作栏", Icons.Rounded.Dashboard, "快捷加号与面板菜单栏", "容器与排版"),
    // 系统控制与状态
    AddCategoryItem(21, "控制中心开关", Icons.Rounded.Tune, "Wi-Fi/蓝牙/手电筒/响铃等", "系统控制与状态"),
    AddCategoryItem(18, "音量控制", Icons.Rounded.VolumeUp, "支持横条 / 竖条 / 单图标弹出", "系统控制与状态"),
    AddCategoryItem(19, "亮度控制", Icons.Rounded.BrightnessMedium, "支持横条 / 竖条 / 单图标弹出", "系统控制与状态"),
    AddCategoryItem(17, "电池电量条", Icons.Rounded.BatteryChargingFull, "实时电量百分比，点击展开活动/功耗/网速监控", "系统控制与状态"),
    AddCategoryItem(25, "电量详情", Icons.Rounded.BatteryChargingFull, "实时电量、温度与电压，点击展开活动与功耗监控", "系统控制与状态"),
    AddCategoryItem(22, "硬件与使用统计", Icons.Rounded.Storage, "网速/内存/使用排行（支持各应用详情、24h分布与活跃活动）", "系统控制与状态"),
    // 内容与高级工具
    AddCategoryItem(14, "随手便签", Icons.Rounded.EditNote, "随时记录与编辑文本笔记", "内容与高级工具"),
    AddCategoryItem(29, "剪贴板卡片", Icons.Rounded.ContentPaste, "最近剪贴历史快速查看与复制", "内容与高级工具"),
    AddCategoryItem(34, "轻量计算器", Icons.Rounded.Calculate, "侧滑即算，支持括号运算与结果一键复制", "内容与高级工具"),
    AddCategoryItem(35, "悬浮倒计时", Icons.Rounded.AccessTime, "常用预设倒计时，收起面板继续计时", "内容与高级工具"),
    AddCategoryItem(36, "剪贴板转二维码", Icons.Rounded.QrCodeScanner, "剪贴板链接或文本瞬间生成离线二维码", "内容与高级工具"),
    AddCategoryItem(37, "临时中转站", Icons.Rounded.SwapHoriz, "跨应用暂存图文与分享内容，支持阅后即焚", "内容与高级工具"),
    AddCategoryItem(39, "自定义卡片", Icons.Rounded.Code, "导入并运行自定义 JSON / HTML·JS 功能卡片，内置指南与官方示例", "内容与高级工具"),
    AddCategoryItem(40, "AI 管家", Icons.Rounded.AutoAwesome, "内置流式对话、运行诊断与截屏识图快捷卡片", "内容与高级工具"),
    AddCategoryItem(38, "媒体播控", Icons.Rounded.PlayArrow, "切歌、播放暂停、音量步进与音频输出切换", "系统控制与状态"),
    AddCategoryItem(8, "单张图片", Icons.Rounded.Image, "展示自定义相册图片", "内容与高级工具"),
    AddCategoryItem(15, "图片魔方", Icons.Rounded.ViewAgenda, "多图自动轮播或点击翻页", "内容与高级工具"),
    AddCategoryItem(12, "文字标签", Icons.Rounded.TextFields, "自定义标题或分组说明文字", "内容与高级工具"),
    AddCategoryItem(13, "每日一言", Icons.Rounded.FormatQuote, "随机展示精选句子", "内容与高级工具"),
    AddCategoryItem(5, "联系人直拨", Icons.Rounded.Person, "一键查看或呼叫指定联系人", "内容与高级工具"),
    AddCategoryItem(2, "应用活动 (Activity)", Icons.Rounded.Explore, "直达应用内公开页面", "内容与高级工具")
)
