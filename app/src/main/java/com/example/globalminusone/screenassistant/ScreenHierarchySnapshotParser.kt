package com.example.globalminusone.screenassistant

import android.graphics.Bitmap
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.example.globalminusone.BuildConfig
import com.example.globalminusone.core.async.runCatchingCancellable
import kotlin.math.max
import kotlin.math.min

data class AccessibilityScreenSnapshot(
    val textNodes: List<ScreenTextBlock>,
    val mediaNodes: List<ExtractedSubImageCandidate>,
    val overlayObstructions: List<ExtractedSubImageCandidate> = emptyList(),
    val foregroundPackage: String = "",
    val captureGeneration: Long = 0L
)

internal data class PrivilegedDisplayCapture(
    val bitmap: Bitmap,
    val snapshot: AccessibilityScreenSnapshot
)

internal data class RawUiNode(
    val depth: Int,
    val childCount: Int,
    val leftPx: Int,
    val topPx: Int,
    val rightPx: Int,
    val bottomPx: Int,
    val pkg: String,
    val cls: String,
    val viewId: String,
    val text: String,
    val contentDesc: String = "",
    val role: String = ""
)

/**
 * Pure hierarchy snapshot parser & merger for GMOU1 UiAutomation trees, XML dumps,
 * and multi-window AccessibilityNodeInfo snapshots.
 */
internal object ScreenHierarchySnapshotParser {
    private const val MAX_WALK_DEPTH = 48
    private const val MAX_WALK_NODES = 1600
    private val EXCLUDED_VISUAL_CONTROLS = listOf(
        "checkbox", "switch", "radiobutton", "seekbar", "progressbar", "scrollview",
        "recyclerview", "listview", "webview", "viewpager", "button", "tab"
    )
    private val SMALL_IMAGE_CONTAINERS = listOf(
        "framelayout", "relativelayout", "constraintlayout", "cardview", "linearlayout", "viewgroup"
    )
    private val EXPLICIT_IMAGE_CLASSES = listOf(
        "imageview", "photoview", "drawee", "asyncimage", "biliimage",
        "surfaceview", "textureview", "imagefilterview"
    )
    private val MEDIA_VIEW_IDS = listOf(
        "cover", "thumb", "poster", "image", "img", "pic", "photo", "banner", "avatar", "artwork", "media"
    )
    private val WRAPPER_VIEW_IDS = listOf(
        "container", "layout", "wrapper", "root", "holder", "item", "list", "recycler", "bar", "tab", "nav"
    )
    private val PACKAGE_REGEX = Regex("^[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)+$")
    private val BOUNDS_REGEX = Regex("""\[(-?\d+),(-?\d+)]\[(-?\d+),(-?\d+)]""")
    private val XML_TAG_REGEX = Regex("""<(/?node)\b([^>]*)>""")
    private val XML_ATTR_REGEX = Regex("""([A-Za-z0-9_:-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')""")

