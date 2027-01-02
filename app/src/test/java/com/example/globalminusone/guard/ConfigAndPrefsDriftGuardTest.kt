package com.example.globalminusone.guard

import com.example.globalminusone.data.AdvancedConfig
import com.example.globalminusone.data.AppearanceConfig
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.LandscapeTriggerBehavior
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.ScreenAssistantConfig
import com.example.globalminusone.data.ShowSideMode
import com.example.globalminusone.data.SuspensionBallConfig
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.agent.AgentToolRegistry
import com.example.globalminusone.data.agent.AppSettingsDictionary
import com.example.globalminusone.data.backup.BackupPreference
import com.example.globalminusone.data.backup.BackupSourceSummary
import com.example.globalminusone.data.backup.CompanionBackupRegistry
import com.example.globalminusone.data.backup.DecodedNativeBackup
import com.example.globalminusone.data.backup.NativeBackupCodec
import com.example.globalminusone.data.backup.NativeBackupPayload
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.policy.TriggerSpotBindingMode
import com.example.globalminusone.data.policy.TriggerSpotConfig
import com.example.globalminusone.data.policy.TriggerSpotType
import com.example.globalminusone.data.storage.AppPrefs
import com.example.globalminusone.data.storage.AppPrefsPolicy
import com.example.globalminusone.data.storage.ConfigurationCodec
import com.example.globalminusone.system.agent.SelfAgentMutationExecutors
import com.example.globalminusone.system.agent.SelfAgentTriggerSpotExecutors
import com.example.globalminusone.system.agent.buildInspectorTriggerSpotsArray
import com.example.globalminusone.testsupport.MemoryPreferences
import com.example.globalminusone.ui.settings.SettingsSearchIndex
import com.example.globalminusone.ui.settings.ToolsSegment
import com.example.globalminusone.ui.settings.TriggerSegment
import com.example.globalminusone.ui.settings.resolveWorkspaceDestination
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import com.example.globalminusone.testsupport.resolveMainPackageRoot

class ConfigAndPrefsDriftGuardTest {

