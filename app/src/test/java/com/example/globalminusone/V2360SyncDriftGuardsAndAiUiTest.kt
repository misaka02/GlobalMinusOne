package com.example.globalminusone

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.example.globalminusone.data.AdvancedConfig
import com.example.globalminusone.data.AppearanceConfig
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.ScreenAssistantConfig
import com.example.globalminusone.data.SuspensionBallConfig
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.agent.AgentSessionSummary
import com.example.globalminusone.data.agent.AgentToolRegistry
import com.example.globalminusone.data.agent.AppSettingsDictionary
import com.example.globalminusone.data.agent.filterAndGroupAgentSessions
import com.example.globalminusone.data.agent.formatNoticeCollapsedSummary
import com.example.globalminusone.data.agent.shouldAutoScrollOnSessionOpen
import com.example.globalminusone.data.backup.BackupImportSelection
import com.example.globalminusone.data.backup.BackupPreference
import com.example.globalminusone.data.backup.BackupSourceSummary
import com.example.globalminusone.data.backup.CompanionBackupRegistry
import com.example.globalminusone.data.backup.DecodedNativeBackup
import com.example.globalminusone.data.backup.INDEPENDENT_BROWSER_PREFS_NAME
import com.example.globalminusone.data.backup.NativeBackupCodec
import com.example.globalminusone.data.backup.NativeBackupPayload
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.storage.AppPrefs
import com.example.globalminusone.data.storage.AppPrefsPolicy
import com.example.globalminusone.data.operations.SubPanelKind
import com.example.globalminusone.data.policy.PinyinIndexProvider
import com.example.globalminusone.data.policy.QuickSearchResultKind
import com.example.globalminusone.data.policy.collectUnifiedSearchSources
import com.example.globalminusone.data.policy.indexUnifiedSources
import com.example.globalminusone.data.policy.matchUnifiedExtras
import com.example.globalminusone.system.agent.SelfAgentLayoutInspector
import com.example.globalminusone.system.agent.SelfAgentMutationExecutors
import com.example.globalminusone.system.agent.SelfAgentSettingsCatalog
import com.example.globalminusone.system.agent.SelfAgentWriteTools
import com.example.globalminusone.system.agent.execAgentProfileAction
import com.example.globalminusone.ui.settings.SettingsSearchIndex
import com.example.globalminusone.ui.settings.ToolsSegment
import com.example.globalminusone.ui.settings.TriggerSegment
import com.example.globalminusone.ui.settings.resolveWorkspaceDestination
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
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
import java.nio.file.Files

class V2360SyncDriftGuardsAndAiUiTest {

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

        val srcRoot = resolveMainJavaRoot()
        val liveToolsTsv = checkNotNull(
            AgentToolRegistry::class.java.getResourceAsStream("/gmo_catalog/catalog.tsv")
        ).bufferedReader(Charsets.UTF_8).use { it.readText() }.split('\u001C')[3]
        val liveAgentSources = listOf(
            "system/agent/SelfAgentMutationExecutors.kt",
            "system/agent/SelfAgentLayoutInspector.kt",
            "system/agent/SelfAgentSettingsCatalog.kt",
            "data/agent/AgentToolRegistry.kt"
        ).joinToString("\n") { File(srcRoot, it).readText() } + "\n" + liveToolsTsv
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

