package com.example.globalminusone.data

import com.example.globalminusone.data.agent.AppSettingsDictionary
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.operations.SubPanelKind
import com.example.globalminusone.data.operations.SubPanelTemplate
import com.example.globalminusone.data.policy.CustomSpotlightPrefix
import com.example.globalminusone.data.policy.EdgeTriggerModeProfile
import com.example.globalminusone.data.policy.PanelOpenPageMode
import com.example.globalminusone.data.policy.ScenarioSystemCondition
import com.example.globalminusone.data.policy.ScenarioTriggerProtection
import com.example.globalminusone.data.policy.SuspensionBallInteractionMode
import com.example.globalminusone.data.policy.TriggerSpotBindingMode
import com.example.globalminusone.data.policy.TriggerSpotConfig
import com.example.globalminusone.data.policy.TriggerSpotType
import com.example.globalminusone.data.policy.applyTriggerConfigUpdate
import com.example.globalminusone.data.storage.ConfigurationCodec
import com.example.globalminusone.service.shouldAutoStartOverlayOnBoot
import com.example.globalminusone.system.agent.SelfAgentMutationExecutors
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Behavioral contract tests for the `state_json_v5` wire format across all split configuration
 * domain models (`ThemeModels`, `AdvancedModels`, `PageComponentModels`, `WorkspaceContentModels`,
 * `LegacyCompatModels`, `GlobalMinusOneState`, `ConfigModels`, `AnimationConfig`, `FileBrowserModels`).
 */
class StateJsonV5ContractTest {