    @OptIn(ExperimentalSerializationApi::class)
    @Test
    fun `drift guard 1 all serializable config model fields are AI-covered or explicitly excluded`() {
        val sectionDescriptors: List<Triple<String, String, SerialDescriptor>> = listOf(
            Triple("ThemeConfig", "theme", ThemeConfig.serializer().descriptor),
            Triple("AppearanceConfig", "appearance", AppearanceConfig.serializer().descriptor),
            Triple("TriggerConfig", "trigger", TriggerConfig.serializer().descriptor),
            Triple("SuspensionBallConfig", "ball", SuspensionBallConfig.serializer().descriptor),
            Triple("AdvancedConfig", "advanced", AdvancedConfig.serializer().descriptor),
            Triple("ScreenAssistantConfig", "screen_assistant", ScreenAssistantConfig.serializer().descriptor)
        )
        sectionDescriptors.forEach { (modelName, section, desc) ->
            val covered = AppSettingsDictionary.entriesForSection(section).map { it.key }.toSet()
            val excluded = TEST_EXCLUDED_MODEL_FIELDS[modelName].orEmpty()
            desc.elementNames.forEach { field ->
                val inCovered = field in covered
                val reason = excluded[field]
                assertTrue(
                    "$modelName.$field is missing from AppSettingsDictionary($section) and EXCLUDED_MODEL_FIELDS",
                    inCovered || !reason.isNullOrBlank()
                )
            }
        }

        val srcRoot = resolveMainPackageRoot()
        val liveToolsTsv = checkNotNull(
            AgentToolRegistry::class.java.getResourceAsStream("/gmo_catalog/catalog.tsv")
        ).bufferedReader(Charsets.UTF_8).use { it.readText() }.split('\u001C')[3]
        val liveAgentSources = listOf(File(srcRoot, "system/agent"), File(srcRoot, "data/agent"))
            .flatMap { dir ->
                dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
            }
            .joinToString("\n") { it.readText() } + "\n" + liveToolsTsv
        val layoutDescriptors: List<Pair<String, SerialDescriptor>> = listOf(
            "SubPanelConfig" to SubPanelConfig.serializer().descriptor,
            "PageConfig" to PageConfig.serializer().descriptor,
            "ComponentItem" to ComponentItem.serializer().descriptor
        )
        layoutDescriptors.forEach { (modelName, desc) ->
            val excluded = TEST_EXCLUDED_MODEL_FIELDS[modelName].orEmpty()
            desc.elementNames.forEach { field ->
                val reason = excluded[field]
                val referenced = Regex("""\b${Regex.escape(field)}\b""").containsMatchIn(liveAgentSources)
                assertTrue(
                    "$modelName.$field is missing from live agent layout sources and EXCLUDED_MODEL_FIELDS",
                    referenced || !reason.isNullOrBlank()
                )
            }
        }
        verifyTriggerSpotConfigStructuredContract()

        // Every writable entry in AppSettingsDictionary must validate cleanly with a valid sample value.
        AppSettingsDictionary.entries.filter { it.kind != 'R' }.forEach { e ->
            val sampleVal = when (e.kind) {
                'B' -> JsonPrimitive(true)
                'I' -> JsonPrimitive(e.min.toInt())
                'F' -> JsonPrimitive(e.min)
                'C', 'O', 'H' -> JsonPrimitive("#FF2196F3")
                'E' -> JsonPrimitive(e.enums!!.first().name)
                'N' -> JsonPrimitive(if (e.section == "browser" && e.key == "searchEngine") "BING" else "ok")
                'S' -> JsonPrimitive("sample")
                'L' -> JsonArray(listOf(JsonPrimitive("com.example.demo")))
                else -> JsonPrimitive("")
            }
            val err = SelfAgentMutationExecutors.validateSettingsArgs(
                buildJsonObject {
                    put("section", e.section)
                    put("patch", buildJsonObject { put(e.key, sampleVal) })
                }
            )
            assertNull("Dictionary entry ${e.section}.${e.key} rejected valid sample: $err", err)
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun verifyTriggerSpotConfigStructuredContract() {
        val descriptorFields = TriggerSpotConfig.serializer().descriptor.elementNames.toSet()

        // 1. Behavioral inspector coverage: execute buildInspectorTriggerSpotsArray against non-default spot values.
        val inspectedSpot = TriggerSpotConfig(
            id = "spot-guard-1",
            name = "契约检验入口",
            enabled = false,
            spotType = TriggerSpotType.FLOATING_BALL,
            edge = TriggerPosition.RIGHT,
            triggerWay = TriggerWay.SUSPENSION_BALL,
            openAnchorMode = ShowSideMode.BOTTOM,
            landscapeBehavior = LandscapeTriggerBehavior.SECOND_SLIDE,
            bindingMode = TriggerSpotBindingMode.INDEPENDENT_PANEL,
            boundSubPanelId = "sub-guard-1"
        )
        val inspectorJson = buildInspectorTriggerSpotsArray(
            GlobalMinusOneState(triggerSpots = listOf(inspectedSpot))
        ).single().jsonObject
        val inspectorAssertions: Map<String, () -> Unit> = mapOf(
            "id" to { assertEquals(inspectedSpot.id, inspectorJson.getValue("id").jsonPrimitive.content) },
            "name" to { assertEquals(inspectedSpot.name, inspectorJson.getValue("name").jsonPrimitive.content) },
            "enabled" to { assertEquals(inspectedSpot.enabled, inspectorJson.getValue("enabled").jsonPrimitive.boolean) },
            "spotType" to { assertEquals(inspectedSpot.spotType.name, inspectorJson.getValue("spotType").jsonPrimitive.content) },
            "edge" to { assertEquals(inspectedSpot.edge.name, inspectorJson.getValue("edge").jsonPrimitive.content) },
            "triggerWay" to { assertEquals(inspectedSpot.triggerWay.name, inspectorJson.getValue("triggerWay").jsonPrimitive.content) },
            "openAnchorMode" to { assertEquals(inspectedSpot.openAnchorMode.name, inspectorJson.getValue("openAnchorMode").jsonPrimitive.content) },
            "landscapeBehavior" to { assertEquals(inspectedSpot.landscapeBehavior!!.name, inspectorJson.getValue("landscapeBehavior").jsonPrimitive.content) },
            "bindingMode" to { assertEquals(inspectedSpot.bindingMode.name, inspectorJson.getValue("bindingMode").jsonPrimitive.content) },
            "boundSubPanelId" to { assertEquals(inspectedSpot.boundSubPanelId, inspectorJson.getValue("boundSubPanelId").jsonPrimitive.content) }
        )
        inspectorAssertions.values.forEach { it() }

        // 2. Behavioral executor coverage: execute add_trigger_spot & update_trigger_spot on a real repository.
        val repo = MinusOneRepository(MemoryPreferences())
        SelfAgentTriggerSpotExecutors.execAddTriggerSpot(
            repo,
            buildJsonObject {
                put("title", "新增右缘")
                put("enabled", true)
                put("spotType", TriggerSpotType.EDGE_BAR.name)
                put("edge", TriggerPosition.RIGHT.name)
                put("touchWidthPercent", 9)
                put("touchHeightPercent", 33)
                put("touchOffsetPercent", 42)
                put("openAnchorMode", ShowSideMode.RIGHT.name)
                put("bindingMode", TriggerSpotBindingMode.MAIN_WITH_OVERRIDE.name)
                put("subPanelId", "sub-add")
            }
        )
        val added = repo.state.value.triggerSpots.last()
        assertEquals("新增右缘", added.name)
        assertTrue(added.enabled)
        assertEquals(TriggerSpotType.EDGE_BAR, added.spotType)
        assertEquals(TriggerPosition.RIGHT, added.edge)
        assertEquals(TriggerWay.SLIDE, added.triggerWay)
        assertEquals(9, added.touchWidthPercent)
        assertEquals(33, added.touchHeightPercent)
        assertEquals(42, added.touchOffsetPercent)
        assertEquals(ShowSideMode.RIGHT, added.openAnchorMode)
        assertEquals(TriggerSpotBindingMode.MAIN_WITH_OVERRIDE, added.bindingMode)
        assertEquals("sub-add", added.boundSubPanelId)

        SelfAgentTriggerSpotExecutors.execUpdateTriggerSpot(
            repo,
            buildJsonObject {
                put("spotId", added.id)
                put("title", "更新底缘")
                put("enabled", false)
                put("edge", TriggerPosition.BOTTOM.name)
                put("touchWidthPercent", 12)
                put("touchHeightPercent", 28)
                put("touchOffsetPercent", 80)
                put("openAnchorMode", ShowSideMode.BOTTOM.name)
                put("landscapeBehavior", LandscapeTriggerBehavior.HIDE.name)
                put("bindingMode", TriggerSpotBindingMode.INDEPENDENT_PANEL.name)
                put("subPanelId", "sub-upd")
            }
        )
        val updated = repo.state.value.triggerSpots.first { it.id == added.id }
        val executorAssertions: Map<String, () -> Unit> = mapOf(
            "name" to { assertEquals("更新底缘", updated.name) },
            "enabled" to { assertFalse(updated.enabled) },
            "spotType" to { assertEquals(TriggerSpotType.EDGE_BAR, updated.spotType) },
            "edge" to { assertEquals(TriggerPosition.BOTTOM, updated.edge) },
            "triggerWay" to { assertEquals(TriggerWay.SLIDE, updated.triggerWay) },
            "touchWidthPercent" to { assertEquals(12, updated.touchWidthPercent) },
            "touchHeightPercent" to { assertEquals(28, updated.touchHeightPercent) },
            "touchOffsetPercent" to { assertEquals(80, updated.touchOffsetPercent) },
            "openAnchorMode" to { assertEquals(ShowSideMode.BOTTOM, updated.openAnchorMode) },
            "landscapeBehavior" to { assertEquals(LandscapeTriggerBehavior.HIDE, updated.landscapeBehavior) },
            "bindingMode" to { assertEquals(TriggerSpotBindingMode.INDEPENDENT_PANEL, updated.bindingMode) },
            "boundSubPanelId" to { assertEquals("sub-upd", updated.boundSubPanelId) }
        )
        executorAssertions.values.forEach { it() }

        // 3. Exact bidirectional partition against TriggerSpotConfig's real SerialDescriptor (zero text regex).
        val coveredFields = inspectorAssertions.keys + executorAssertions.keys
        val excluded = TEST_EXCLUDED_MODEL_FIELDS.getValue("TriggerSpotConfig")
        excluded.forEach { (field, reason) ->
            assertTrue("Stale TriggerSpotConfig exclusion '$field' no longer exists in SerialDescriptor", field in descriptorFields)
            assertTrue("TriggerSpotConfig exclusion '$field' must state non-blank reason", reason.isNotBlank())
        }
        val overlap = coveredFields intersect excluded.keys
        assertTrue("TriggerSpotConfig fields both AI-covered and excluded: $overlap", overlap.isEmpty())
        val uncovered = descriptorFields - coveredFields - excluded.keys
        assertTrue(
            "TriggerSpotConfig fields missing from structured AI inspector/executor contract or exclusions: $uncovered",
            uncovered.isEmpty()
        )
        assertEquals(descriptorFields, coveredFields + excluded.keys)
    }

    @Test
    fun `drift guard 2 every SharedPreferences store in codebase is registered in AppPrefs`() {
        val srcRoot = resolveMainPackageRoot()
        val rawCallRegex = Regex("""\bgetSharedPreferences\s*\(""")
        val rawViolations = mutableListOf<String>()
        val namedStores = linkedSetOf<String>()
        val directCallRegex = Regex("""getSharedPreferences\(\s*"([^"]+)"\s*,""")
        val constRegex = Regex("""\b(?:private\s+)?const\s+val\s+[A-Za-z0-9_]*(?:PREFS?(?:_NAME)?)\s*=\s*"([^"]+)"""")

        srcRoot.walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .forEach { file ->
                val rel = file.relativeTo(srcRoot).invariantSeparatorsPath
                val text = file.readText()
                if (rel != "data/storage/AppPrefs.kt" && rawCallRegex.containsMatchIn(text)) {
                    rawViolations += rel
                }
                directCallRegex.findAll(text).forEach { namedStores += it.groupValues[1] }
                constRegex.findAll(text).forEach { namedStores += it.groupValues[1] }
            }

        assertTrue("Direct getSharedPreferences calls found outside AppPrefs.kt: $rawViolations", rawViolations.isEmpty())
        assertEquals("Duplicate names in AppPrefs.allSpecs", AppPrefs.allSpecs.size, AppPrefs.byName.size)
        assertTrue("Expected >= 20 registered AppPrefs specs", AppPrefs.allSpecs.size >= 20)

        AppPrefs.allSpecs
            .filter { it.policy == AppPrefsPolicy.EXCLUDE_RUNTIME || it.policy == AppPrefsPolicy.SECRET_NEVER_BACKUP }
            .forEach { spec ->
                assertTrue("Excluded/secret store ${spec.name} must state non-blank reason", spec.reason.isNotBlank())
            }

        assertEquals(AppPrefs.backupCompanionSpecs.keys, CompanionBackupRegistry.COMPANION_PREFS_SPECS.keys)
        AppPrefs.allSpecs
            .filter { it.policy == AppPrefsPolicy.SECRET_NEVER_BACKUP || it.policy == AppPrefsPolicy.EXCLUDE_RUNTIME }
            .forEach { spec ->
                assertFalse("Protected/runtime store ${spec.name} leaked into backup specs", spec.name in CompanionBackupRegistry.COMPANION_PREFS_SPECS)
            }

        val registered = AppPrefs.byName.keys
        val unregistered = namedStores.filter { it !in registered }
        assertTrue("Unregistered SharedPreferences found: $unregistered", unregistered.isEmpty())
        assertEquals(
            TEST_CORE_AND_BROWSER_PREFS.keys +
                CompanionBackupRegistry.COMPANION_PREFS_SPECS.keys +
                TEST_EXPLICITLY_EXCLUDED_PREFS.keys,
            registered
        )

        // Security guard: API keys & secrets must always be rejected
        assertThrows(IllegalArgumentException::class.java) {
            CompanionBackupRegistry.validateCompanionPrefs(
                mapOf("gmo_ai_model_pool_v1" to mapOf("api_key_p1" to BackupPreference("string", "sk-secret")))
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            CompanionBackupRegistry.validateCompanionPrefs(
                mapOf("gmo_webdav_sync_v1" to mapOf("password" to BackupPreference("string", "123456")))
            )
        }

        // Round-trip + legacy backward compatibility
        val richPayload = NativeBackupPayload(
            state = GlobalMinusOneState(pages = listOf(PageConfig(id = "p1", name = "首页"))),
            exportSummary = BackupSourceSummary(exportMode = "FULL", includesBrowserData = true, includesProfiles = true),
            companionPreferences = mapOf(
                "gmo_ai_model_pool_v1" to mapOf("pool_config_json" to BackupPreference("string", """{"profiles":[]}""")),
                "gmo_a11y_keepalive_prefs" to mapOf("keep_alive_enabled" to BackupPreference("boolean", "true"))
            ),
            aiSessionsJson = """[{"id":"s1","title":"测试","updatedAtMs":1000,"messages":[]}]"""
        )
        val out = ByteArrayOutputStream()
        NativeBackupCodec.write(out, DecodedNativeBackup(richPayload, emptyMap()))
        val decoded = NativeBackupCodec.read(ByteArrayInputStream(out.toByteArray()))
        assertEquals(richPayload.companionPreferences, decoded.payload.companionPreferences)
        assertEquals(richPayload.aiSessionsJson, decoded.payload.aiSessionsJson)
    }

    @Test
    fun `drift guard 3 settings search index and AI route catalog cover all routes and segments`() {
        val entries = SettingsSearchIndex.entries
        entries.forEach { entry ->
            assertTrue("Entry ${entry.id} has blank title", entry.title.isNotBlank())
            assertTrue("Entry ${entry.id} has empty keywords", entry.keywords.isNotEmpty())
            val resolved = resolveWorkspaceDestination(entry.targetScreen)
            assertNotNull(resolved)
        }
        AppSettingsDictionary.routes.forEach { route ->
            val resolved = resolveWorkspaceDestination(route.route)
            assertNotNull(resolved)
            assertTrue("Route ${route.route} should have >=1 SettingsSearchEntry", entries.any { it.targetScreen == route.route })
        }
        val expectedTriggerScreens = mapOf(
            TriggerSegment.GESTURE to "OPERATION",
            TriggerSegment.BALL to "SB_SETTINGS",
            TriggerSegment.BEHAVIOR to "ADVANCE"
        )
        expectedTriggerScreens.values.forEach { screen ->
            assertTrue(entries.any { it.targetScreen == screen })
        }
        val expectedToolsScreens = mapOf(
            ToolsSegment.SCREEN to "SCREEN_ASSISTANT",
            ToolsSegment.AI_AGENT to "AI_AGENT",
            ToolsSegment.EXTEND to "EXTEND",
            ToolsSegment.BACKUP to "CONFIG"
        )
        expectedToolsScreens.values.forEach { screen ->
            assertTrue(entries.any { it.targetScreen == screen })
        }
        assertFalse(SettingsSearchIndex.search("小窗").isEmpty())
        assertFalse(SettingsSearchIndex.search("子面板背景").isEmpty())
        assertFalse(SettingsSearchIndex.search("自愈保活").isEmpty())
        assertFalse(SettingsSearchIndex.search("ai历史").isEmpty())
    }

    @Test
    fun `legacy state_json_v5 missing newly added triggerSpot fields deserializes cleanly with defaults`() {
        val legacyStateJson = """
            {
              "triggerConfig": {
                "serviceEnabled": true,
                "triggerWay": "SECOND_SLIDE",
                "triggerPosition": "LEFT",
                "touchWidthPercent": 4,
                "touchHeightPercent": 24,
                "touchOffsetPercent": 60
              },
              "triggerSpots": [
                {
                  "id": "legacy-edge-1",
                  "name": "旧版入口",
                  "enabled": true,
                  "spotType": "EDGE_BAR",
                  "edge": "RIGHT",
                  "triggerWay": "SECOND_SLIDE"
                },
                {
                  "id": "legacy-ball-1",
                  "name": "旧版悬浮球",
                  "enabled": true,
                  "spotType": "FLOATING_BALL",
                  "triggerWay": "SUSPENSION_BALL",
                  "ballRadiusDp": 26
                }
              ],
              "pages": [
                {
                  "id": "p-legacy-1",
                  "name": "首页",
                  "layoutType": "GRID",
                  "components": []
                }
              ],
              "currentPageIndex": 0
            }
        """.trimIndent()
        val decoded = ConfigurationCodec.decodeValidatedState(legacyStateJson)
        assertEquals(2, decoded.triggerSpots.size)
        val edge = decoded.triggerSpots.first { it.id == "legacy-edge-1" }
        assertNull(edge.secondSlideTimeoutMs)
        assertNull(edge.ballInteractionMode)
        assertNull(edge.ballPositionLocked)
        assertNull(edge.vibrate)
        assertNull(edge.minimumSwipeDistanceDp)
        val ball = decoded.triggerSpots.first { it.id == "legacy-ball-1" }
        assertEquals(26, ball.ballRadiusDp)
        assertNull(ball.ballInteractionMode)
        assertNull(ball.ballPositionLocked)
    }

    private companion object {
        val TEST_EXCLUDED_MODEL_FIELDS: Map<String, Map<String, String>> = mapOf(
            "ThemeConfig" to mapOf(
                "landscapeGeometryOverride" to "横屏独立几何覆盖对象（由横屏面板边框拖拽与几何编辑管理）"
            ),
            "AppearanceConfig" to emptyMap(),
            "TriggerConfig" to mapOf(
                "tempDisabledUntilMs" to "运行时临时暂停触发截止时间戳",
                "enabled" to "旧版兼容镜像字段，由 serviceEnabled 自动同步",
                "side" to "旧版兼容镜像字段，由 triggerPosition 自动同步",
                "style" to "旧版触发条样式兼容字段",
                "verticalPositionPercent" to "旧版兼容字段，由 touchOffsetPercent 同步",
                "heightDp" to "旧版兼容字段，由 touchHeightPercent 同步",
                "widthDp" to "旧版兼容字段，由 touchWidthPercent 同步",
                "indicatorAlpha" to "旧版兼容字段，由 touchAlpha 同步",
                "indicatorColorHex" to "旧版兼容字段，由 touchColorHex 同步",
                "vibrateOnTrigger" to "旧版兼容字段，由 vibrate 自动同步",
                "blacklistPackages" to "旧版兼容镜像字段，运行时与 UI 均以 AdvancedConfig.blacklistPackages 为唯一真相源",
                "modeProfiles" to "按 triggerWay 自动管理的模式快照表"
            ),
            "SuspensionBallConfig" to emptyMap(),
            "AdvancedConfig" to mapOf(
                "autoStartOnBoot" to "旧版兼容镜像字段，运行时与 UI 均以 TriggerConfig.autoStartOnBoot 为唯一真相源",
                "notificationPreferences" to "通知监听细粒度应用白名单与提示规则由扩展设置页管理",
                "scenarioModes" to "通过专用工具 manage_scenario_rules 增改删与查询",
                "screenAssistantConfig" to "通过专用分区 screen_assistant 读取与修改",
                "customSpotlightPrefixes" to "Spotlight 自定义搜索前缀由扩展设置页管理",
                "privacyPolicyAcceptedVersion" to "仅由用户阅读隐私政策弹窗并点击同意后记录，禁止 AI 代为确认",
                "privacyPolicyAcceptedAtMs" to "仅由用户阅读隐私政策弹窗并点击同意后记录时间戳，禁止 AI 代为确认"
            ),
            "ScreenAssistantConfig" to mapOf(
                "breenoAutoFallbackToBuiltin" to "旧版兼容反序列化槽位；系统小布识屏与内置识屏保持严格独立，不再向 AI 目录暴露空壳开关",
                "llmBaseUrl" to "旧版翻译接口镜像字段，现由共享模型池 AiModelPoolStore 统一管理",
                "llmModel" to "旧版翻译模型镜像字段，现由共享模型池 AiModelPoolStore 统一管理",
                "visionLlmBaseUrl" to "旧版视觉接口镜像字段，现由共享模型池 AiModelPoolStore 统一管理",
                "visionLlmModel" to "旧版视觉模型镜像字段，现由共享模型池 AiModelPoolStore 统一管理",
                "fabXFraction" to "悬浮识屏按钮屏幕拖拽瞬态坐标",
                "fabYFraction" to "悬浮识屏按钮屏幕拖拽瞬态坐标"
            ),
            "SubPanelConfig" to emptyMap(),
            "TriggerSpotConfig" to mapOf(
                "sidePullHorizontalOffsetDp" to "侧边下滑内缩微调在呼出口编辑器与实屏拖拽层调节",
                "touchVisible" to "单呼出口触发条可见性在呼出口编辑器中调节",
                "touchAlpha" to "单呼出口触发条透明度在呼出口编辑器中调节",
                "touchColorHex" to "单呼出口触发条高亮色在呼出口编辑器中调节",
                "vibrate" to "单呼出口触感开关在呼出口编辑器中调节（null 跟随全局）",
                "useSystemVibrate" to "单呼出口系统触感开关在呼出口编辑器中调节（null 跟随全局）",
                "minimumSwipeDistanceDp" to "单呼出口最小滑动距离在呼出口编辑器中调节（null 跟随全局）",
                "secondSlideTimeoutMs" to "单呼出口二次滑出时间窗在呼出口编辑器中调节（null 跟随全局）",
                "singleTapAction" to "单呼出口手势映射在呼出口编辑器中调节",
                "doubleTapAction" to "单呼出口手势映射在呼出口编辑器中调节",
                "longPressAction" to "单呼出口手势映射在呼出口编辑器中调节",
                "swipeUpAction" to "单呼出口手势映射在呼出口编辑器中调节",
                "swipeDownAction" to "单呼出口手势映射在呼出口编辑器中调节",
                "swipeLeftAction" to "单呼出口手势映射在呼出口编辑器中调节",
                "swipeRightAction" to "单呼出口手势映射在呼出口编辑器中调节",
                "ballRadiusDp" to "单悬浮球呼出口半径在呼出口编辑器中调节",
                "ballAlpha" to "单悬浮球呼出口透明度在呼出口编辑器中调节",
                "ballPosXPercent" to "单悬浮球呼出口坐标由实屏拖拽定位层调节",
                "ballPosYPercent" to "单悬浮球呼出口坐标由实屏拖拽定位层调节",
                "ballAutoSnap" to "单悬浮球呼出口贴边吸附在呼出口编辑器中调节",
                "ballBreatheMode" to "单悬浮球呼出口呼吸动效在呼出口编辑器中调节",
                "ballInteractionMode" to "单悬浮球呼出口交互模式在呼出口编辑器中调节（null 跟随全局）",
                "ballPositionLocked" to "单悬浮球呼出口位置锁定在呼出口编辑器中调节（null 跟随全局）",
                "initialPageId" to "独立面板默认起始页由独立面板管理页配置",
                "geometryOverride" to "单呼出口竖屏独立面板尺寸由面板边框拖拽层管理",
                "landscapeGeometryOverride" to "单呼出口横屏独立面板尺寸由横屏面板边框拖拽层管理"
            ),
            "PageConfig" to mapOf(
                "bgImageUri" to "系统 SAF 图片选择器授权 URI，仅UI选择不直接文本覆盖",
                "bgImageAlpha" to "随 PageConfig.bgImageUri 关联的页面壁纸透明度在外观页调节",
                "gridItemSizeDp" to "旧版图标尺寸字段，已由 gridIconSizeDp 统一替代"
            ),
            "ComponentItem" to mapOf(
                "paddingTopDp" to "高级细粒度内边距保留在卡片属性高级折叠区调节",
                "paddingBottomDp" to "高级细粒度内边距保留在卡片属性高级折叠区调节",
                "paddingLeftDp" to "高级细粒度内边距保留在卡片属性高级折叠区调节",
                "paddingRightDp" to "高级细粒度内边距保留在卡片属性高级折叠区调节",
                "marginTopDp" to "高级细粒度外边距保留在卡片属性高级折叠区调节",
                "marginBottomDp" to "高级细粒度外边距保留在卡片属性高级折叠区调节",
                "marginLeftDp" to "高级细粒度外边距保留在卡片属性高级折叠区调节",
                "marginRightDp" to "高级细粒度外边距保留在卡片属性高级折叠区调节",
                "markdownUri" to "SAF 授权文档 URI 需通过系统文件选择器授予权限",
                "markdownFileTemplate" to "Markdown 便签按日归档路径模板在卡片属性面板配置",
                "markdownEntryTemplate" to "Markdown 便签条目模板在卡片属性面板配置",
                "iconName" to "预设图标向量标识在图标选择器中选定",
                "iconUri" to "自定义图标 SAF 图片 URI 需由系统图片选择器授予权限",
                "colorHex" to "旧版卡片颜色字段，统一使用 bgColorHex/textColorHex",
                "imageUri" to "相框/图片卡片 SAF URI 需由系统选择器授予权限",
                "photoCubeUris" to "立体照片魔方多图 SAF URI 列表由相册选择器管理",
                "photoCubeIntervalSeconds" to "照片魔方轮播秒数在卡片属性面板调节",
                "containerPopupWidthDp" to "容器弹窗宽高由容器弹窗直接拖拽缩放自动记忆",
                "containerPopupHeightDp" to "容器弹窗宽高由容器弹窗直接拖拽缩放自动记忆",
                "containerIconSizeDp" to "旧版容器图标字段，统一使用 containerItemSizeDp"
            )
        )

        val TEST_CORE_AND_BROWSER_PREFS: Map<String, String> = mapOf(
            "global_minus_one_prefs" to "主状态 state_json_v5，已由 NativeBackupPayload.state 完整备份",
            "independent_browser" to "内置浏览器书签与历史，已由 NativeBackupPayload.browserLibrary 备份",
            AppPrefs.BROWSER_SETTINGS.name to "内置浏览器设置，已由 NativeBackupPayload.browserSettings 备份",
            CompanionBackupRegistry.AI_SESSIONS_PREFS_NAME to "AI 历史对话记录，已由 NativeBackupPayload.aiSessionsJson 单独可选备份"
        )

        val TEST_EXPLICITLY_EXCLUDED_PREFS: Map<String, String> = mapOf(
            "screen_assistant_secrets" to "AndroidKeyStore 加密的识别与翻译 API 密钥，严禁随备份导出",
            "gmo_webdav_sync_v1" to "WebDAV 服务器凭据与端到端加密口令，禁止随备份导出",
            "native_backup_identity" to "本机安装唯一标识，仅用于同机小部件恢复绑定校验",
            "private_web_profiles" to "临时无痕浏览器隔离状态，退出即毁不备份",
            "activity_statistics" to "本机前台活动时长统计，属于本机运行遥测",
            "gmo_ai_usage_stats_v1" to "本机 AI Token 与费用消耗统计流水",
            "gmo_kbd_launcher_recency" to "本机快捷启动键盘历史点击频次缓存",
            "gmo_translate_disclosure_v1" to "外部翻译服务首次授权提示确认标记",
            "gmo_widget_auth_guard" to "本机桌面小部件 Host 绑定权限守护标识",
            "embedded_app_backend" to "本机当前选用的 Root/Shizuku 小窗后端状态",
            "radio_control" to "网络电台播放器运行时频道与状态缓存",
            "scenario_pending_restore" to "情景模式切出应用后待恢复音量/亮度的瞬态记录",
            "edit_tools" to "编辑模式工具条展开/折叠瞬态界面状态",
            "gmo_app_update_v1" to "在线检查更新频道、可选代理前缀与本机最近检测缓存",
            "gmo_google_drive_sync_v1" to "Google Drive OAuth2 令牌与端到端加密口令，禁止随备份导出",
            "gmo_github_sync_v1" to "GitHub OAuth/PAT 令牌与端到端加密口令，禁止随备份导出"
        )
    }
}