    @Test
    fun `drift guard 2 every SharedPreferences store in codebase is registered in AppPrefs`() {
        val srcRoot = resolveMainJavaRoot()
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
    fun `ai ui helpers handle auto-scroll on open collapsed logs and session search grouping`() {
        assertFalse(shouldAutoScrollOnSessionOpen("s1", null, 0))
        assertTrue(shouldAutoScrollOnSessionOpen("s1", null, 5))
        assertFalse(shouldAutoScrollOnSessionOpen("s1", "s1", 5))
        assertTrue(shouldAutoScrollOnSessionOpen("s2", "s1", 3))

        val collapsed = formatNoticeCollapsedSummary("已执行：\n已更新第 1 页排版\n已修改卡片「A」")
        assertTrue(collapsed.contains("已执行") && collapsed.contains("2 项详情"))

        val now = 1_765_000_000_000L
        val sessions = listOf(
            AgentSessionSummary("s_today", "布局整理", now - 60_000L, 4, "已调为 4 列", "4列网格 居中"),
            AgentSessionSummary("s_week", "卡片生成", now - 3L * 86_400_000L, 6, "JSON倒计时卡片", "倒计时 JSON"),
            AgentSessionSummary("s_old", "主题配色", now - 15L * 86_400_000L, 2, "深色毛玻璃", "毛玻璃 配色")
        )
        val allGrouped = filterAndGroupAgentSessions(sessions, "", now)
        assertEquals(listOf("今天", "近 7 天", "更早"), allGrouped.map { it.first })

        val filtered = filterAndGroupAgentSessions(sessions, "倒计时", now)
        assertEquals(1, filtered.size)
        assertEquals("近 7 天", filtered.first().first)
        assertEquals("s_week", filtered.first().second.single().id)
    }

    @Test
    fun `ai full coverage supports appearance subpanel props profile delete and cross-panel search`() {
        val dir = Files.createTempDirectory("gmo-v2360-test-").toFile()
        try {
            val ctx = LocalTestContext(dir)
            val repo = MinusOneRepository(ctx.getSharedPreferences("global_minus_one_prefs", Context.MODE_PRIVATE))

            // appearance patch
            val msg = SelfAgentMutationExecutors.applySettingsMutation(
                ctx, repo,
                buildJsonObject {
                    put("section", "appearance")
                    put("patch", buildJsonObject { put("useDynamicColor", true); put("accentColorHex", "#1E88E5") })
                }
            )
            assertTrue(msg.contains("appearance"))
            assertTrue(repo.state.value.appearanceConfig.useDynamicColor)
            assertEquals("#FF1E88E5", repo.state.value.appearanceConfig.accentColorHex)

            // subpanel add + full update + catalog inspection
            val addSp = SelfAgentMutationExecutors.applyLayoutMutation(
                repo,
                buildJsonObject { put("operation", "add_sub_panel"); put("title", "测试浏览器子面板"); put("kind", "BROWSER") }
            )
            val spId = Regex("ID=([^,)]+)").find(addSp)!!.groupValues[1]
            SelfAgentMutationExecutors.applyLayoutMutation(
                repo,
                buildJsonObject {
                    put("operation", "update_sub_panel")
                    put("subPanelId", spId)
                    put("isDarkMode", true)
                    put("panelBgColorHex", "#FF101820")
                    put("panelBgAlphaPercent", 88)
                    put("panelWidthPercent", 82)
                    put("kind", SubPanelKind.FILE_MANAGER.name)
                }
            )
            val updatedSp = repo.state.value.subPanels.first { it.id == spId }
            assertEquals(SubPanelKind.FILE_MANAGER, updatedSp.kind)
            assertTrue(updatedSp.isDarkMode)
            assertEquals(88, updatedSp.panelBgAlphaPercent)
            assertEquals(82, updatedSp.panelWidthPercent)

            val spCatalogJson = SelfAgentSettingsCatalog.inspectAllSettings(
                ctx, repo, buildJsonObject { put("section", "sub_panels") }
            )
            assertTrue(spCatalogJson.contains("#FF101820"))
            assertTrue(spCatalogJson.contains("\"panelWidthPercent\":82"))

            // profile save + delete (active profile protected; non-active deletable)
            execAgentProfileAction(repo, buildJsonObject { put("operation", "save"); put("name", "临时方案X") })
            execAgentProfileAction(repo, buildJsonObject { put("operation", "save"); put("name", "主用方案A") })
            val activeId = repo.state.value.activeProfileId
            val activeStageDel = SelfAgentWriteTools.stageWriteAction(
                ctx, repo, AgentToolRegistry.TOOL_APPLY_PROFILE,
                buildJsonObject { put("operation", "delete"); put("profileId", activeId) }
            )
            assertNull(activeStageDel.pendingAction)
            val pId = repo.state.value.profiles.first { it.name == "临时方案X" && it.id != activeId }.id
            val stageDel = SelfAgentWriteTools.stageWriteAction(
                ctx, repo, AgentToolRegistry.TOOL_APPLY_PROFILE,
                buildJsonObject { put("operation", "delete"); put("profileId", pId) }
            )
            assertNotNull(stageDel.pendingAction)
            execAgentProfileAction(
                repo, buildJsonObject { put("operation", "delete"); put("profileId", pId) }
            )
            assertFalse(repo.state.value.profiles.any { it.id == pId })

            // cross-panel keyword search
            repo.addComponentToPage(
                0,
                ComponentItem(id = "c_kw", type = ComponentType.NOTE_CARD, title = "项目待办备忘", subtitle = "重要事项")
            )
            val inspectJson = SelfAgentLayoutInspector.inspectPanelStructure(
                ctx, repo, buildJsonObject { put("query", "项目待办") }
            )
            val pagesArr = kotlinx.serialization.json.Json.parseToJsonElement(inspectJson).jsonObject["pages"] as JsonArray
            assertEquals(1, pagesArr.size)
            assertTrue(inspectJson.contains("c_kw"))

            // Unified quick search STASH + PAGE
            val state = repo.state.value
            val sources = collectUnifiedSearchSources(state, listOf("st1" to "验证码 952700"))
            assertTrue(sources.any { it.kind == QuickSearchResultKind.STASH && it.payload.contains("952700") })
            assertTrue(sources.any { it.kind == QuickSearchResultKind.PAGE && it.title == "测试浏览器子面板" })
            val idx = indexUnifiedSources(sources, PinyinIndexProvider())
            val stashHits = matchUnifiedExtras(idx, "952700")
            assertEquals(QuickSearchResultKind.STASH, stashHits.first().kind)
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun resolveMainJavaRoot(): File {
        val candidates = listOf(
            File("src/main/java/com/example/globalminusone"),
            File("app/src/main/java/com/example/globalminusone")
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Cannot locate app/src/main/java/com/example/globalminusone from ${File(".").absolutePath}")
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
                "modeProfiles" to "按 triggerWay 自动管理的模式快照表"
            ),
            "SuspensionBallConfig" to emptyMap(),
            "AdvancedConfig" to mapOf(
                "notificationPreferences" to "通知监听细粒度应用白名单与提示规则由扩展设置页管理",
                "scenarioModes" to "通过专用工具 manage_scenario_rules 增改删与查询",
                "screenAssistantConfig" to "通过专用分区 screen_assistant 读取与修改",
                "customSpotlightPrefixes" to "Spotlight 自定义搜索前缀由扩展设置页管理"
            ),
            "ScreenAssistantConfig" to mapOf(
                "llmBaseUrl" to "旧版翻译接口镜像字段，现由共享模型池 AiModelPoolStore 统一管理",
                "llmModel" to "旧版翻译模型镜像字段，现由共享模型池 AiModelPoolStore 统一管理",
                "visionLlmBaseUrl" to "旧版视觉接口镜像字段，现由共享模型池 AiModelPoolStore 统一管理",
                "visionLlmModel" to "旧版视觉模型镜像字段，现由共享模型池 AiModelPoolStore 统一管理",
                "fabXFraction" to "悬浮识屏按钮屏幕拖拽瞬态坐标",
                "fabYFraction" to "悬浮识屏按钮屏幕拖拽瞬态坐标"
            ),
            "SubPanelConfig" to emptyMap(),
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
            INDEPENDENT_BROWSER_PREFS_NAME to "内置浏览器设置，已由 NativeBackupPayload.browserSettings 备份",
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

private class LocalTestContext(private val root: File) : ContextWrapper(null) {
    private val prefs = LinkedHashMap<String, SharedPreferences>()
    override fun getApplicationContext(): Context = this
    override fun getFilesDir(): File = File(root, "files").apply { mkdirs() }
    override fun getCacheDir(): File = File(root, "cache").apply { mkdirs() }
    override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
        prefs.getOrPut(name ?: "default") { LocalMemoryPrefs() }
}

private class LocalMemoryPrefs : SharedPreferences {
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
