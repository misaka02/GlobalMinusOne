package com.example.globalminusone.backup

import com.example.globalminusone.data.AdvancedConfig
import com.example.globalminusone.data.CURRENT_STATE_SCHEMA_VERSION
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.LandscapeTriggerBehavior
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.PageTransition
import com.example.globalminusone.data.PanelGeometryOverride
import com.example.globalminusone.data.ROW_GAP_INHERIT
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.backup.BackupCrossFormFactorMode
import com.example.globalminusone.data.backup.BackupImportSelection
import com.example.globalminusone.data.backup.BackupSourceSummary
import com.example.globalminusone.data.backup.CrossFormFactorBackupAdapter
import com.example.globalminusone.data.backup.NativeBackupCodec
import com.example.globalminusone.data.backup.PageImportMode
import com.example.globalminusone.data.backup.analyzeBackupCompatibility
import com.example.globalminusone.data.backup.mergeSelectedBackupState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.operations.ConfigProfileOperations
import com.example.globalminusone.data.policy.ScreenFormFactor
import com.example.globalminusone.data.policy.ScreenFormFactorPolicy
import com.example.globalminusone.data.storage.ConfigurationCodec
import com.example.globalminusone.testsupport.MemoryPreferences
import com.example.globalminusone.ui.panel.layout.PageViewportStore
import com.example.globalminusone.ui.settings.resolveInitialBackupGeometryFlag
import com.example.globalminusone.ui.settings.resolveModeSwitchGeometryFlag
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class LegacyBackupImportAccuracyRegressionTest {

    private val phoneProfile = ScreenFormFactorPolicy.resolveFromDp(412f, 915f, 412f)
    private val tabletLandscapeProfile = ScreenFormFactorPolicy.resolveFromDp(1138f, 712f, 712f)

    @Test
    fun `narrow phone sidebar backup without sourceWidthDp is not misclassified as tablet`() {
        for (widthPct in listOf(38, 42, 48)) {
            val narrowPhoneBackup = GlobalMinusOneState(
                themeConfig = ThemeConfig(
                    panelWidthPercent = widthPct,
                    panelHeightPercent = 86,
                    cardSpacingDp = 6
                ),
                pages = listOf(
                    PageConfig(
                        id = "narrow-grid",
                        name = "窄边栏网格",
                        layoutType = PageLayoutType.GRID,
                        gridColumnCount = 3,
                        gridItemSizeDp = 52,
                        gridIconSizeDp = 32,
                        gridItemGapDp = 6
                    )
                )
            )
            val hostDefault = GlobalMinusOneState(themeConfig = ThemeConfig(panelWidthPercent = 70, panelHeightPercent = 100))

            val result = CrossFormFactorBackupAdapter.adaptBackupForHostDevice(
                incoming = narrowPhoneBackup,
                current = hostDefault,
                sourceSummary = null,
                hostProfile = phoneProfile,
                mode = BackupCrossFormFactorMode.SMART_ADAPT
            )

            assertFalse("widthPct=$widthPct must stay same-form-factor on phone", result.assessment.isCrossFormFactor)
            assertEquals(ScreenFormFactor.PHONE, result.assessment.sourceFormFactor)
            assertEquals(widthPct, result.state.themeConfig.panelWidthPercent)
            assertEquals(86, result.state.themeConfig.panelHeightPercent)
            assertEquals(6, result.state.themeConfig.cardSpacingDp)
            assertEquals(52, result.state.pages.single().gridItemSizeDp)
            assertEquals(32, result.state.pages.single().gridIconSizeDp)
        }
    }

    @Test
    fun `full import defaults to applying source geometry even when host default differs significantly`() {
        val incoming = GlobalMinusOneState(
            themeConfig = ThemeConfig(
                panelWidthPercent = 46,
                panelHeightPercent = 80,
                panelHorizontalOffsetPercent = 12,
                panelVerticalPositionPercent = 72,
                edgeMarginPercent = 6,
                coverStatusBar = false,
                landscapeGeometryOverride = PanelGeometryOverride(52, 92, 4, 50, 3)
            ),
            advancedConfig = AdvancedConfig(gridColumns = 24),
            pages = listOf(PageConfig(id = "user-page", name = "自定义页"))
        )
        val freshHost = GlobalMinusOneState(
            themeConfig = ThemeConfig(panelWidthPercent = 70, panelHeightPercent = 100),
            advancedConfig = AdvancedConfig(gridColumns = 32)
        )

        val issues = analyzeBackupCompatibility(incoming, freshHost)
        assertTrue("Compatibility issues should be reported for awareness", issues.isNotEmpty())
        assertTrue("Full import must default to keeping backup geometry", resolveInitialBackupGeometryFlag(defaultPageAppendOnly = false))
        assertFalse("Page-append flow keeps host geometry by default", resolveInitialBackupGeometryFlag(defaultPageAppendOnly = true))
        assertTrue(resolveModeSwitchGeometryFlag(switchingToFullReplace = true, current = false, userOverrodeGeometry = false))
        assertFalse(
            "Switching back to full import must preserve explicit user choice applySourceGeometry=false",
            resolveModeSwitchGeometryFlag(switchingToFullReplace = true, current = false, userOverrodeGeometry = true)
        )

        val merged = mergeSelectedBackupState(
            current = freshHost,
            incoming = incoming,
            selection = BackupImportSelection(
                importThemeAndPanel = true,
                importTriggersAndBall = true,
                selectedPageIds = setOf("user-page"),
                pageImportMode = PageImportMode.REPLACE_ALL,
                applySourcePanelGeometry = resolveInitialBackupGeometryFlag(defaultPageAppendOnly = false),
                restoreFullUserData = true
            )
        )

        assertEquals(46, merged.themeConfig.panelWidthPercent)
        assertEquals(80, merged.themeConfig.panelHeightPercent)
        assertEquals(12, merged.themeConfig.panelHorizontalOffsetPercent)
        assertEquals(72, merged.themeConfig.panelVerticalPositionPercent)
        assertEquals(6, merged.themeConfig.edgeMarginPercent)
        assertFalse(merged.themeConfig.coverStatusBar)
        assertEquals(incoming.themeConfig.landscapeGeometryOverride, merged.themeConfig.landscapeGeometryOverride)
        assertEquals(24, merged.advancedConfig.gridColumns)
    }

    @Test
    fun `dirty legacy json with unknown enums explicit nulls old bounds mirror fields and profile decodes accurately`() {
        val legacyProfileSnap = """
            {
              "themeConfig": { "panelWidthPercent": 50, "edgeMarginPercent": 20, "cardSpacingDp": 44, "pageTransition": "REMOVED_FX" },
              "triggerConfig": { "side": "RIGHT", "hideInLandscape": false, "minimumSwipeDistanceDp": 12 },
              "pages": [{ "id": "snap-p1", "name": "旧方案页", "gridRowGapDp": -1, "components": [] }]
            }
        """.trimIndent()
        val escapedProfileSnap = legacyProfileSnap.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "")
        val dirtyLegacyJson = """
            {
              "triggerConfig": {
                "enabled": false,
                "side": "RIGHT",
                "style": "FLOATING_BALL",
                "verticalPositionPercent": 0.35,
                "indicatorAlpha": 0.82,
                "indicatorColorHex": "#336699",
                "vibrateOnTrigger": false,
                "hideInLandscape": false,
                "minimumSwipeDistanceDp": 12,
                "blacklistPackages": ["com.legacy.game", "  "]
              },
              "themeConfig": {
                "panelWidthPercent": 44,
                "panelHeightPercent": 88,
                "edgeMarginPercent": 20,
                "cardSpacingDp": 45,
                "pageTransition": "OBSOLETE_TRANSITION_V1",
                "accentColorHex": null
              },
              "advancedConfig": {
                "heightUnitDp": 96,
                "gridColumns": 32
              },
              "noteText": null,
              "activeProfileId": null,
              "pages": [
                {
                  "id": "old-home",
                  "name": "老主屏",
                  "gridRowGapDp": -1,
                  "components": [
                    {
                      "id": "box-1",
                      "type": "CONTAINER_BOX",
                      "containerRowGapDp": -1,
                      "containerComponents": []
                    }
                  ]
                }
              ],
              "profiles": [
                {
                  "id": "p-old",
                  "name": "老方案",
                  "updatedAt": 1700000000000,
                  "stateJson": "$escapedProfileSnap"
                }
              ]
            }
        """.trimIndent()

        val decoded = NativeBackupCodec.readCompatible(
            dirtyLegacyJson.byteInputStream(Charsets.UTF_8),
            emptyMap(),
            emptyMap()
        )
        val st = decoded.payload.state

        assertFalse(st.triggerConfig.serviceEnabled)
        assertEquals(TriggerPosition.RIGHT, st.triggerConfig.triggerPosition)
        assertEquals(TriggerWay.SUSPENSION_BALL, st.triggerConfig.triggerWay)
        assertEquals(35, st.triggerConfig.touchOffsetPercent)
        assertEquals(0.82f, st.triggerConfig.touchAlpha, 0.001f)
        assertEquals(0xFF336699L, st.triggerConfig.touchColorHex)
        assertFalse(st.triggerConfig.vibrate)
        assertFalse(st.triggerConfig.hideInLandscape)
        assertEquals(LandscapeTriggerBehavior.ALLOW_DIRECT, st.triggerConfig.landscapeBehavior)
        assertEquals(LandscapeTriggerBehavior.ALLOW_DIRECT, st.triggerConfig.resolvedLandscapeBehavior())
        assertEquals(16, st.triggerConfig.minimumSwipeDistanceDp)
        assertEquals(setOf("com.legacy.game"), st.advancedConfig.blacklistPackages)
        assertEquals(listOf("com.legacy.game"), st.triggerConfig.blacklistPackages)
        assertEquals(44, st.themeConfig.panelWidthPercent)
        assertEquals(88, st.themeConfig.panelHeightPercent)
        assertEquals(15, st.themeConfig.edgeMarginPercent)
        assertEquals(32, st.themeConfig.cardSpacingDp)
        assertEquals(48, st.advancedConfig.heightUnitDp)
        assertEquals(ROW_GAP_INHERIT, st.pages.single().gridRowGapDp)
        assertEquals(ROW_GAP_INHERIT, st.pages.single().components.single().containerRowGapDp)
        assertEquals(1, st.profiles.size)
        NativeBackupCodec.validatePayload(decoded.payload)

        // Verify profiles[0].stateJson AST upgrade and normalized decoded content.
        val profileRaw = st.profiles.single().stateJson
        val profileObj = ConfigurationCodec.json.parseToJsonElement(profileRaw).jsonObject
        assertEquals(CURRENT_STATE_SCHEMA_VERSION, profileObj.getValue("schemaVersion").jsonPrimitive.int)
        assertEquals(16, profileObj.getValue("triggerConfig").jsonObject.getValue("minimumSwipeDistanceDp").jsonPrimitive.int)
        assertEquals(
            ROW_GAP_INHERIT,
            profileObj.getValue("pages").jsonArray.single().jsonObject.getValue("gridRowGapDp").jsonPrimitive.int
        )
        val decodedProfile = requireNotNull(ConfigProfileOperations.decodeSnapshot(st.profiles.single()))
        assertEquals(50, decodedProfile.themeConfig.panelWidthPercent)
        assertEquals(15, decodedProfile.themeConfig.edgeMarginPercent)
        assertEquals(32, decodedProfile.themeConfig.cardSpacingDp)
        assertEquals(PageTransition.TRANSLATION, decodedProfile.themeConfig.pageTransition)
        assertEquals(TriggerPosition.RIGHT, decodedProfile.triggerConfig.triggerPosition)
        assertEquals(16, decodedProfile.triggerConfig.minimumSwipeDistanceDp)
        assertFalse(decodedProfile.triggerConfig.hideInLandscape)
        assertEquals(LandscapeTriggerBehavior.ALLOW_DIRECT, decodedProfile.triggerConfig.landscapeBehavior)
        assertEquals(ROW_GAP_INHERIT, decodedProfile.pages.single().gridRowGapDp)
        assertTrue("Compact profile snapshot must not gain default nested profiles", decodedProfile.profiles.isEmpty())

        // Local cold-start decode path (decodeValidatedState) must share prepareDecodedState parity.
        val coldStart = ConfigurationCodec.decodeValidatedState(dirtyLegacyJson)
        assertEquals(
            st.copy(todos = emptyList(), clipboardHistory = emptyList()),
            coldStart.copy(todos = emptyList(), clipboardHistory = emptyList())
        )
        val coldStartProfile = ConfigurationCodec.decodeValidatedState(coldStart.profiles.single().stateJson, isProfileSnapshot = true)
        assertEquals(
            decodedProfile.copy(todos = emptyList(), clipboardHistory = emptyList()),
            coldStartProfile.copy(todos = emptyList(), clipboardHistory = emptyList())
        )

        // Legacy hideInLandscape=true without landscapeBehavior backfills HIDE; modern explicit null stays lossless.
        val legacyHideTrue = ConfigurationCodec.decodeValidatedState(
            """{"triggerConfig":{"hideInLandscape":true},"pages":[{"id":"p1","name":"P1","components":[]}]}"""
        )
        assertTrue(legacyHideTrue.triggerConfig.hideInLandscape)
        assertEquals(LandscapeTriggerBehavior.HIDE, legacyHideTrue.triggerConfig.landscapeBehavior)
        val modernDefault = GlobalMinusOneState(pages = listOf(PageConfig(id = "p1", name = "P1")))
        val modernRoundTrip = ConfigurationCodec.decodeValidatedState(ConfigurationCodec.encode(modernDefault))
        assertNull(modernRoundTrip.triggerConfig.landscapeBehavior)
        assertTrue(modernRoundTrip.triggerConfig.hideInLandscape)

        // Same dirty payload wrapped in a ZIP archive must also read and normalize cleanly.
        val rawConfig = """{"state":$dirtyLegacyJson}""".toByteArray(Charsets.UTF_8)
        val manifest = """{"format":"GlobalMinusOne","version":1,"hashes":{"configuration.json":"${NativeBackupCodec.sha256(rawConfig)}"}}"""
            .toByteArray(Charsets.UTF_8)
        val zipBytes = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { z ->
                z.putNextEntry(ZipEntry("manifest.json")); z.write(manifest); z.closeEntry()
                z.putNextEntry(ZipEntry("configuration.json")); z.write(rawConfig); z.closeEntry()
            }
        }.toByteArray()
        val fromZip = NativeBackupCodec.read(ByteArrayInputStream(zipBytes))
        assertEquals(44, fromZip.payload.state.themeConfig.panelWidthPercent)
        assertEquals(15, fromZip.payload.state.themeConfig.edgeMarginPercent)
        assertEquals(TriggerPosition.RIGHT, fromZip.payload.state.triggerConfig.triggerPosition)
        assertEquals(LandscapeTriggerBehavior.ALLOW_DIRECT, fromZip.payload.state.triggerConfig.landscapeBehavior)
    }

    @Test
    fun `tablet host narrow backup without source dimension metadata keeps preview and smartAdapt consistent`() {
        val narrowTabletBackup = GlobalMinusOneState(
            themeConfig = ThemeConfig(panelWidthPercent = 40, panelHeightPercent = 90),
            advancedConfig = AdvancedConfig(autoCloseInLandscape = false),
            triggerConfig = TriggerConfig(
                hideInLandscape = false,
                landscapeBehavior = LandscapeTriggerBehavior.ALLOW_DIRECT
            ),
            pages = listOf(PageConfig(id = "tab-narrow", name = "平板窄边栏"))
        )
        val legacySummaryNoDimensions = BackupSourceSummary(
            panelWidthPercent = 40,
            panelHeightPercent = 90,
            sourceWidthDp = 0,
            sourceHeightDp = 0
        )

        val result = CrossFormFactorBackupAdapter.adaptBackupForHostDevice(
            incoming = narrowTabletBackup,
            current = GlobalMinusOneState(themeConfig = ThemeConfig(panelWidthPercent = 36)),
            sourceSummary = legacySummaryNoDimensions,
            hostProfile = tabletLandscapeProfile,
            mode = BackupCrossFormFactorMode.SMART_ADAPT
        )

        assertFalse("Preview classifies narrow non-phone-like backup as same-form-factor", result.assessment.isCrossFormFactor)
        assertEquals(ScreenFormFactor.TABLET_OR_UNFOLDED, result.assessment.sourceFormFactor)
        assertEquals(
            "SMART_ADAPT must match preview and not rescale same-form-factor narrow backup",
            40,
            result.state.themeConfig.panelWidthPercent
        )
        assertNull(result.state.themeConfig.landscapeGeometryOverride)
    }

    @Test
    fun `legacy cards-only json without pages array migrates enabled cards into home page`() {
        val cardsOnlyJson = """
            {
              "themeConfig": { "panelWidthPercent": 62 },
              "cards": [
                { "id": "c-clip", "type": "CLIPBOARD", "title": "我的剪贴板", "enabled": true, "order": 2 },
                { "id": "c-img", "type": "CUSTOM_IMAGE", "title": "桌面图", "enabled": true, "order": 1, "customImageUri": "file:///old/pic.png" },
                { "id": "c-off", "type": "TODO_NOTES", "title": "已关闭便签", "enabled": false, "order": 0 }
              ]
            }
        """.trimIndent()

        val decoded = NativeBackupCodec.readCompatible(cardsOnlyJson.byteInputStream(Charsets.UTF_8), emptyMap(), emptyMap())
        val page = decoded.payload.state.pages.single()
        assertEquals("legacy-cards-home", page.id)
        assertEquals(PageLayoutType.LINEAR, page.layoutType)
        assertEquals(listOf("c-img", "c-clip"), page.components.map { it.id })
        assertEquals(listOf(ComponentType.SINGLE_IMAGE, ComponentType.CLIPBOARD_CARD), page.components.map { it.type })
        assertEquals("file:///old/pic.png", page.components.first().imageUri)

        val directDecoded = ConfigurationCodec.decodeValidatedState(cardsOnlyJson)
        assertEquals(page.components, directDecoded.pages.single().components)
    }

    @Test
    fun `config code import increments restore generation and viewport store clears stale offsets`() {
        val repository = MinusOneRepository(MemoryPreferences())
        val beforeGen = repository.configurationRestoreGeneration.value
        val incoming = GlobalMinusOneState(
            themeConfig = ThemeConfig(panelWidthPercent = 54, panelHeightPercent = 88),
            pages = listOf(PageConfig(id = "page_home", name = "导入主页"))
        )

        val result = repository.importConfigCodeResult(ConfigurationCodec.encode(incoming))
        assertTrue(result.isSuccess)
        assertEquals(beforeGen + 1L, repository.configurationRestoreGeneration.value)
        assertEquals(54, repository.state.value.themeConfig.panelWidthPercent)

        val viewports = PageViewportStore()
        val oldMemory = viewports.page("page_home")
        assertTrue(oldMemory.recordGridScroll(420, expectedRevision = 0L))
        assertTrue(oldMemory.recordFreeScroll(310, expectedRevision = 0L))
        assertEquals(420, oldMemory.gridScrollPx)

        // Synchronous restore-generation reset must invalidate the old PageViewportMemory revision immediately.
        assertTrue(viewports.syncRestoreGeneration(repository.configurationRestoreGeneration.value))
        assertFalse(viewports.syncRestoreGeneration(repository.configurationRestoreGeneration.value))
        assertEquals(0, oldMemory.gridScrollPx)
        assertEquals(0, oldMemory.freeScrollPx)
        assertTrue(oldMemory.restoreRevision > 0L)
        assertFalse(
            "Stale observer holding pre-restore revision must not write old offset back",
            oldMemory.recordGridScroll(500, expectedRevision = 0L)
        )
        assertEquals(0, oldMemory.gridScrollPx)

        val freshMemory = viewports.page("page_home")
        assertEquals(0, freshMemory.gridScrollPx)
        assertTrue(
            "Fresh same-ID page memory must carry a higher revision than pre-restore observers",
            freshMemory.restoreRevision > 0L
        )
        assertTrue(freshMemory.recordGridScroll(120, expectedRevision = freshMemory.restoreRevision))
        assertEquals(120, freshMemory.gridScrollPx)
    }
}
