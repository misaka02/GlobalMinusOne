package com.example.globalminusone.system.agent

import android.content.Context
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.agent.AppSettingsDictionary
import com.example.globalminusone.data.ai.AiUsageSlot
import com.example.globalminusone.data.backup.WebDavSyncCredentialsStore
import com.example.globalminusone.data.policy.EndpointUrlPolicy
import com.example.globalminusone.data.storage.AppPrefs
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.diagnostics.AgentLogRedactor
import com.example.globalminusone.system.accessibility.AccessibilityKeepAliveStore
import com.example.globalminusone.system.ai.AiModelPoolStore
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.util.Locale

private val catalogJson = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = true }
private const val MAX_CUSTOM_CARD_SOURCE_CHARS = 8192

private val SECTION_READERS: Map<String, Pair<String, (Context, GlobalMinusOneState, String) -> JsonElement>> = mapOf(
    "theme" to ("theme" to { _, s, _ -> buildThemeObject(s) }),
    "appearance" to ("appearance" to { _, s, _ ->
        encodeSectionFromSerializer("appearance", s.appearanceConfig, com.example.globalminusone.data.AppearanceConfig.serializer())
    }),
    "trigger" to ("trigger" to { _, s, _ -> buildTriggerObject(s) }),
    "ball" to ("ball" to { _, s, _ ->
        encodeSectionFromSerializer("ball", s.suspensionBallConfig, com.example.globalminusone.data.SuspensionBallConfig.serializer())
    }),
    "advanced" to ("advanced" to { ctx, s, _ -> buildAdvancedObject(ctx, s) }),
    "screen_assistant" to ("screenAssistant" to { ctx, s, _ -> buildScreenAssistantObject(ctx, s) }),
    "scenarios" to ("scenarios" to { _, s, _ -> buildScenariosArray(s) }),
    "profiles" to ("profiles" to { _, s, _ -> buildProfilesArray(s) }),
    "sub_panels" to ("subPanels" to { _, s, _ -> buildSubPanelsArray(s) }),
    "webdav" to ("webdav" to { ctx, _, _ -> buildWebDavObject(ctx) }),
    "browser" to ("browser" to { ctx, _, _ -> buildBrowserObject(ctx) }),
    "custom_cards" to ("customCards" to { ctx, s, id -> buildCustomCardsJson(ctx, s, id) })
)