    @Test
    fun fullMultiDomainState_roundTripsThroughV5CodecWithExactWireFieldLayout() {
        val nestedApp = ComponentItem(
            id = "nested_app",
            type = ComponentType.APP_ICON,
            title = "终端",
            packageName = "com.example.term",
            appLaunchMode = AppLaunchMode.FLOATING,
            orientation = ComponentOrientation.HORIZONTAL,
            gridCol = 1,
            gridRow = 0,
            gridSpanX = 2,
            gridSpanY = 1,
            bgColorHex = 0xFF1E222A,
            bgAlphaPercent = 88,
            textColorHex = 0xFFEFEFEF,
            textAlphaPercent = 92,
            cornerRadiusDp = 14
        )
        val folderCard = ComponentItem(
            id = "folder_root",
            type = ComponentType.FOLDER,
            title = "效率文件夹",
            showTitle = true,
            containerLayout = ContainerLayoutType.GRID,
            containerColumns = 3,
            containerCompact = true,
            containerPopupWidthDp = 320,
            containerPopupHeightDp = 420,
            containerItemSizeDp = 52,
            containerItemGapDp = 10,
            containerRowGapDp = 12,
            containerItemPaddingVerticalDp = 4,
            containerIconLabelGapDp = 3,
            containerIconSizeDp = 44,
            containerActions = listOf(
                QuickActionItem(
                    id = "qa_1",
                    title = "扫一扫",
                    subtitle = "快捷",
                    iconName = "qr_code_scanner",
                    colorHex = "#1677FF",
                    intentUri = "alipays://platformapi/startapp?saId=10000007",
                    packageName = "com.eg.android.AlipayGphone",
                    xDp = 12,
                    yDp = 24,
                    wDp = 64,
                    hDp = 64,
                    gridCol = 0,
                    gridRow = 1
                )
            ),
            containerComponents = listOf(nestedApp)
        )
        val subPanel = SubPanelConfig(
            id = "sp_work",
            name = "工作区",
            kind = SubPanelKind.CARDS,
            inheritGeometry = false,
            panelWidthPercent = 78,
            panelHeightPercent = 88,
            inheritAppearance = false,
            isDarkMode = true,
            panelBgColorHex = 0xFF181B22,
            panelBgAlphaPercent = 92,
            themeOverride = ThemeConfig(isDarkMode = true, accentColorHex = 0xFF00BCD4),
            landscapeGeometryOverride = PanelGeometryOverride(
                panelWidthPercent = 48,
                panelHeightPercent = 94,
                panelHorizontalOffsetPercent = 4,
                panelVerticalPositionPercent = 50,
                edgeMarginPercent = 2
            ),
            openPageMode = PanelOpenPageMode.LOCKED_PAGE,
            lockedOpenPageId = "page_sp_1",
            lastPageId = "page_sp_1"
        )
        val mainPage = PageConfig(
            id = "page_main",
            name = "主网格页",
            layoutType = PageLayoutType.GRID,
            bgColorHex = 0xFF12161E,
            bgImageUri = "content://media/external/images/42",
            bgImageAlpha = 0.72f,
            gridItemSizeDp = 60,
            gridItemGapDp = 10,
            gridRowGapDp = 14,
            components = listOf(folderCard),
            gridColumnCount = 4,
            gridIconSizeDp = 46,
            gridFillGaps = false,
            gridRowCount = 6,
            gridAutoRows = false
        )
        val subPage = PageConfig(
            id = "page_sp_1",
            name = "子面板页",
            layoutType = PageLayoutType.LINEAR,
            components = listOf(
                ComponentItem(id = "sp_note", type = ComponentType.NOTE_CARD, title = "笔记", textContent = "正文")
            ),
            subPanelId = subPanel.id
        )
        val fullState = GlobalMinusOneState(
            schemaVersion = CURRENT_STATE_SCHEMA_VERSION,
            triggerConfig = TriggerConfig(
                serviceEnabled = true,
                triggerWay = TriggerWay.SIDE_PULLDOWN,
                triggerPosition = TriggerPosition.BOTH,
                defaultShowSide = ShowSideMode.BOTTOM,
                touchWidthPercent = 4,
                touchHeightPercent = 22,
                touchOffsetPercent = 64,
                touchVisible = false,
                touchAlpha = 0.35f,
                touchColorHex = 0xFF80CBC4,
                vibrate = true,
                useSystemVibrate = true,
                avoidInputMethod = true,
                minimumSwipeDistanceDp = 56,
                secondSlideTimeoutMs = 1500,
                sidePullHorizontalOffsetDp = 18,
                singleTapAction = GestureAction.BACK,
                doubleTapAction = GestureAction.SCREEN_ASSISTANT,
                longPressAction = GestureAction.AI_AGENT,
                swipeUpAction = GestureAction.BOTTOM_OPEN_NOS,
                swipeDownAction = GestureAction.NOTIFICATION,
                swipeLeftAction = GestureAction.RIGHT_OPEN_NOS,
                swipeRightAction = GestureAction.LEFT_OPEN_NOS,
                hideInLandscape = false,
                landscapeBehavior = LandscapeTriggerBehavior.SECOND_SLIDE,
                autoStartOnBoot = false,
                blacklistPackages = listOf("com.game.alpha", "com.game.beta"),
                modeProfiles = mapOf(
                    TriggerWay.SIDE_PULLDOWN.name to EdgeTriggerModeProfile(
                        triggerPosition = TriggerPosition.BOTH,
                        defaultShowSide = ShowSideMode.BOTTOM,
                        touchWidthPercent = 4,
                        touchHeightPercent = 22,
                        touchOffsetPercent = 64
                    )
                )
            ).syncLegacyMirrors(),
            triggerSpots = listOf(
                TriggerSpotConfig(
                    id = "spot_bottom",
                    name = "底部热区",
                    enabled = true,
                    spotType = TriggerSpotType.EDGE_BAR,
                    edge = TriggerPosition.BOTTOM,
                    triggerWay = TriggerWay.SLIDE,
                    openAnchorMode = ShowSideMode.BOTTOM,
                    landscapeBehavior = LandscapeTriggerBehavior.ALLOW_DIRECT,
                    bindingMode = TriggerSpotBindingMode.INDEPENDENT_PANEL,
                    boundSubPanelId = subPanel.id,
                    initialPageId = subPage.id,
                    geometryOverride = PanelGeometryOverride(panelWidthPercent = 84, panelHeightPercent = 76)
                )
            ),
            suspensionBallConfig = SuspensionBallConfig(
                radiusDp = 24,
                alpha = 0.82f,
                breatheMode = true,
                autoFadeSeconds = 6,
                mouseMode = true,
                posXPercent = 0.88f,
                posYPercent = 0.54f,
                singleTapAction = GestureAction.LEFT_OPEN_NOS,
                doubleTapAction = GestureAction.REGION_SCREENSHOT,
                longPressAction = GestureAction.BREENO_TOUCH,
                snapToEdge = true,
                showIcon = true,
                breatheFrequencySeconds = 3,
                mouseSpeed = "快",
                mouseRange = 55,
                defaultShowSide = ShowSideMode.LEFT,
                vibrate = false,
                useSystemVibrate = true,
                interactionMode = SuspensionBallInteractionMode.CUSTOM_GESTURES,
                positionLocked = true
            ),
            themeConfig = ThemeConfig(
                isDarkMode = true,
                followSystemDark = true,
                panelWidthPercent = 76,
                panelHeightPercent = 92,
                panelHorizontalOffsetPercent = 4,
                panelVerticalPositionPercent = 48,
                edgeMarginPercent = 3,
                maskColorHex = 0xFF10141C,
                maskAlphaPercent = 36,
                pageTransition = PageTransition.IN_CUBE,
                animationDurationMs = 280,
                moduleAnimations = ModuleAnimationConfig(
                    panelOpenCloseDurationMs = 240,
                    pageSwitchDurationMs = 210,
                    subPanelDurationMs = 190,
                    subPanelTransitionStyle = SubPanelTransitionStyle.FADE_SCALE,
                    cardReorderDurationMs = 160,
                    cardReorderStyle = CardReorderMotionStyle.SNAPPY,
                    containerPopupDurationMs = 175,
                    modalMenuDurationMs = 150
                ),
                coverStatusBar = false,
                backgroundBlurRadius = 32,
                cardBackground = true,
                cardCornerRadiusDp = 14,
                cardSpacingDp = 10,
                panelBgColorHex = 0xFF141820,
                panelBgAlphaPercent = 86,
                dockBgColorHex = 0xFF1E2430,
                dockBgAlphaPercent = 90,
                dockCornerRadiusDp = 20,
                defaultCardBgColorHex = 0xFF232936,
                cardBgAlphaPercent = 94,
                defaultTextColorHex = 0xFFF2F5FA,
                textAlphaPercent = 96,
                titleColorHex = 0xFFFFFFFF,
                titleAlphaPercent = 100,
                accentColorHex = 0xFF4CAF50,
                bgImageUri = "content://media/external/images/99",
                bgImageAlpha = 0.65f,
                adaptLandscapeGeometry = false,
                ignoreLargeScreenWidthCap = true,
                landscapeGeometryOverride = PanelGeometryOverride(
                    panelWidthPercent = 52,
                    panelHeightPercent = 96,
                    panelHorizontalOffsetPercent = 2,
                    panelVerticalPositionPercent = 50,
                    edgeMarginPercent = 2
                )
            ),
            advancedConfig = AdvancedConfig(
                notificationPreferences = NotificationPreferencesConfig(
                    reminderEnabled = true,
                    vibrate = true,
                    autoJumpEnabled = true,
                    allowedPackages = setOf("com.tencent.mm")
                ),
                iconClickBehavior = IconClickBehavior.OPEN_NOS,
                autoCloseInLandscape = false,
                autoCloseOnWidgetClick = false,
                autoStartOnBoot = false,
                gridColumns = 24,
                heightUnitDp = 12,
                layoutLocked = true,
                settingsDarkMode = true,
                settingsFollowSystemTheme = true,
                rootModeEnabled = true,
                autoJumpAccessibility = false,
                highestOverlayLevel = true,
                blacklistPackages = setOf("com.game.alpha", "com.game.beta"),
                eyeProtectionEnabled = true,
                eyeProtectionColorHex = 0x33FFB100,
                autoCopyVerificationCode = true,
                scenarioModes = listOf(
                    ScenarioModeItem(
                        packageName = "com.video.player",
                        appLabel = "视频",
                        volumePercent = 45,
                        brightnessPercent = 70,
                        enabled = true,
                        targetPageId = mainPage.id,
                        targetPodComponentId = folderCard.id,
                        triggerProtection = ScenarioTriggerProtection.SECOND_SLIDE,
                        systemCondition = ScenarioSystemCondition.LANDSCAPE
                    )
                ),
                screenAssistantConfig = ScreenAssistantConfig(
                    ocrEngine = ScreenOcrEngine.PPOCR_WASM,
                    ppOcrLangPack = "en_v5",
                    translateEngine = ScreenTranslateEngine.BILIBILI_INDEX,
                    traditionalProvider = TraditionalTranslateProvider.GOOGLE_WEB,
                    targetLanguage = "en",
                    traditionalCustomUrl = "https://translate.local/api",
                    customOcrUrl = "https://ocr.local/v1",
                    breenoAutoFallbackToBuiltin = true,
                    breenoUsePrivilegedShell = true,
                    usePrivilegedCapture = true,
                    extractSubImagesEnabled = false,
                    lsposedViewCaptureEnabled = true,
                    activeLexiconId = "lex_1",
                    activeLexiconName = "通用双语",
                    wasmOcrPackId = "en_v5",
                    fabXFraction = 0.80f,
                    fabYFraction = 0.55f
                ),
                panelOpenPageMode = PanelOpenPageMode.LOCKED_PAGE,
                lockedOpenPageId = mainPage.id,
                widgetSafeMode = true,
                customSpotlightPrefixes = listOf(
                    CustomSpotlightPrefix("gh", "GitHub", "https://github.com/search?q=%s")
                ),
                batteryCurrentUnitMode = BatteryCurrentUnitMode.MILLI_AMP
            ),
            pages = listOf(mainPage, subPage),
            currentPageIndex = 1,
            editMode = false,
            selectedComponentId = null,
            profiles = listOf(
                ConfigProfile(
                    id = "prof_1",
                    name = "夜间方案",
                    author = "tester",
                    description = "契约测试",
                    updatedAt = 1_700_000_000_000L,
                    stateJson = ""
                )
            ),
            activeProfileId = "prof_1",
            favoriteApps = listOf("com.example.term"),
            appAppearanceOverrides = mapOf(
                "com.example.term" to AppAppearanceOverride(
                    displayName = "终端快捷",
                    iconUri = "content://media/external/images/7"
                )
            ),
            todos = listOf(
                TodoItem(id = "t1", content = "完成契约验证", done = true, createdAt = 1_700_000_001_000L)
            ),
            clipboardHistory = listOf(
                ClipboardRecord(id = "c1", text = "snippet", pinned = true, timestamp = 1_700_000_002_000L)
            ),
            fileBrowserConfig = FileBrowserConfig(
                roots = listOf(FileBrowserRoot("content://tree/docs", "文档")),
                sortOrder = FileBrowserSortOrder.MODIFIED,
                sortDescending = true,
                showHidden = true,
                windowWidthFraction = 0.85f,
                windowHeightFraction = 0.70f,
                windowXFraction = 0.08f,
                windowYFraction = 0.12f,
                favorites = listOf(FileBrowserBookmark(title = "收藏", path = "/sdcard/Documents")),
                recent = listOf(FileBrowserBookmark(title = "最近", path = "/sdcard/Download"))
            ),
            boundWidgets = listOf(
                BoundWidgetInfo(
                    appWidgetId = 101,
                    providerPackage = "com.example.clock",
                    providerClass = "com.example.clock.ClockProvider",
                    label = "时钟",
                    heightDp = 160
                )
            ),
            subPanels = listOf(subPanel),
            subPanelLibrary = listOf(
                SubPanelTemplate(
                    id = "tpl_1",
                    name = "模板",
                    config = subPanel,
                    pages = listOf(subPage),
                    updatedAt = 1_700_000_003_000L
                )
            ),
            noteText = "多域往返正文",
            appearanceConfig = AppearanceConfig(
                themePreset = ThemePreset.CYBER_NEON,
                panelWidthFraction = 0.76f,
                cardCornerRadiusDp = 14,
                cardAlpha = 0.94f,
                cardSpacingDp = 10,
                backgroundBlurRadius = 32,
                backgroundDimAlpha = 0.36f,
                accentColorHex = "#4CAF50",
                appGridColumns = 5,
                showAppLabels = false,
                customMotto = "高效工具",
                searchEngineName = "Bing",
                searchEngineUrl = "https://www.bing.com/search?q=%s",
                useDynamicColor = true
            ),
            cards = listOf(
                CardConfig(
                    id = "legacy_card_1",
                    type = CardType.CUSTOM_IMAGE,
                    title = "旧相框",
                    enabled = true,
                    collapsed = true,
                    order = 3,
                    widgetId = 101,
                    customImageUri = "content://media/external/images/12",
                    customImageHeightDp = 240
                )
            ),
            quickActions = listOf(
                QuickActionItem(id = "legacy_qa", title = "旧动作", intentUri = "action:lock")
            )
        )

        val encoded = ConfigurationCodec.encode(fullState)
        val rootObj: JsonObject = ConfigurationCodec.json.parseToJsonElement(encoded).jsonObject
        val expectedTopLevelKeys = setOf(
            "schemaVersion", "triggerConfig", "triggerSpots", "suspensionBallConfig",
            "themeConfig", "advancedConfig", "pages", "currentPageIndex", "editMode",
            "selectedComponentId", "profiles", "activeProfileId", "favoriteApps",
            "appAppearanceOverrides", "todos", "clipboardHistory", "fileBrowserConfig",
            "boundWidgets", "subPanels", "subPanelLibrary", "noteText",
            "appearanceConfig", "cards", "quickActions"
        )
        assertEquals(expectedTopLevelKeys, rootObj.keys)

        val decoded = ConfigurationCodec.decodeValidatedState(encoded)
        assertEquals(fullState, decoded)
    }