    private data class ClippedRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width: Int get() = right - left
        val height: Int get() = bottom - top
    }

    private data class MediaPools(
        val tierA: ArrayList<ExtractedSubImageCandidate> = ArrayList(),
        val tierB: ArrayList<ExtractedSubImageCandidate> = ArrayList(),
        val tierC: ArrayList<ExtractedSubImageCandidate> = ArrayList()
    )

    private data class XmlNodeAttrs(
        var pkg: String = "",
        var cls: String = "",
        var role: String = "",
        var text: String = "",
        var desc: String = "",
        var resId: String = "",
        var bounds: String = ""
    )

    fun isSafeInspectablePackage(pkg: String): Boolean {
        val clean = pkg.trim()
        return clean.length in 3..128 &&
            PACKAGE_REGEX.matches(clean) &&
            clean != BuildConfig.APPLICATION_ID &&
            clean != "com.android.systemui"
    }

    fun buildSnapshotFromNodes(
        nodes: List<RawUiNode>,
        obstructions: List<ExtractedSubImageCandidate>,
        screenW: Int,
        screenH: Int
    ): AccessibilityScreenSnapshot {
        val textOut = ArrayList<ScreenTextBlock>()
        val pools = MediaPools()
        var bestPkg = ""
        val screenArea = if (screenW > 0 && screenH > 0) screenW.toLong() * screenH.toLong() else 0L

        for (node in nodes) {
            if (isSystemOrSelfPackage(node.pkg)) continue
            if (bestPkg.isEmpty() && isSafeInspectablePackage(node.pkg)) bestPkg = node.pkg
            val bounds = clipNodeBounds(node, screenW, screenH) ?: continue
            val lowerCls = node.cls.lowercase()
            val cleanText = node.text.trim()
            maybeExtractTextNode(node, bounds, lowerCls, cleanText, textOut.size)?.let(textOut::add)
            classifyMediaNode(node, bounds, lowerCls, cleanText, screenW, screenH, screenArea, pools)
        }

        val abNodes = pools.tierA + pools.tierB
        val tierC = filterTierCContainers(pools.tierC, abNodes, textOut)
        val mediaOut = deduplicateMediaCandidates(abNodes + tierC)
        val clampedObs = clampObstructions(obstructions, screenW, screenH, screenArea)
        return AccessibilityScreenSnapshot(textOut, mediaOut, clampedObs, bestPkg)
    }

    private fun isSystemOrSelfPackage(pkg: String): Boolean =
        pkg == BuildConfig.APPLICATION_ID || pkg == "com.android.systemui"

    private fun clipNodeBounds(node: RawUiNode, screenW: Int, screenH: Int): ClippedRect? {
        if (node.rightPx <= 0 || node.bottomPx <= 0) return null
        if (screenW > 0 && node.leftPx >= screenW) return null
        if (screenH > 0 && node.topPx >= screenH) return null
        val cl = node.leftPx.coerceAtLeast(0)
        val ct = node.topPx.coerceAtLeast(0)
        val cr = if (screenW > 0) node.rightPx.coerceAtMost(screenW) else node.rightPx
        val cb = if (screenH > 0) node.bottomPx.coerceAtMost(screenH) else node.bottomPx
        return if (cr > cl && cb > ct) ClippedRect(cl, ct, cr, cb) else null
    }

    private fun maybeExtractTextNode(
        node: RawUiNode,
        bounds: ClippedRect,
        lowerCls: String,
        cleanText: String,
        index: Int
    ): ScreenTextBlock? {
        val textEligible = cleanText.isNotEmpty() && cleanText.length <= 240
        val sizeEligible = bounds.width >= 8 && bounds.height >= 8
        val leafOrText = node.childCount == 0 || lowerCls.contains("textview")
        if (!textEligible || !sizeEligible || !leafOrText) return null
        return ScreenTextBlock(
            id = "ui_t_$index",
            text = cleanText,
            leftPx = bounds.left,
            topPx = bounds.top,
            rightPx = bounds.right,
            bottomPx = bounds.bottom,
            sourceTag = "界面文本节点",
            isDirectRenderedText = true
        )
    }

    private fun classifyMediaNode(
        node: RawUiNode,
        bounds: ClippedRect,
        lowerCls: String,
        cleanText: String,
        screenW: Int,
        screenH: Int,
        screenArea: Long,
        pools: MediaPools
    ) {
        if (lowerCls.contains("textview") || lowerCls.contains("edittext")) return
        val lowerId = node.viewId.lowercase()
        val explicitImgClass = EXPLICIT_IMAGE_CLASSES.any { lowerCls.contains(it) }
        val hasMediaId = MEDIA_VIEW_IDS.any { lowerId.contains(it) }
        val isWrapperId = WRAPPER_VIEW_IDS.any { lowerId.contains(it) }
        val isTierAClassOrId = explicitImgClass || node.role.equals("image", ignoreCase = true) || (hasMediaId && !isWrapperId)

        if (isTierAEligible(isTierAClassOrId, explicitImgClass, bounds, screenW, screenH)) {
            pools.tierA += ExtractedSubImageCandidate(
                id = "ui_a_${pools.tierA.size}",
                leftPx = bounds.left,
                topPx = bounds.top,
                rightPx = bounds.right,
                bottomPx = bounds.bottom,
                sourceTag = "界面图像节点",
                confidence = 0.94f
            )
            return
        }

        val areaRatio = if (screenArea > 0L) (bounds.width.toLong() * bounds.height.toLong()).toFloat() / screenArea.toFloat() else 0.1f
        val aspect = bounds.width.toFloat() / bounds.height.toFloat()
        if (isTierBEligible(node, lowerCls, cleanText, bounds, aspect, screenArea, areaRatio)) {
            pools.tierB += ExtractedSubImageCandidate(
                "ui_b_${pools.tierB.size}", bounds.left, bounds.top, bounds.right, bounds.bottom, "界面视觉节点", 0.84f
            )
            return
        }

        if (isTierCEligible(node, lowerCls, bounds, aspect, screenArea, areaRatio)) {
            pools.tierC += ExtractedSubImageCandidate(
                "ui_c_${pools.tierC.size}", bounds.left, bounds.top, bounds.right, bounds.bottom, "界面媒体容器", 0.80f
            )
        }
    }

    private fun isTierAEligible(
        isTierAClassOrId: Boolean,
        explicitImgClass: Boolean,
        bounds: ClippedRect,
        screenW: Int,
        screenH: Int
    ): Boolean {
        if (!isTierAClassOrId || bounds.width < 44 || bounds.height < 44) return false
        val fullScreenChrome = screenW > 0 && screenH > 0 &&
            bounds.width >= screenW * 0.96f && bounds.height >= screenH * 0.94f
        return explicitImgClass || !fullScreenChrome
    }

    private fun isTierBEligible(
        node: RawUiNode,
        lowerCls: String,
        cleanText: String,
        bounds: ClippedRect,
        aspect: Float,
        screenArea: Long,
        areaRatio: Float
    ): Boolean {
        if (node.childCount != 0 || cleanText.isNotEmpty()) return false
        if (EXCLUDED_VISUAL_CONTROLS.any { lowerCls.contains(it) }) return false
        val sizeOk = bounds.width >= 56 && bounds.height >= 56 && aspect in 0.18f..5.5f
        return sizeOk && (screenArea <= 0L || areaRatio < 0.88f)
    }

    private fun isTierCEligible(
        node: RawUiNode,
        lowerCls: String,
        bounds: ClippedRect,
        aspect: Float,
        screenArea: Long,
        areaRatio: Float
    ): Boolean {
        if (node.childCount !in 1..6 || SMALL_IMAGE_CONTAINERS.none { lowerCls.contains(it) }) return false
        val sizeOk = bounds.width >= 72 && bounds.height >= 72 && aspect in 0.25f..4.2f
        return sizeOk && (screenArea <= 0L || areaRatio <= 0.65f)
    }

    private fun filterTierCContainers(
        tierCPool: List<ExtractedSubImageCandidate>,
        abNodes: List<ExtractedSubImageCandidate>,
        textOut: List<ScreenTextBlock>
    ): List<ExtractedSubImageCandidate> = tierCPool.filter { container ->
        val cArea = container.areaPx.coerceAtLeast(1L)
        val coveredByChild = abNodes.any { leaf -> isCoveredByLeaf(container, cArea, leaf) }
        if (coveredByChild) return@filter false
        overlapTextArea(container, textOut) * 100L < cArea * 22L
    }

    private fun isCoveredByLeaf(
        container: ExtractedSubImageCandidate,
        cArea: Long,
        leaf: ExtractedSubImageCandidate
    ): Boolean {
        if (ScreenAssistantPolicy.computeIoU(leaf, container) >= 0.72f) return true
        val il = max(leaf.leftPx, container.leftPx)
        val it = max(leaf.topPx, container.topPx)
        val ir = min(leaf.rightPx, container.rightPx)
        val ib = min(leaf.bottomPx, container.bottomPx)
        if (ir <= il || ib <= it) return false
        val inter = (ir - il).toLong() * (ib - it).toLong()
        return inter * 100L >= cArea * 78L || inter * 100L >= leaf.areaPx.coerceAtLeast(1L) * 75L
    }

    private fun overlapTextArea(
        container: ExtractedSubImageCandidate,
        textOut: List<ScreenTextBlock>
    ): Long {
        var total = 0L
        for (tb in textOut) {
            val il = max(tb.leftPx, container.leftPx)
            val it = max(tb.topPx, container.topPx)
            val ir = min(tb.rightPx, container.rightPx)
            val ib = min(tb.bottomPx, container.bottomPx)
            if (ir > il && ib > it) total += (ir - il).toLong() * (ib - it).toLong()
        }
        return total
    }

    private fun deduplicateMediaCandidates(candidates: List<ExtractedSubImageCandidate>): List<ExtractedSubImageCandidate> {
        val out = ArrayList<ExtractedSubImageCandidate>(candidates.size)
        val sorted = candidates.sortedWith(
            compareByDescending<ExtractedSubImageCandidate> { it.confidence }.thenBy { it.areaPx }
        )
        for (cand in sorted) {
            if (out.none { ScreenAssistantPolicy.computeIoU(it, cand) >= 0.72f }) {
                out += cand
            }
        }
        return out
    }

    private fun clampObstructions(
        obstructions: List<ExtractedSubImageCandidate>,
        screenW: Int,
        screenH: Int,
        screenArea: Long
    ): List<ExtractedSubImageCandidate> = obstructions.mapNotNull { ob ->
        val l = ob.leftPx.coerceAtLeast(0)
        val t = ob.topPx.coerceAtLeast(0)
        val r = if (screenW > 0) ob.rightPx.coerceAtMost(screenW) else ob.rightPx
        val b = if (screenH > 0) ob.bottomPx.coerceAtMost(screenH) else ob.bottomPx
        val w = r - l
        val h = b - t
        val areaOk = screenArea <= 0L || (w.toLong() * h.toLong()) * 100L <= screenArea * 30L
        val widthOk = screenW <= 0 || w * 100 <= screenW * 80
        if (w >= 24 && h >= 24 && areaOk && widthOk) ob.copy(leftPx = l, topPx = t, rightPx = r, bottomPx = b) else null
    }

    fun parseUiTree(raw: String, screenW: Int, screenH: Int): AccessibilityScreenSnapshot {
        val trimmed = raw.trimStart()
        if (!trimmed.startsWith("GMOU1")) {
            return if (trimmed.contains("<hierarchy") || trimmed.contains("<node")) {
                parseXml(raw, screenW, screenH)
            } else {
                AccessibilityScreenSnapshot(emptyList(), emptyList())
            }
        }
        val nodes = ArrayList<RawUiNode>(128)
        val obstructions = ArrayList<ExtractedSubImageCandidate>(4)
        for (line in trimmed.lineSequence()) {
            if (line.isBlank() || line == "GMOU1") continue
            val parts = line.split('\t')
            when (parts.firstOrNull()) {
                "O" -> parseObstructionLine(parts, obstructions.size)?.let(obstructions::add)
                "N" -> parseUiNodeLine(parts)?.let(nodes::add)
            }
        }
        return buildSnapshotFromNodes(nodes, obstructions, screenW, screenH)
    }

    private fun parseObstructionLine(parts: List<String>, idx: Int): ExtractedSubImageCandidate? {
        if (parts.size < 5) return null
        val l = parts[1].toIntOrNull() ?: return null
        val t = parts[2].toIntOrNull() ?: return null
        val r = parts[3].toIntOrNull() ?: return null
        val b = parts[4].toIntOrNull() ?: return null
        return ExtractedSubImageCandidate(
            id = "obs_$idx",
            leftPx = l,
            topPx = t,
            rightPx = r,
            bottomPx = b,
            sourceTag = "悬浮窗遮挡",
            confidence = 1.0f
        )
    }

    private fun parseUiNodeLine(parts: List<String>): RawUiNode? {
        if (parts.size < 11) return null
        val depth = parts[1].toIntOrNull() ?: return null
        val childCount = parts[2].toIntOrNull() ?: return null
        val l = parts[3].toIntOrNull() ?: return null
        val t = parts[4].toIntOrNull() ?: return null
        val r = parts[5].toIntOrNull() ?: return null
        val b = parts[6].toIntOrNull() ?: return null
        return RawUiNode(
            depth = depth,
            childCount = childCount,
            leftPx = l,
            topPx = t,
            rightPx = r,
            bottomPx = b,
            pkg = parts[7],
            cls = parts[8],
            viewId = parts[9],
            text = parts[10],
            contentDesc = parts.getOrElse(11) { "" }
        )
    }

    fun parseXml(xml: String, screenW: Int, screenH: Int): AccessibilityScreenSnapshot {
        val collected = ArrayList<RawUiNode>(64)
        val childCounts = ArrayList<Int>(64)
        val openStack = ArrayList<Int>(32)

        for (tagMatch in XML_TAG_REGEX.findAll(xml)) {
            if (tagMatch.groupValues[1] == "/node") {
                if (openStack.isNotEmpty()) openStack.removeAt(openStack.lastIndex)
            } else {
                appendXmlOpenNode(tagMatch.groupValues[2], collected, childCounts, openStack)
            }
        }
        val finalized = collected.mapIndexed { i, n -> n.copy(childCount = childCounts[i]) }
        return buildSnapshotFromNodes(finalized, emptyList(), screenW, screenH)
    }

    private fun appendXmlOpenNode(
        rawTail: String,
        collected: MutableList<RawUiNode>,
        childCounts: MutableList<Int>,
        openStack: MutableList<Int>
    ) {
        val trimmedTail = rawTail.trimEnd()
        val selfClosing = trimmedTail.endsWith("/")
        val attrs = parseXmlAttrs(if (selfClosing) trimmedTail.dropLast(1) else rawTail)
        openStack.lastOrNull()?.takeIf { it >= 0 }?.let { parentIdx ->
            childCounts[parentIdx] = childCounts[parentIdx] + 1
        }
        val bounds = parseXmlBounds(attrs.bounds)
        if (bounds == null) {
            if (!selfClosing) openStack.add(-1)
            return
        }
        val idx = collected.size
        collected += RawUiNode(
            depth = openStack.size,
            childCount = 0,
            leftPx = bounds[0],
            topPx = bounds[1],
            rightPx = bounds[2],
            bottomPx = bounds[3],
            pkg = attrs.pkg,
            cls = attrs.cls,
            viewId = attrs.resId,
            text = attrs.text,
            contentDesc = attrs.desc,
            role = attrs.role
        )
        childCounts += 0
        if (!selfClosing) openStack.add(idx)
    }

    private fun decodeXmlEntities(raw: String): String {
        if ('&' !in raw) return raw
        return raw.replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
    }

    private fun parseXmlAttrs(attrsRaw: String): XmlNodeAttrs {
        val attrs = XmlNodeAttrs()
        for (am in XML_ATTR_REGEX.findAll(attrsRaw)) {
            val name = am.groupValues[1]
            val valRaw = am.groupValues[2].ifEmpty { am.groupValues[3] }
            when (name) {
                "package" -> attrs.pkg = decodeXmlEntities(valRaw).trim()
                "class" -> attrs.cls = decodeXmlEntities(valRaw)
                "role-description" -> attrs.role = decodeXmlEntities(valRaw)
                "text" -> attrs.text = decodeXmlEntities(valRaw).trim()
                "content-desc" -> attrs.desc = decodeXmlEntities(valRaw).trim()
                "resource-id" -> attrs.resId = decodeXmlEntities(valRaw).trim()
                "bounds" -> attrs.bounds = decodeXmlEntities(valRaw)
            }
        }
        return attrs
    }

    private fun parseXmlBounds(boundsStr: String): IntArray? {
        val bm = BOUNDS_REGEX.matchEntire(boundsStr) ?: return null
        val l = bm.groupValues[1].toIntOrNull() ?: return null
        val t = bm.groupValues[2].toIntOrNull() ?: return null
        val r = bm.groupValues[3].toIntOrNull() ?: return null
        val b = bm.groupValues[4].toIntOrNull() ?: return null
        return intArrayOf(l, t, r, b)
    }

    fun captureMultiWindowAccessibilitySnapshot(
        rootNodes: List<AccessibilityNodeInfo>,
        selfPackage: String,
        displayWidth: Int = 0,
        displayHeight: Int = 0
    ): AccessibilityScreenSnapshot {
        if (rootNodes.isEmpty()) return AccessibilityScreenSnapshot(emptyList(), emptyList())
        val collected = ArrayList<RawUiNode>(96)
        val rect = Rect()
        rootNodes.forEach { walkAccessibilityNode(it, 0, selfPackage, rect, collected) }
        return buildSnapshotFromNodes(collected, emptyList(), displayWidth, displayHeight)
    }

    private fun walkAccessibilityNode(
        node: AccessibilityNodeInfo?,
        depth: Int,
        selfPackage: String,
        rect: Rect,
        collected: MutableList<RawUiNode>
    ) {
        if (node == null || depth > MAX_WALK_DEPTH || collected.size >= MAX_WALK_NODES) return
        val pkg = node.packageName?.toString().orEmpty()
        if (pkg == selfPackage || pkg == "com.android.systemui" || !node.isVisibleToUser) return
        node.getBoundsInScreen(rect)
        if (rect.width() > 0 && rect.height() > 0) {
            collected += RawUiNode(
                depth = depth,
                childCount = node.childCount,
                leftPx = rect.left,
                topPx = rect.top,
                rightPx = rect.right,
                bottomPx = rect.bottom,
                pkg = pkg,
                cls = node.className?.toString().orEmpty(),
                viewId = node.viewIdResourceName.orEmpty(),
                text = node.text?.toString()?.trim().orEmpty(),
                contentDesc = node.contentDescription?.toString()?.trim().orEmpty()
            )
        }
        val count = node.childCount.coerceAtMost(96)
        for (i in 0 until count) {
            if (collected.size >= MAX_WALK_NODES) break
            val child = runCatchingCancellable { node.getChild(i) }.getOrNull() ?: continue
            try {
                walkAccessibilityNode(child, depth + 1, selfPackage, rect, collected)
            } finally {
                @Suppress("DEPRECATION")
                runCatchingCancellable { child.recycle() }
            }
        }
    }

    private fun filterSnapshotPackage(
        snap: AccessibilityScreenSnapshot,
        strict: Boolean,
        expectedPkg: String
    ): AccessibilityScreenSnapshot? {
        val allowed = !strict || expectedPkg.isEmpty() ||
            !isSafeInspectablePackage(snap.foregroundPackage) || snap.foregroundPackage == expectedPkg
        return if (allowed) snap else null
    }

    private fun pickPreferredOnConflict(
        p: AccessibilityScreenSnapshot,
        d: AccessibilityScreenSnapshot,
        pPkg: String,
        dPkg: String,
        expectedPkg: String
    ): Pair<AccessibilityScreenSnapshot?, AccessibilityScreenSnapshot?> {
        val genMismatch = p.captureGeneration > 0L && d.captureGeneration > 0L && p.captureGeneration != d.captureGeneration
        val keepPrimary = when {
            genMismatch -> p.captureGeneration >= d.captureGeneration
            pPkg == expectedPkg -> true
            dPkg == expectedPkg -> false
            else -> p.textNodes.isNotEmpty() || p.mediaNodes.isNotEmpty()
        }
        return if (keepPrimary) p to null else null to d
    }

    private fun selectConsistentSnapshots(
        primary: AccessibilityScreenSnapshot,
        uiDump: AccessibilityScreenSnapshot,
        expectedForegroundPackage: String,
        strictExpectedPackage: Boolean
    ): Pair<AccessibilityScreenSnapshot?, AccessibilityScreenSnapshot?> {
        val expectedPkg = expectedForegroundPackage.takeIf(::isSafeInspectablePackage).orEmpty()
        val p = filterSnapshotPackage(primary, strictExpectedPackage, expectedPkg)
        val d = filterSnapshotPackage(uiDump, strictExpectedPackage, expectedPkg)
        if (p == null || d == null) return p to d
        val genMismatch = p.captureGeneration > 0L && d.captureGeneration > 0L && p.captureGeneration != d.captureGeneration
        val pPkg = p.foregroundPackage.takeIf(::isSafeInspectablePackage).orEmpty()
        val dPkg = d.foregroundPackage.takeIf(::isSafeInspectablePackage).orEmpty()
        if (!genMismatch && (pPkg.isEmpty() || dPkg.isEmpty() || pPkg == dPkg)) return p to d
        return pickPreferredOnConflict(p, d, pPkg, dPkg, expectedPkg)
    }

    fun mergeSnapshots(
        primary: AccessibilityScreenSnapshot,
        uiDump: AccessibilityScreenSnapshot,
        extraObstructions: List<ExtractedSubImageCandidate> = emptyList(),
        expectedForegroundPackage: String = "",
        strictExpectedPackage: Boolean = false
    ): AccessibilityScreenSnapshot {
        val (keptPrimary, keptDump) = selectConsistentSnapshots(primary, uiDump, expectedForegroundPackage, strictExpectedPackage)
        val mergedTexts = ArrayList<ScreenTextBlock>((keptPrimary?.textNodes?.size ?: 0) + (keptDump?.textNodes?.size ?: 0))
        keptPrimary?.textNodes?.let(mergedTexts::addAll)
        keptDump?.textNodes?.forEach { candidate ->
            val dup = mergedTexts.any { existing ->
                val il = max(existing.leftPx, candidate.leftPx)
                val it = max(existing.topPx, candidate.topPx)
                val ir = min(existing.rightPx, candidate.rightPx)
                val ib = min(existing.bottomPx, candidate.bottomPx)
                ir > il && ib > it && existing.text.equals(candidate.text, ignoreCase = true)
            }
            if (!dup) mergedTexts += candidate
        }
        val mergedMedia = ScreenAssistantPolicy.mergeAndDeduplicateSubImageCandidates(
            (keptPrimary?.mediaNodes ?: emptyList()) + (keptDump?.mediaNodes ?: emptyList()),
            iouThreshold = 0.55f,
            minSizePx = 44,
            maxResults = 48
        )
        val mergedObs = (primary.overlayObstructions + uiDump.overlayObstructions + extraObstructions).distinctBy {
            "${it.leftPx}_${it.topPx}_${it.rightPx}_${it.bottomPx}"
        }
        val expectedPkg = expectedForegroundPackage.takeIf(::isSafeInspectablePackage).orEmpty()
        val pkg = listOfNotNull(keptPrimary?.foregroundPackage, keptDump?.foregroundPackage)
            .firstOrNull(::isSafeInspectablePackage)
            ?: expectedPkg.ifBlank { primary.foregroundPackage.ifBlank { uiDump.foregroundPackage } }
        val gen = maxOf(keptPrimary?.captureGeneration ?: 0L, keptDump?.captureGeneration ?: 0L)
        return AccessibilityScreenSnapshot(mergedTexts, mergedMedia, mergedObs, pkg, gen)
    }

    fun projectSnapshotToCrop(snapshot: AccessibilityScreenSnapshot, crop: Rect?): AccessibilityScreenSnapshot {
        if (crop == null || crop.width() <= 0 || crop.height() <= 0) return snapshot
        fun intersect(l: Int, t: Int, r: Int, b: Int): IntArray? {
            val il = max(l, crop.left) - crop.left
            val it = max(t, crop.top) - crop.top
            val ir = min(r, crop.right) - crop.left
            val ib = min(b, crop.bottom) - crop.top
            return if (ir > il && ib > it) intArrayOf(il, it, ir, ib) else null
        }
        val texts = snapshot.textNodes.mapNotNull { tb ->
            val r = intersect(tb.leftPx, tb.topPx, tb.rightPx, tb.bottomPx) ?: return@mapNotNull null
            tb.copy(leftPx = r[0], topPx = r[1], rightPx = r[2], bottomPx = r[3])
        }
        val media = snapshot.mediaNodes.mapNotNull { mb ->
            val r = intersect(mb.leftPx, mb.topPx, mb.rightPx, mb.bottomPx) ?: return@mapNotNull null
            mb.copy(leftPx = r[0], topPx = r[1], rightPx = r[2], bottomPx = r[3])
        }
        val obs = snapshot.overlayObstructions.mapNotNull { ob ->
            val r = intersect(ob.leftPx, ob.topPx, ob.rightPx, ob.bottomPx) ?: return@mapNotNull null
            ob.copy(leftPx = r[0], topPx = r[1], rightPx = r[2], bottomPx = r[3])
        }
        return AccessibilityScreenSnapshot(texts, media, obs, snapshot.foregroundPackage, snapshot.captureGeneration)
    }
}