/** Provides full non-secret configuration inspection and live catalog lookups for Self-Agent. */
internal object SelfAgentSettingsCatalog {
    fun inspectAllSettings(context: Context, repository: MinusOneRepository, args: JsonObject): String {
        val section = args["section"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase(Locale.ROOT).orEmpty().ifBlank { "all" }
        val targetId = args["targetId"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val state = repository.state.value
        if (section != "all" && section !in SECTION_READERS) {
            return buildJsonObject {
                put("error", "不支持的 section：$section，可选 all/${SECTION_READERS.keys.joinToString("/")}")
            }.toString()
        }
        return buildJsonObject {
            put("section", section)
            if (section == "all") {
                SECTION_READERS.values.forEach { (field, builder) -> put(field, builder(context, state, targetId)) }
            } else {
                val (field, builder) = SECTION_READERS.getValue(section)
                put(field, builder(context, state, targetId))
            }
        }.toString()
    }

    fun lookupAppCatalog(args: JsonObject): String {
        val topic = args["topic"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase(Locale.ROOT).orEmpty().ifBlank { "component_types" }
        val query = args["query"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val builder = CATALOG_TOPIC_HANDLERS[topic] ?: return buildJsonObject {
            put("error", "不支持的 topic：$topic，可选 ${CATALOG_TOPIC_HANDLERS.keys.joinToString("/")}")
        }.toString()
        return builder(query)
    }
}

private val CATALOG_TOPIC_HANDLERS: Map<String, (String) -> String> = mapOf(
    "component_types" to { query ->
        val q = query.lowercase(Locale.ROOT)
        val matched = ComponentType.entries.filter {
            q.isEmpty() || it.name.lowercase(Locale.ROOT).contains(q) ||
                it.label.lowercase(Locale.ROOT).contains(q) || it.category.label.lowercase(Locale.ROOT).contains(q)
        }
        buildJsonObject {
            put("count", matched.size)
            put("items", buildJsonArray {
                matched.forEach { t ->
                    add(buildJsonObject {
                        put("name", t.name); put("cnum", t.cnum); put("label", t.label)
                        put("category", t.category.label); put("defaultW", t.defaultW); put("defaultH", t.defaultH)
                        put("popoutCapable", t in com.example.globalminusone.data.policy.POPOUT_CAPABLE_CARD_TYPES)
                    })
                }
            })
        }.toString()
    },
    "gesture_actions" to { query ->
        val q = query.lowercase(Locale.ROOT)
        val matched = GestureAction.entries.filter {
            q.isEmpty() || it.name.lowercase(Locale.ROOT).contains(q) || it.label.lowercase(Locale.ROOT).contains(q)
        }
        buildJsonObject {
            put("items", buildJsonArray { matched.forEach { g -> add(buildJsonObject { put("name", g.name); put("label", g.label) }) } })
        }.toString()
    },
    "settings_dictionary" to { query ->
        val q = query.lowercase(Locale.ROOT)
        val matched = AppSettingsDictionary.entries.filter {
            q.isEmpty() || it.section.contains(q) || it.key.lowercase(Locale.ROOT).contains(q) ||
                it.title.contains(query) || it.description.contains(query)
        }
        buildJsonObject {
            put("count", matched.size)
            put("items", buildJsonArray {
                matched.forEach { e ->
                    add(buildJsonObject {
                        put("section", e.section); put("key", e.key); put("title", e.title)
                        put("description", e.description); put("type", e.valueType); put("range", e.rangeOrOptions)
                        if (e.kind == 'R') put("readOnly", true)
                        if (e.permissionRequired.isNotBlank()) put("permission", e.permissionRequired)
                    })
                }
            })
        }.toString()
    },
    "settings_routes" to { query ->
        val q = query.lowercase(Locale.ROOT)
        val matched = AppSettingsDictionary.routes.filter {
            q.isEmpty() || it.route.lowercase(Locale.ROOT).contains(q) || it.tab.contains(query) || it.description.contains(query)
        }
        buildJsonObject {
            put("items", buildJsonArray {
                matched.forEach { r ->
                    add(buildJsonObject { put("route", r.route); put("tab", r.tab); put("description", r.description) })
                }
            })
        }.toString()
    },
    "custom_card_sdk" to { _ ->
        val sdk = AppSettingsDictionary.buildSdkSummaryMap()
        buildJsonObject {
            put("expressions", sdk["expressions"].toString())
            put("webApi", sdk["webApi"].toString())
            put("permissions", (sdk["permissions"] as? List<*>).orEmpty().joinToString(" | "))
            put("nodes", (sdk["nodes"] as? List<*>).orEmpty().joinToString(", "))
            put("actions", (sdk["actions"] as? List<*>).orEmpty().joinToString(" | "))
        }.toString()
    }
)

private fun <T> encodeSectionFromSerializer(
    section: String,
    value: T,
    serializer: KSerializer<T>,
    omitKeys: Set<String> = emptySet(),
    extra: JsonObjectBuilder.() -> Unit = {}
): JsonObject {
    val entries = AppSettingsDictionary.entriesForSection(section)
    val allowedKeys = entries.mapTo(LinkedHashSet()) { it.key }
    val colorKeys = entries.filter { it.kind == 'C' || it.kind == 'O' }.mapTo(HashSet()) { it.key }
    val rawObj = catalogJson.parseToJsonElement(catalogJson.encodeToString(serializer, value)).jsonObject
    return buildJsonObject {
        rawObj.forEach { (k, v) ->
            if (k !in allowedKeys || k in omitKeys) return@forEach
            if (k in colorKeys) {
                val lv = (v as? JsonPrimitive)?.longOrNull
                put(k, if (v is JsonNull || lv == null) "" else hexColor(lv))
            } else {
                put(k, v)
            }
        }
        extra()
    }
}

private fun buildThemeObject(state: GlobalMinusOneState) = encodeSectionFromSerializer(
    section = "theme",
    value = state.themeConfig,
    serializer = com.example.globalminusone.data.ThemeConfig.serializer(),
    omitKeys = setOf("bgImageUri")
) {
    put("hasBgImage", state.themeConfig.bgImageUri.isNotBlank())
}

private fun buildTriggerObject(state: GlobalMinusOneState) = encodeSectionFromSerializer(
    section = "trigger",
    value = state.triggerConfig,
    serializer = com.example.globalminusone.data.TriggerConfig.serializer()
) {
    put("modeProfilesCount", state.triggerConfig.modeProfiles.size)
}

private fun buildAdvancedObject(context: Context, state: GlobalMinusOneState) = encodeSectionFromSerializer(
    section = "advanced",
    value = state.advancedConfig,
    serializer = com.example.globalminusone.data.AdvancedConfig.serializer()
) {
    put("blacklistCount", state.advancedConfig.blacklistPackages.size)
    put("scenarioRulesCount", state.advancedConfig.scenarioModes.size)
    put("customSpotlightPrefixCount", state.advancedConfig.customSpotlightPrefixes.size)
    put("accessibilityKeepAliveEnabled", AccessibilityKeepAliveStore.isEnabled(context))
}

private fun buildScreenAssistantObject(context: Context, state: GlobalMinusOneState): JsonObject {
    val sa = state.advancedConfig.screenAssistantConfig
    return encodeSectionFromSerializer(
        section = "screen_assistant",
        value = sa,
        serializer = com.example.globalminusone.data.ScreenAssistantConfig.serializer()
    ) {
        val pool = AiModelPoolStore.ensureLoaded(context, sa)
        put("modelPoolProfiles", buildJsonArray {
            pool.profiles.forEach { p ->
                add(buildJsonObject {
                    put("id", p.id); put("name", p.name); put("baseUrl", p.baseUrl)
                    put("selectedModel", p.selectedModel); put("supportsVision", p.supportsVision); put("supportsTools", p.supportsTools)
                })
            }
        })
        AiUsageSlot.entries.forEach { slot ->
            val target = com.example.globalminusone.data.ai.AiModelPoolPolicy.resolveActiveTarget(pool, slot)
            if (target != null) put("active_${slot.name}", "${target.model} @ ${target.profile.name}")
        }
    }
}

private fun buildScenariosArray(state: GlobalMinusOneState) = buildJsonArray {
    val pageTitleById = state.pages.associate { it.id to it.name }
    state.advancedConfig.scenarioModes.forEach { item ->
        add(buildJsonObject {
            put("packageName", item.packageName); put("appLabel", item.appLabel)
            put("systemCondition", item.systemCondition.name); put("targetPageId", item.targetPageId)
            put("targetPageName", pageTitleById[item.targetPageId].orEmpty())
            put("volumePercent", item.volumePercent); put("brightnessPercent", item.brightnessPercent)
            put("enabled", item.enabled); put("triggerProtection", item.triggerProtection.name)
        })
    }
}

private fun buildProfilesArray(state: GlobalMinusOneState) = buildJsonArray {
    state.profiles.forEach { p ->
        add(buildJsonObject {
            put("id", p.id); put("name", p.name); put("author", p.author)
            put("description", p.description); put("updatedAt", p.updatedAt)
            put("isActive", p.id == state.activeProfileId)
        })
    }
}

private fun buildSubPanelsArray(state: GlobalMinusOneState) = buildJsonArray {
    state.subPanels.forEach { sp ->
        add(buildJsonObject {
            put("id", sp.id); put("name", sp.name); put("kind", sp.kind.name)
            put("inheritGeometry", sp.inheritGeometry)
            put("panelWidthPercent", sp.panelWidthPercent); put("panelHeightPercent", sp.panelHeightPercent)
            put("panelHorizontalOffsetPercent", sp.panelHorizontalOffsetPercent)
            put("panelVerticalPositionPercent", sp.panelVerticalPositionPercent)
            put("edgeMarginPercent", sp.edgeMarginPercent)
            put("inheritAppearance", sp.inheritAppearance); put("isDarkMode", sp.isDarkMode)
            put("panelBgColorHex", hexColor(sp.panelBgColorHex))
            put("panelBgAlphaPercent", sp.panelBgAlphaPercent)
            put("cardCornerRadiusDp", sp.cardCornerRadiusDp)
            put("pageCount", state.pages.count { it.subPanelId == sp.id })
        })
    }
}

private fun buildWebDavObject(context: Context) = buildJsonObject {
    val cfg = runCatchingCancellable { WebDavSyncCredentialsStore.load(context) }.getOrNull()
    put("serverUrl", AgentLogRedactor.redact(EndpointUrlPolicy.formatForSafeDisplay(cfg?.serverUrl.orEmpty()), 120))
    put("remotePath", cfg?.remotePath.orEmpty())
    put("autoSyncWifiEnabled", cfg?.autoSyncWifiEnabled ?: false)
    put("historyRetentionCount", cfg?.historyRetentionCount ?: 0)
    put("lastSyncSummary", cfg?.lastSyncSummary.orEmpty())
    put("pendingAutoSync", WebDavSyncCredentialsStore.isPendingAutoSync(context))
}

private fun buildBrowserObject(context: Context) = buildJsonObject {
    val prefs = AppPrefs.open(context, AppPrefs.BROWSER_SETTINGS)
    val lib = AppPrefs.open(context, AppPrefs.BROWSER_LIBRARY)
    put("searchEngine", prefs.getString("search_engine", "BAIDU").orEmpty())
    put("nightMode", prefs.getBoolean("night_mode", false))
    put("adBlock", prefs.getBoolean("ad_block", true))
    put("bottomAddressBar", prefs.getBoolean("bottom_bar", false))
    put("noImageMode", prefs.getBoolean("no_image", false))
    put("readerFontSp", prefs.getInt("reader_font_sp", 17))
    put("hasBookmarksData", !lib.getString("bookmarks", "").isNullOrBlank())
    put("hasHistoryData", !lib.getString("history", "").isNullOrBlank())
}

private fun buildCustomCardsJson(context: Context, state: GlobalMinusOneState, targetId: String) = buildJsonArray {
    val store = CustomCardPackageStore.forAppFilesDir(context.filesDir)
    val list = store.listInstalled().filter { targetId.isBlank() || it.manifest.id == targetId }
    val propsByCard = findCardPropsByCustomId(state)
    list.forEach { rec ->
        add(buildJsonObject {
            put("id", rec.manifest.id); put("name", rec.manifest.name)
            put("version", rec.manifest.version); put("runtime", rec.manifest.runtime.name)
            put("enabled", rec.meta.enabled); put("lastError", rec.meta.lastError)
            put("permissions", rec.manifest.permissions.joinToString(","))
            put("allowedDomains", rec.manifest.allowedDomains.joinToString(","))
            if (targetId.isNotBlank()) putCustomCardDetails(store, rec, propsByCard[rec.manifest.id].orEmpty())
        })
    }
}

private fun JsonObjectBuilder.putCustomCardDetails(
    store: CustomCardPackageStore,
    rec: com.example.globalminusone.data.customcard.CustomCardInstallRecord,
    rawPropsJson: String
) {
    val secretKeys = rec.manifest.propsSchema.filter { it.secret }.map { it.key }.toSet()
    val parsedProps = runCatchingCancellable { catalogJson.parseToJsonElement(rawPropsJson).jsonObject }.getOrNull()
    put("props", buildJsonObject {
        rec.manifest.propsSchema.forEach { f ->
            val raw = parsedProps?.get(f.key)?.jsonPrimitive?.contentOrNull ?: f.defaultValue
            put(f.key, if (f.key in secretKeys) (if (raw.isNotBlank()) "[已配置]" else "[未配置]") else raw)
        }
    })
    val storage = store.readStorage(rec.manifest.id)
    put("storage", buildJsonObject {
        storage.entries.take(30).forEach { (k, v) -> put(k, AgentLogRedactor.redact(v, 240)) }
    })
    val redactedSource = AgentLogRedactor.redact(
        store.readEntrySource(rec.manifest.id, MAX_CUSTOM_CARD_SOURCE_CHARS),
        MAX_CUSTOM_CARD_SOURCE_CHARS
    )
    put("entrySource", redactedSource)
}

private fun findCardPropsByCustomId(state: GlobalMinusOneState): Map<String, String> {
    val out = linkedMapOf<String, String>()
    state.pages.forEach { p ->
        p.components.forEach { c ->
            if (c.customCardId.isNotBlank() && c.customCardPropsJson.isNotBlank()) out.putIfAbsent(c.customCardId, c.customCardPropsJson)
        }
    }
    return out
}

private fun hexColor(v: Long): String = "#" + java.lang.Long.toHexString(v).uppercase(Locale.ROOT).padStart(8, '0')
