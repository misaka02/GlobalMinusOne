package com.example.globalminusone.ui.panel.cards

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.sp
import com.example.globalminusone.ui.AppIcons as Icons
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.MinusOneRepository
import kotlinx.coroutines.delay

fun nextPhotoCubeIndex(index: Int, count: Int): Int = if (count <= 0) 0 else (index + 1).mod(count)

/** Composition visibility is controlled by the panel owner; inactive cards release their bitmap. */
@Composable
fun PhotoCubeCard(
    item: ComponentItem,
    active: Boolean,
    onChoose: () -> Unit,
    onIntervalChange: (Int) -> Boolean = { true },
    playing: Boolean = active,
    isEditMode: Boolean = false
) {
    val context = LocalContext.current
    val effectiveEditMode = isEditMode || LocalIsEditMode.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var resumed by remember(lifecycle) { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, _ -> resumed = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val running = active && resumed
    val uris = remember(item.photoCubeUris) { item.photoCubeUris.distinct() }
    var index by remember(item.id, uris) { mutableIntStateOf(0) }
    var interval by remember(item.photoCubeIntervalSeconds) { mutableIntStateOf(item.photoCubeIntervalSeconds.coerceIn(2, 60)) }
    val revisions by remember(context) { MinusOneRepository.getInstance(context).imageAccessRevisions }.collectAsState()
    val revisionKeys = remember(uris, revisions) { uris.map { revisions[it] ?: 0L } }
    val requestedUri = uris.getOrNull(index.coerceIn(0, (uris.size - 1).coerceAtLeast(0)))
    val currentRevision = requestedUri?.let { revisions[it] ?: 0L } ?: 0L
    val cachedBitmap = remember(running, requestedUri, currentRevision) {
        if (running && requestedUri != null) {
            com.example.globalminusone.system.peekCardImageBitmap(requestedUri, maxEdge = 1024, revision = currentRevision)
        } else null
    }
    var failed by remember(item.id, uris, revisionKeys) { mutableStateOf(emptySet<Int>()) }
    val frame by produceState<Pair<String, ImageBitmap>?>(
        initialValue = cachedBitmap?.let { requestedUri!! to it },
        running,
        uris,
        index,
        revisionKeys
    ) {
        if (!running || requestedUri == null) {
            value = null
            return@produceState
        }
        if (cachedBitmap != null) {
            value = requestedUri to cachedBitmap
            failed = failed - index
            return@produceState
        }
        if (value?.first !in uris) value = null
        val loaded = try {
            com.example.globalminusone.system.loadCardImageBitmap(
                context,
                requestedUri,
                maxEdge = 1024,
                revision = currentRevision
            )
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
        value = loaded?.let { requestedUri to it }
        failed = if (loaded == null) failed + index else failed - index
    }
    val bitmap = if (running) (cachedBitmap ?: frame?.second) else null
    LaunchedEffect(running, playing, uris, index, interval, failed, bitmap) {
        if (running && playing && uris.size > 1 && failed.size < uris.size && (bitmap != null || index in failed)) {
            delay(if (index in failed) 500L else interval * 1000L)
            index = nextPhotoCubeIndex(index, uris.size)
        }
    }
    var menuOpen by remember(item.id) { mutableStateOf(false) }
    val cardAnchorTracker = remember(item.id) { ActionSheetAnchorTracker() }
    val menuButtonTracker = remember(item.id) { ActionSheetAnchorTracker() }
    var menuAnchorBounds by remember(item.id) { mutableStateOf<Rect?>(null) }
    val panelOpen = LocalPanelOpen.current
    LaunchedEffect(panelOpen, effectiveEditMode) {
        if (!panelOpen || effectiveEditMode) {
            menuOpen = false
            menuAnchorBounds = null
        }
    }
    AppContextActionSheetHost(
        visible = menuOpen && !effectiveEditMode,
        model = AppContextSheetModel(
            title = "图片魔方",
            subtitle = "${uris.size} 张图片 · 每 ${interval} 秒切换",
            primaryTiles = listOf(
                AppContextSheetAction("选择图片", Icons.Rounded.Image) {
                    menuOpen = false
                    if (!effectiveEditMode) onChoose()
                }
            ),
            secondaryActions = emptyList(),
            destructiveActions = emptyList(),
            segmentedGroups = listOf(
                AppContextSheetSegmentGroup(
                    title = "轮播间隔",
                    options = listOf(2, 5, 10, 30).map { seconds ->
                        AppContextSheetSegment("${seconds}秒", interval == seconds) {
                            if (onIntervalChange(seconds)) {
                                interval = seconds
                                menuOpen = false
                            } else {
                                Toast.makeText(context, "保存轮播间隔失败，请检查布局锁定或稍后重试", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                )
            )
        ),
        onDismiss = { menuOpen = false; menuAnchorBounds = null },
        anchorBoundsInRoot = menuAnchorBounds
    )
    Box(Modifier.fillMaxSize().onGloballyPositioned(cardAnchorTracker::onPositioned)) {
        Box(Modifier.fillMaxSize().clickable(enabled = !effectiveEditMode) {
            if (uris.isEmpty() || failed.size == uris.size) onChoose()
            else if (uris.size > 1) index = nextPhotoCubeIndex(index, uris.size)
        }, contentAlignment = Alignment.Center) {
            bitmap?.let { Image(it, "图片 ${index + 1}", Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            if (bitmap == null) Text(if (uris.isEmpty()) "点击选择多张图片" else if (failed.size == uris.size) "图片不可读取，点击重选" else if (index in failed) "正在跳过坏图" else "图片载入中",
                Modifier.padding(horizontal = 8.dp), fontSize = 11.sp)
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(6.dp)
                .size(28.dp)
                .onGloballyPositioned(menuButtonTracker::onPositioned)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.38f))
                .clickable(enabled = !effectiveEditMode) {
                    menuAnchorBounds = menuButtonTracker.snapshotBoundsInRoot() ?: cardAnchorTracker.snapshotBoundsInRoot()
                    menuOpen = true
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.MoreVert, "图片魔方设置", tint = Color.White, modifier = Modifier.size(16.dp))
        }
        if (uris.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.Black.copy(alpha = 0.42f))
            ) {
                Text("${index + 1}/${uris.size}", color = Color.White, fontSize = 10.5.sp,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
            }
            if (uris.size > 1) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.42f))
                        .clickable(enabled = active && !effectiveEditMode) {
                            if (active && !effectiveEditMode) index = nextPhotoCubeIndex(index, uris.size)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.ArrowForward, "下一张图片", tint = Color.White, modifier = Modifier.size(15.dp))
                }
            }
        }
    }
}
