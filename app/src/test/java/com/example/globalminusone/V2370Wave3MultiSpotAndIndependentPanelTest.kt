package com.example.globalminusone

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.LandscapeTriggerBehavior
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.PanelAnchor
import com.example.globalminusone.data.PanelGeometryOverride
import com.example.globalminusone.data.ShowSideMode
import com.example.globalminusone.data.SuspensionBallConfig
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.agent.AgentToolRegistry
import com.example.globalminusone.data.backup.BackupImportSelection
import com.example.globalminusone.data.backup.NativeBackupCodec
import com.example.globalminusone.data.backup.PageImportMode
import com.example.globalminusone.data.backup.mergeSelectedBackupState
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.operations.SubPanelOperations
import com.example.globalminusone.data.operations.applyGeometryToSubPanel
import com.example.globalminusone.data.operations.resolveSubPanelTheme
import com.example.globalminusone.data.policy.MAX_TRIGGER_SPOTS
import com.example.globalminusone.data.policy.PRIMARY_BALL_SPOT_ID
import com.example.globalminusone.data.policy.PRIMARY_EDGE_LEFT_SPOT_ID
import com.example.globalminusone.data.policy.PRIMARY_EDGE_RIGHT_SPOT_ID
import com.example.globalminusone.data.policy.PRIMARY_EDGE_SPOT_ID
import com.example.globalminusone.data.policy.PanelOpenPageMode
import com.example.globalminusone.data.policy.TriggerSpotBindingMode
import com.example.globalminusone.data.policy.TriggerSpotConfig
import com.example.globalminusone.data.policy.TriggerSpotOperations
import com.example.globalminusone.data.policy.TriggerSpotPreset
import com.example.globalminusone.data.policy.TriggerSpotType
import com.example.globalminusone.data.policy.buildActivePanelSession
import com.example.globalminusone.data.policy.createPresetTriggerSpot
import com.example.globalminusone.data.policy.resolveEffectiveTriggerSpots
import com.example.globalminusone.data.policy.spotToSuspensionBallConfig
import com.example.globalminusone.data.policy.spotToTriggerConfig
import com.example.globalminusone.service.overlay.overlayUpdates
import com.example.globalminusone.system.agent.SelfAgentLayoutInspector
import com.example.globalminusone.system.agent.SelfAgentMutationExecutors
import com.example.globalminusone.ui.settings.SettingsSearchIndex
import com.example.globalminusone.ui.settings.resolveGestureScrollIndex
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class V2370Wave3MultiSpotAndIndependentPanelTest {

    @Test
    fun `zero migration resolves effective trigger spots from legacy trigger and ball config`() {
        val leftState = GlobalMinusOneState(triggerConfig = TriggerConfig(triggerWay = TriggerWay.SLIDE, triggerPosition = TriggerPosition.LEFT))
        val leftSpots = resolveEffectiveTriggerSpots(leftState)
        assertEquals(1, leftSpots.size)
        assertEquals(PRIMARY_EDGE_SPOT_ID, leftSpots.single().id)
        assertEquals(TriggerSpotType.EDGE_BAR, leftSpots.single().spotType)
        assertEquals(TriggerPosition.LEFT, leftSpots.single().edge)

        val bothState = GlobalMinusOneState(triggerConfig = TriggerConfig(triggerWay = TriggerWay.SLIDE, triggerPosition = TriggerPosition.BOTH))
        val bothSpots = resolveEffectiveTriggerSpots(bothState)
        assertEquals(listOf(PRIMARY_EDGE_LEFT_SPOT_ID, PRIMARY_EDGE_RIGHT_SPOT_ID), bothSpots.map { it.id })

        val bottomState = GlobalMinusOneState(triggerConfig = TriggerConfig().withPosition(TriggerPosition.BOTTOM))
        val bottomSpot = resolveEffectiveTriggerSpots(bottomState).single()
        assertEquals(TriggerPosition.BOTTOM, bottomSpot.edge)
        assertEquals(GestureAction.BOTTOM_OPEN_NOS, bottomSpot.swipeUpAction)

        val ballState = GlobalMinusOneState(triggerConfig = TriggerConfig(triggerWay = TriggerWay.SUSPENSION_BALL))
        val ballSpot = resolveEffectiveTriggerSpots(ballState).single()
        assertEquals(PRIMARY_BALL_SPOT_ID, ballSpot.id)
        assertEquals(TriggerSpotType.FLOATING_BALL, ballSpot.spotType)

        val noneState = GlobalMinusOneState(triggerConfig = TriggerConfig(triggerWay = TriggerWay.NONE))
        assertTrue(resolveEffectiveTriggerSpots(noneState).isEmpty())
    }

    @Test
    fun `trigger spot operations enforce cap 8 allow edge and ball coexistence and sync back single spot`() {
        var cur = GlobalMinusOneState(triggerConfig = TriggerConfig(triggerPosition = TriggerPosition.LEFT))
        val bottom = createPresetTriggerSpot(TriggerSpotPreset.BOTTOM_DRAWER, 1) { "spot-bottom" }
        val ball = createPresetTriggerSpot(TriggerSpotPreset.FLOATING_BALL, 2) { "spot-ball" }

        cur = TriggerSpotOperations.addSpot(cur, bottom)!!
        cur = TriggerSpotOperations.addSpot(cur, ball)!!
        assertEquals(3, cur.triggerSpots.size)
        assertEquals(
            setOf(TriggerSpotType.EDGE_BAR, TriggerSpotType.FLOATING_BALL),
            cur.triggerSpots.mapTo(HashSet()) { it.spotType }
        )

        // Fill up to 8 and verify 9th is rejected.
        var idx = 4
        while (cur.triggerSpots.size < MAX_TRIGGER_SPOTS) {
            cur = TriggerSpotOperations.addSpot(cur, createPresetTriggerSpot(TriggerSpotPreset.RIGHT_SLIDE, idx) { "s$idx" })!!
            idx++
        }
        assertNull(TriggerSpotOperations.addSpot(cur, createPresetTriggerSpot(TriggerSpotPreset.LEFT_SLIDE, 99) { "overflow" }))

        // Removing back down to 1 plain SHARED_MAIN spot collapses triggerSpots smoothly.
        var minimal = TriggerSpotOperations.addSpot(GlobalMinusOneState(), createPresetTriggerSpot(TriggerSpotPreset.BOTTOM_DRAWER, 1) { "b1" })!!
        minimal = TriggerSpotOperations.removeSpot(minimal, PRIMARY_EDGE_SPOT_ID)!!
        assertTrue(minimal.triggerSpots.isEmpty())
        assertEquals(TriggerPosition.BOTTOM, minimal.triggerConfig.triggerPosition)
    }

    @Test
    fun `spot projections and overlayUpdates react accurately`() {
        val baseTrigger = TriggerConfig(vibrate = false, avoidInputMethod = false)
        val spotEdge = createPresetTriggerSpot(TriggerSpotPreset.BOTTOM_DRAWER, 1) { "e1" }.copy(
            touchWidthPercent = 7,
            touchHeightPercent = 30,
            touchOffsetPercent = 55,
            landscapeBehavior = LandscapeTriggerBehavior.SECOND_SLIDE
        )
        val projectedTrigger = spotToTriggerConfig(spotEdge, baseTrigger)
        assertEquals(TriggerPosition.BOTTOM, projectedTrigger.triggerPosition)
        assertEquals(7, projectedTrigger.touchWidthPercent)
        assertEquals(30, projectedTrigger.touchHeightPercent)
        assertEquals(55, projectedTrigger.touchOffsetPercent)
        assertEquals(LandscapeTriggerBehavior.SECOND_SLIDE, projectedTrigger.landscapeBehavior)
        assertFalse(projectedTrigger.vibrate)

        val baseBall = SuspensionBallConfig(mouseMode = true, breatheFrequencySeconds = 4)
        val spotBall = createPresetTriggerSpot(TriggerSpotPreset.FLOATING_BALL, 2) { "b2" }.copy(
            ballRadiusDp = 28,
            ballPosXPercent = 0.25f,
            ballPosYPercent = 0.8f,
            ballAutoSnap = true
        )
        val projectedBall = spotToSuspensionBallConfig(spotBall, baseBall)
        assertEquals(28, projectedBall.radiusDp)
        assertEquals(0.25f, projectedBall.posXPercent, 0.001f)
        assertEquals(0.8f, projectedBall.posYPercent, 0.001f)
        assertTrue(projectedBall.snapToEdge)
        assertTrue(projectedBall.mouseMode)

        val oldState = GlobalMinusOneState()
        val newState = oldState.copy(triggerSpots = listOf(spotEdge))
        val updates = overlayUpdates(oldState, newState)
        assertTrue(updates.triggers)
        assertTrue(updates.ball)
    }

    @Test
    fun `independent sub panel parity creation theme resolution portrait landscape isolation and deletion cleanup`() {
        val mainTheme = ThemeConfig(
            isDarkMode = true,
            panelWidthPercent = 66,
            panelHeightPercent = 90,
            panelBgColorHex = 0xFF10151EL,
            panelBgAlphaPercent = 88,
            cardBgAlphaPercent = 74,
            landscapeGeometryOverride = PanelGeometryOverride(panelWidthPercent = 45, panelHeightPercent = 96)
        )
        val mainPage = PageConfig(id = "main-p1", name = "首页", layoutType = PageLayoutType.GRID, subPanelId = "")
        val spot = createPresetTriggerSpot(TriggerSpotPreset.BOTTOM_DRAWER, 1) { "spot-ind" }
        var state = GlobalMinusOneState(
            themeConfig = mainTheme,
            pages = listOf(mainPage),
            triggerSpots = listOf(spot)
        )

        var idSeq = 0
        val (clonedState, clonedSub) = SubPanelOperations.createIndependentPanel(
            state, "底部独立面板", cloneMainPages = true, cloneMainTheme = true, PageLayoutType.GRID
        ) { "gen-${++idSeq}" }!!
        state = clonedState.copy(
            triggerSpots = listOf(spot.copy(bindingMode = TriggerSpotBindingMode.INDEPENDENT_PANEL, boundSubPanelId = clonedSub.id))
        )

        val ownedPages = state.pages.filter { it.subPanelId == clonedSub.id }
        assertEquals(1, ownedPages.size)
        assertFalse(ownedPages.single().id == mainPage.id)
        assertNotNull(clonedSub.themeOverride)
        assertFalse(clonedSub.inheritAppearance)

        // Portrait vs phone-landscape isolation on sub-panel geometry.
        val afterPortrait = applyGeometryToSubPanel(clonedSub, mainTheme.copy(panelWidthPercent = 84), isPhoneLandscape = false)
        assertEquals(84, afterPortrait.panelWidthPercent)
        assertEquals(45, afterPortrait.landscapeGeometryOverride?.panelWidthPercent)
        val afterLandscape = applyGeometryToSubPanel(afterPortrait, mainTheme.copy(panelWidthPercent = 52), isPhoneLandscape = true)
        assertEquals(84, afterLandscape.panelWidthPercent)
        assertEquals(52, afterLandscape.landscapeGeometryOverride?.panelWidthPercent)

        val portraitTheme = resolveSubPanelTheme(mainTheme, afterLandscape, isLandscape = false, isLargeScreen = false)
        val landscapeTheme = resolveSubPanelTheme(mainTheme, afterLandscape, isLandscape = true, isLargeScreen = false)
        assertEquals(84, portraitTheme.panelWidthPercent)
        assertEquals(52, landscapeTheme.panelWidthPercent)

        // ActivePanelSession routing & missing sub-panel fallback.
        val validSession = buildActivePanelSession(state, state.triggerSpots.single(), PanelAnchor.BOTTOM)
        assertTrue(validSession.rootMode)
        assertEquals(clonedSub.id, validSession.boundSubPanelId)
        assertEquals(PanelAnchor.BOTTOM, validSession.anchor)

        // Deleting sub-panel cleans dangling spot binding back to SHARED_MAIN.
        val afterDelete = SubPanelOperations.delete(state, clonedSub.id)!!
        assertEquals(TriggerSpotBindingMode.SHARED_MAIN, afterDelete.triggerSpots.single().bindingMode)
        assertEquals("", afterDelete.triggerSpots.single().boundSubPanelId)
        val fallbackSession = buildActivePanelSession(afterDelete, state.triggerSpots.single(), PanelAnchor.BOTTOM)
        assertFalse(fallbackSession.rootMode)
        assertNull(fallbackSession.boundSubPanelId)
    }

    @Test
    fun `state_json_v5 legacy compat and backup merge preserve and sanitize triggerSpots`() {
        val legacyJson = """{"schemaVersion":5,"noteText":"老版本备份"}"""
        val decodedLegacy = NativeBackupCodec.json.decodeFromString<GlobalMinusOneState>(legacyJson)
        assertEquals("老版本备份", decodedLegacy.noteText)
        assertTrue(decodedLegacy.triggerSpots.isEmpty())

        val sub = SubPanelConfig(
            id = "sp-keep",
            name = "独立副屏",
            themeOverride = ThemeConfig(isDarkMode = true, panelBgAlphaPercent = 90),
            openPageMode = PanelOpenPageMode.LOCKED_PAGE,
            lockedOpenPageId = "sp-p1"
        )
        val subPage = PageConfig(id = "sp-p1", name = "副屏页1", subPanelId = sub.id)
        val spotBound = TriggerSpotConfig(
            id = "spot-1",
            name = "底部独立",
            edge = TriggerPosition.BOTTOM,
            bindingMode = TriggerSpotBindingMode.INDEPENDENT_PANEL,
            boundSubPanelId = sub.id
        )
        val spotDangling = TriggerSpotConfig(
            id = "spot-2",
            name = "缺失引用",
            bindingMode = TriggerSpotBindingMode.INDEPENDENT_PANEL,
            boundSubPanelId = "missing-id"
        )
        val incoming = GlobalMinusOneState(
            pages = listOf(PageConfig(id = "in-main", name = "主"), subPage),
            subPanels = listOf(sub),
            triggerSpots = listOf(spotBound, spotDangling)
        )
        val roundtrip = Json { ignoreUnknownKeys = true }.decodeFromString<GlobalMinusOneState>(
            Json.encodeToString(incoming)
        )
        assertEquals(2, roundtrip.triggerSpots.size)
        assertEquals(PanelOpenPageMode.LOCKED_PAGE, roundtrip.subPanels.single().openPageMode)

        val merged = mergeSelectedBackupState(
            current = GlobalMinusOneState(),
            incoming = incoming,
            selection = BackupImportSelection(
                importTriggersAndBall = true,
                selectedPageIds = setOf("in-main"),
                pageImportMode = PageImportMode.APPEND
            )
        )
        assertEquals(2, merged.triggerSpots.size)
        val keptBound = merged.triggerSpots.first { it.id == "spot-1" }
        assertEquals(TriggerSpotBindingMode.INDEPENDENT_PANEL, keptBound.bindingMode)
        assertTrue(merged.subPanels.any { it.id == keptBound.boundSubPanelId })
        val sanitizedDangling = merged.triggerSpots.first { it.id == "spot-2" }
        assertEquals(TriggerSpotBindingMode.SHARED_MAIN, sanitizedDangling.bindingMode)
        assertEquals("", sanitizedDangling.boundSubPanelId)
    }

    @Test
    fun `ai inspector mutation executors catalog specs and search index stay synced`() {
        val dir = Files.createTempDirectory("gmo-v2370-w3-").toFile()
        try {
            val ctx = LocalWave3TestContext(dir)
            val repo = MinusOneRepository(ctx.getSharedPreferences("global_minus_one_prefs", Context.MODE_PRIVATE))

            // 1. AgentToolRegistry includes Wave 3 operations and SearchIndex finds multi-spot entry.
            val layoutSpec = AgentToolRegistry.findSpec(AgentToolRegistry.TOOL_UPDATE_LAYOUT)!!
            val opDesc = layoutSpec.parametersSchema["properties"]!!.jsonObject["operation"]!!
                .jsonObject["description"]!!.jsonPrimitive.content
            assertTrue(opDesc.contains("add_trigger_spot"))
            assertTrue(opDesc.contains("create_independent_panel"))
            assertFalse(SettingsSearchIndex.search("多呼出口").isEmpty())
            assertNotNull(resolveGestureScrollIndex("多呼出口", TriggerWay.SLIDE))

            // 2. Execute create_independent_panel + add_trigger_spot + update_trigger_spot via SelfAgentMutationExecutors.
            val createRes = SelfAgentMutationExecutors.applyLayoutMutation(
                repo,
                buildJsonObject {
                    put("operation", "create_independent_panel")
                    put("title", "AI独立底部")
                    put("cloneMainPages", true)
                    put("cloneMainTheme", true)
                },
                ctx
            )
            assertTrue(createRes.contains("subPanelId="))
            val createdSubId = repo.state.value.subPanels.last().id

            SelfAgentMutationExecutors.applyLayoutMutation(
                repo,
                buildJsonObject {
                    put("operation", "add_trigger_spot")
                    put("title", "AI底部入口")
                    put("spotType", "EDGE_BAR")
                    put("edge", "BOTTOM")
                    put("openAnchorMode", "BOTTOM")
                    put("bindingMode", "INDEPENDENT_PANEL")
                    put("subPanelId", createdSubId)
                },
                ctx
            )
            val addedSpotId = repo.state.value.triggerSpots.last().id
            SelfAgentMutationExecutors.applyLayoutMutation(
                repo,
                buildJsonObject {
                    put("operation", "update_trigger_spot")
                    put("spotId", addedSpotId)
                    put("title", "AI底部入口改名")
                    put("touchHeightPercent", 28)
                },
                ctx
            )
            assertEquals("AI底部入口改名", repo.state.value.triggerSpots.last().name)
            assertEquals(28, repo.state.value.triggerSpots.last().touchHeightPercent)

            val inspected = Json.parseToJsonElement(
                SelfAgentLayoutInspector.inspectPanelStructure(ctx, repo, buildJsonObject {})
            ).jsonObject
            assertTrue(inspected["triggerSpots"]!!.jsonArray.any {
                it.jsonObject["id"]?.jsonPrimitive?.content == addedSpotId
            })
            assertTrue(inspected["subPanels"]!!.jsonArray.any {
                it.jsonObject["id"]?.jsonPrimitive?.content == createdSubId &&
                    it.jsonObject["hasThemeOverride"]?.jsonPrimitive?.content == "true"
            })

            SelfAgentMutationExecutors.applyLayoutMutation(
                repo,
                buildJsonObject {
                    put("operation", "remove_trigger_spot")
                    put("spotId", addedSpotId)
                },
                ctx
            )
            assertTrue(repo.state.value.triggerSpots.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `coderabbit r1 fixes keep final spot disabled and subpanel geometry inheritance independent`() {
        val cleared = TriggerSpotOperations.removeSpot(GlobalMinusOneState(), PRIMARY_EDGE_SPOT_ID)!!
        assertEquals(TriggerWay.NONE, cleared.triggerConfig.triggerWay)
        assertTrue(cleared.triggerSpots.isEmpty())
        assertTrue(resolveEffectiveTriggerSpots(cleared).isEmpty())

        val mainTheme = ThemeConfig(panelWidthPercent = 72, panelHeightPercent = 84, isDarkMode = true)
        val overrideTheme = ThemeConfig(panelWidthPercent = 40, panelHeightPercent = 50, isDarkMode = false, panelBgAlphaPercent = 65)
        val sp = SubPanelConfig(
            id = "sp-geom",
            name = "外观独立几何继承",
            inheritAppearance = false,
            inheritGeometry = true,
            themeOverride = overrideTheme
        )
        val resolved = resolveSubPanelTheme(mainTheme, sp)
        assertEquals(false, resolved.isDarkMode)
        assertEquals(65, resolved.panelBgAlphaPercent)
        assertEquals(72, resolved.panelWidthPercent)
        assertEquals(84, resolved.panelHeightPercent)

        assertEquals(2, com.example.globalminusone.ui.settings.resolveGestureScrollIndex("悬浮球", TriggerWay.NONE))
        assertEquals(3, com.example.globalminusone.ui.settings.resolveGestureScrollIndex("多呼出口", TriggerWay.NONE))
    }
}

private class LocalWave3TestContext(private val root: File) : ContextWrapper(null) {
    private val prefs = LinkedHashMap<String, SharedPreferences>()
    override fun getApplicationContext(): Context = this
    override fun getFilesDir(): File = File(root, "files").apply { mkdirs() }
    override fun getCacheDir(): File = File(root, "cache").apply { mkdirs() }
    override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
        prefs.getOrPut(name ?: "default") { LocalWave3MemoryPrefs() }
}

private class LocalWave3MemoryPrefs : SharedPreferences {
    private val data = linkedMapOf<String, Any?>()
    override fun getAll(): MutableMap<String, *> = data.toMutableMap()
    override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        @Suppress("UNCHECKED_CAST") ((data[key] as? Set<String>)?.toMutableSet() ?: defValues)
    override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = data[key] as? Float ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
    override fun contains(key: String?): Boolean = key != null && key in data
    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val pending = linkedMapOf<String, Any?>()
        private var clearAll = false
        override fun putString(k: String?, v: String?) = apply { if (k != null) pending[k] = v }
        override fun putStringSet(k: String?, v: MutableSet<String>?) = apply { if (k != null) pending[k] = v?.toSet() }
        override fun putInt(k: String?, v: Int) = apply { if (k != null) pending[k] = v }
        override fun putLong(k: String?, v: Long) = apply { if (k != null) pending[k] = v }
        override fun putFloat(k: String?, v: Float) = apply { if (k != null) pending[k] = v }
        override fun putBoolean(k: String?, v: Boolean) = apply { if (k != null) pending[k] = v }
        override fun remove(k: String?) = apply { if (k != null) pending[k] = null }
        override fun clear() = apply { clearAll = true; pending.clear() }
        override fun commit(): Boolean {
            if (clearAll) data.clear()
            pending.forEach { (k, v) -> if (v == null) data.remove(k) else data[k] = v }
            return true
        }
        override fun apply() { commit() }
    }
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
}
