package com.example.globalminusone.ui.panel.cards

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.globalminusone.core.color.wcagRelativeLuminance
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.service.WidgetHostManager
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.LocalPanelPalette

internal fun shouldDetachWidgetHostFromPreviousParent(previousParent: Any?, targetContainer: Any): Boolean =
    previousParent != null && previousParent !== targetContainer

internal fun shouldReleaseWidgetHostCallbacks(currentParent: Any?, releasingContainer: Any): Boolean =
    currentParent == null || currentParent === releasingContainer

@Composable
internal fun AppWidgetCardContent(
    item: ComponentItem,
    factory: WidgetCardViewFactory,
    widgetSafeMode: Boolean = false,
    onLongPressEdit: (() -> Unit)? = null
) {
    val cardColors = LocalCardColors.current
    if (widgetSafeMode) {
        Box(modifier = Modifier.fillMaxSize().padding(6.dp), contentAlignment = Alignment.Center) {
            Text(
                text = "安全模式已暂停渲染",
                color = cardColors.textSecondary,
                fontSize = 11.sp,
                textAlign = TextAlign.Center
            )
        }
        return
    }
    val context = LocalContext.current
    val isEditMode = LocalIsEditMode.current
    val panelOpen = LocalPanelOpen.current
    val currentOnLongPressEdit by rememberUpdatedState(onLongPressEdit)
    var retryToken by remember(item.widgetId) { mutableIntStateOf(0) }

    val rawHostView = remember(factory, context, item.widgetId, retryToken) {
        if (item.widgetId > 0) factory.createHostView(context, item.widgetId) else null
    }
    val hostView = rawHostView?.takeUnless {
        (it as? WidgetHostManager.SafeAppWidgetHostView)?.isDisposed == true
    }
    LaunchedEffect(panelOpen, item.widgetId, hostView) {
        if (panelOpen && item.widgetId > 0 && hostView == null) retryToken++
    }

    if (hostView != null) {
        AppWidgetAndroidViewContainer(hostView, item, isEditMode) { currentOnLongPressEdit?.invoke() }
    } else {
        AppWidgetPlaceholderBox(item.widgetId > 0, isEditMode, cardColors) { retryToken++ }
    }
}

@Composable
private fun AppWidgetAndroidViewContainer(
    hostView: android.appwidget.AppWidgetHostView,
    item: ComponentItem,
    isEditMode: Boolean,
    onLongPressEdit: () -> Unit
) {
    val theme = LocalPanelPalette.current.themeConfig
    val provider = hostView.appWidgetInfo?.provider
    val needsClockBacking = provider?.packageName == "com.android.deskclock" &&
        provider?.className == "com.android.alarmclock.AnalogAppWidgetProvider" &&
        item.bgColorHex == null && item.bgAlphaPercent !in 0..100 &&
        theme.cardBackground && theme.cardBgAlphaPercent == 100 &&
        wcagRelativeLuminance(theme.defaultCardBgColorHex) >= 0.8f
    key(hostView) {
        AndroidView(
            factory = { ctx ->
                android.widget.FrameLayout(ctx).also { container ->
                    syncAndAttachWidgetHostView(container, hostView, isEditMode, onLongPressEdit)
                }
            },
            update = { container ->
                syncAndAttachWidgetHostView(container, hostView, isEditMode, onLongPressEdit)
            },
            onRelease = { container ->
                clearDetachedWidgetHostChildren(container, keepHostView = null)
                if (shouldReleaseWidgetHostCallbacks(hostView.parent, container)) {
                    (hostView as? WidgetHostManager.SafeAppWidgetHostView)?.clearHostCallbacks(container)
                }
                if (hostView.parent === container) container.removeView(hostView)
                container.removeAllViews()
            },
            modifier = Modifier.fillMaxSize().background(if (needsClockBacking) Color(0xFF202124) else Color.Transparent)
        )
    }
}

@Composable
private fun AppWidgetPlaceholderBox(
    canRetry: Boolean,
    isEditMode: Boolean,
    cardColors: CardColorPalette,
    onRetry: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(if (canRetry) Modifier.clickable(enabled = !isEditMode, onClick = onRetry) else Modifier),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = if (canRetry) "小部件加载失败 · 点击重试" else "未绑定小部件",
            color = if (canRetry && !isEditMode) cardColors.accent else cardColors.textSecondary,
            fontSize = 11.sp,
            textAlign = TextAlign.Center
        )
    }
}

private fun clearDetachedWidgetHostChildren(
    container: android.view.ViewGroup,
    keepHostView: android.view.View?
) {
    for (index in 0 until container.childCount) {
        val child = container.getChildAt(index)
        if (child !== keepHostView) {
            (child as? WidgetHostManager.SafeAppWidgetHostView)?.clearHostCallbacks(container)
        }
    }
}