    @Test
    fun minimalLegacyJsonWithUnknownKeys_decodesStableDefaultsAndMigratesNestedRowGaps() {
        val legacyMinimalJson = """
            {
              "unknownFutureRootField": "ignored",
              "themeConfig": {
                "isDarkMode": true,
                "unknownThemeFlag": 123
              },
              "advancedConfig": {
                "autoStartOnBoot": false,
                "unknownAdvFlag": "x"
              },
              "triggerConfig": {
                "autoStartOnBoot": true,
                "unknownTriggerFlag": true
              },
              "pages": [
                {
                  "id": "p_legacy",
                  "name": "旧页",
                  "gridRowGapDp": -1,
                  "components": [
                    {
                      "id": "outer_box",
                      "type": "CONTAINER_BOX",
                      "containerRowGapDp": -1,
                      "containerComponents": [
                        {
                          "id": "inner_folder",
                          "type": "FOLDER",
                          "containerRowGapDp": -1
                        }
                      ]
                    }
                  ]
                }
              ],
              "subPanelLibrary": [
                {
                  "id": "tpl_legacy",
                  "name": "旧模板",
                  "pages": [
                    {
                      "id": "tpl_p1",
                      "name": "模板页",
                      "gridRowGapDp": -1,
                      "components": [
                        {
                          "id": "tpl_box",
                          "type": "CONTAINER_BOX",
                          "containerRowGapDp": -1
                        }
                      ]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val decoded = ConfigurationCodec.decodeValidatedState(legacyMinimalJson)

        // Schema upgraded and legacy -1 row-gap sentinels migrated recursively (pages + subPanelLibrary)
        assertEquals(CURRENT_STATE_SCHEMA_VERSION, decoded.schemaVersion)
        val page = decoded.pages.single()
        assertEquals(ROW_GAP_INHERIT, page.gridRowGapDp)
        val outer = page.components.single()
        assertEquals(ROW_GAP_INHERIT, outer.containerRowGapDp)
        assertEquals(ROW_GAP_INHERIT, outer.containerComponents.single().containerRowGapDp)
        val tplPage = decoded.subPanelLibrary.single().pages.single()
        assertEquals(ROW_GAP_INHERIT, tplPage.gridRowGapDp)
        assertEquals(ROW_GAP_INHERIT, tplPage.components.single().containerRowGapDp)

        // Stable defaults preserved for omitted fields across all domain models
        assertTrue(decoded.themeConfig.isDarkMode)
        assertEquals(70, decoded.themeConfig.panelWidthPercent)
        assertEquals(PageTransition.TRANSLATION, decoded.themeConfig.pageTransition)
        assertTrue(decoded.themeConfig.adaptLandscapeGeometry)
        assertFalse(decoded.themeConfig.ignoreLargeScreenWidthCap)
        assertEquals(32, decoded.advancedConfig.gridColumns)
        assertEquals(IconClickBehavior.OPEN_SETTINGS, decoded.advancedConfig.iconClickBehavior)
        assertEquals(BatteryCurrentUnitMode.AUTO, decoded.advancedConfig.batteryCurrentUnitMode)
        assertEquals(PanelOpenPageMode.LAST_VISITED, decoded.advancedConfig.panelOpenPageMode)
        assertEquals(ThemePreset.DARK_GLASS, decoded.appearanceConfig.themePreset)
        assertFalse(decoded.appearanceConfig.useDynamicColor)
        assertEquals(ComponentOrientation.AUTO, outer.orientation)
        assertEquals(AppLaunchMode.NORMAL, outer.appLaunchMode)
        assertTrue(outer.autoHeight)
        assertTrue(outer.type.isContainerType())
        assertTrue(outer.containerComponents.single().type.isContainerType())

        // Canonical TriggerConfig.autoStartOnBoot is mirrored into legacy AdvancedConfig on decode
        assertTrue(decoded.triggerConfig.autoStartOnBoot)
        assertTrue(decoded.advancedConfig.autoStartOnBoot)
    }

    @Test
    fun p103_autoStartOnBootIsSingleSourceOnTriggerAndMirrorsToLegacyAdvanced() {
        // AI settings dictionary exposes autoStartOnBoot ONLY under trigger, never advanced
        val triggerKeys = AppSettingsDictionary.entriesForSection("trigger").map { it.key }.toSet()
        val advancedKeys = AppSettingsDictionary.entriesForSection("advanced").map { it.key }.toSet()
        assertTrue("trigger.autoStartOnBoot must remain exposed", "autoStartOnBoot" in triggerKeys)
        assertFalse("advanced.autoStartOnBoot must not be exposed as a second write track", "autoStartOnBoot" in advancedKeys)

        // AI settings validator accepts trigger.autoStartOnBoot and rejects dead advanced.autoStartOnBoot
        assertNull(
            SelfAgentMutationExecutors.validateSettingsArgs(
                buildJsonObject {
                    put("section", "trigger")
                    put("patch", buildJsonObject { put("autoStartOnBoot", false) })
                }
            )
        )
        val advErr = SelfAgentMutationExecutors.validateSettingsArgs(
            buildJsonObject {
                put("section", "advanced")
                put("patch", buildJsonObject { put("autoStartOnBoot", false) })
            }
        )
        assertNotNull("Writing dead advanced.autoStartOnBoot must be rejected", advErr)

        // Updating triggerConfig.autoStartOnBoot mirrors into advancedConfig.autoStartOnBoot and governs BootReceiver
        val initial = GlobalMinusOneState()
        assertTrue(initial.triggerConfig.autoStartOnBoot)
        assertTrue(initial.advancedConfig.autoStartOnBoot)

        val disabled = applyTriggerConfigUpdate(initial) { it.copy(autoStartOnBoot = false) }
        assertFalse(disabled.triggerConfig.autoStartOnBoot)
        assertFalse(disabled.advancedConfig.autoStartOnBoot)
        assertFalse(
            shouldAutoStartOverlayOnBoot(
                serviceEnabled = disabled.triggerConfig.serviceEnabled,
                autoStartOnBoot = disabled.triggerConfig.autoStartOnBoot,
                canDrawOverlays = true,
                configDegraded = false
            )
        )

        val reenabled = applyTriggerConfigUpdate(disabled) { it.copy(autoStartOnBoot = true) }
        assertTrue(reenabled.triggerConfig.autoStartOnBoot)
        assertTrue(reenabled.advancedConfig.autoStartOnBoot)
        assertTrue(
            shouldAutoStartOverlayOnBoot(
                serviceEnabled = reenabled.triggerConfig.serviceEnabled,
                autoStartOnBoot = reenabled.triggerConfig.autoStartOnBoot,
                canDrawOverlays = true,
                configDegraded = false
            )
        )
    }
}