private fun syncAndAttachWidgetHostView(
    container: android.widget.FrameLayout,
    hostView: android.appwidget.AppWidgetHostView,
    isEditMode: Boolean,
    onLongPressEdit: () -> Unit
) {
    (hostView as? WidgetHostManager.SafeAppWidgetHostView)?.apply {
        activeHostOwner = container
        blockInteractionForEdit = isEditMode
        onHostLongPress = if (!isEditMode) onLongPressEdit else null
    }
    val previousParent = hostView.parent as? android.view.ViewGroup
    if (previousParent != null && shouldDetachWidgetHostFromPreviousParent(previousParent, container)) {
        previousParent.removeView(hostView)
    }
    if (hostView.parent == null) {
        clearDetachedWidgetHostChildren(container, keepHostView = hostView)
        container.removeAllViews()
        container.addView(
            hostView,
            android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
    }
}

@Composable
internal fun SingleImageCardContent(
    item: ComponentItem, onOpenMainApp: () -> Unit,
    imageRevisions: (android.content.Context) -> kotlinx.coroutines.flow.StateFlow<Map<String, Long>>
) {
    val context = LocalContext.current
    val cardColors = LocalCardColors.current
    val isEditMode = LocalIsEditMode.current
    val rawUri = item.imageUri.trim()
    val accessRevisions by remember(context) { imageRevisions(context) }.collectAsState()
    val accessRevision = accessRevisions[rawUri] ?: 0L
    val cachedBitmap = remember(rawUri, accessRevision) {
        if (rawUri.isNotEmpty()) {
            com.example.globalminusone.system.peekCardImageBitmap(rawUri, revision = accessRevision)
        } else null
    }

    val decodeState by produceState<Triple<String, ImageBitmap?, String?>>(
        initialValue = if (rawUri.isNotEmpty()) Triple(rawUri, cachedBitmap, null) else Triple("", null, null),
        key1 = context,
        key2 = rawUri,
        key3 = accessRevision
    ) {
        if (rawUri.isEmpty()) {
            value = Triple("", null, null)
            return@produceState
        }
        val peeked = com.example.globalminusone.system.peekCardImageBitmap(rawUri, revision = accessRevision)
        if (peeked != null) {
            value = Triple(rawUri, peeked, null)
            return@produceState
        }
        // Keep the last good image while the same resource is refreshed. Never show an old URI's image.
        if (value.first != rawUri || value.second == null) value = Triple(rawUri, null, null)
        val decoded: Pair<ImageBitmap?, String?> = try {
            com.example.globalminusone.system.loadCardImageBitmap(context, rawUri, revision = accessRevision) to null
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            com.example.globalminusone.data.diagnostics.AppRuntimeLogStore.warn(
                com.example.globalminusone.data.diagnostics.RuntimeLogCategory.OVERLAY,
                "CARD_IMAGE_DECODE_FAIL",
                failure.javaClass.simpleName
            )
            null to when (failure) {
                is SecurityException -> "图片读取权限已失效"
                is java.io.FileNotFoundException -> "图片已移动或无法访问"
                else -> "图片内容无法解码或不完整"
            }
        } catch (_: OutOfMemoryError) {
            null to "图片过大，暂时无法加载"
        }
        value = Triple(rawUri, decoded.first, decoded.second)
    }

    val bitmap = cachedBitmap ?: decodeState.second.takeIf { decodeState.first == rawUri }
    val loadFailed = bitmap == null && decodeState.first == rawUri && decodeState.third != null

    when {
        rawUri.isNotEmpty() && bitmap != null -> {
            Image(
                bitmap = bitmap,
                contentDescription = item.title.ifBlank { "图片卡片" },
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        rawUri.isNotEmpty() && loadFailed -> {
            BoxWithConstraints(Modifier.fillMaxSize()
                .clickable(enabled = !isEditMode) { onOpenMainApp() }
                .semantics(mergeDescendants = true) {
                    contentDescription = "${decodeState.third.orEmpty()}，点击重新选择图片"
                }.padding(6.dp)) {
                val compact = maxWidth < 132.dp || maxHeight < 80.dp
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Icon(Icons.Rounded.Image, null, tint = cardColors.textSecondary, modifier = Modifier.size(20.dp))
                    if (!compact) Text(decodeState.third.orEmpty(), color = cardColors.textPrimary,
                        fontSize = 10.sp, lineHeight = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center)
                    Text(if (compact) "重选图片" else "点击重新选择图片", color = cardColors.accent,
                        fontSize = 10.sp, lineHeight = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                }
            }
        }
        rawUri.isNotEmpty() -> {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(text = "加载图片中…", color = cardColors.textSecondary, fontSize = 10.sp)
            }
        }
        else -> {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(enabled = !isEditMode) { onOpenMainApp() },
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Rounded.Image,
                        contentDescription = null,
                        tint = cardColors.accent,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "点击设置图片",
                        color = cardColors.textSecondary,
                        fontSize = 10.sp
                    )
                }
            }
        }
    }
}
