package com.example.globalminusone.system.agent

import android.content.Context
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.agent.AppSettingsDictionary
import com.example.globalminusone.data.ai.AiUsageSlot
import com.example.globalminusone.data.backup.INDEPENDENT_BROWSER_PREFS_NAME
import com.example.globalminusone.data.backup.WebDavSyncCredentialsStore
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.diagnostics.AgentLogRedactor
import com.example.globalminusone.system.accessibility.AccessibilityKeepAliveStore
import com.example.globalminusone.system.ai.AiModelPoolStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.Locale

private val catalogJson = Json { ignoreUnknownKeys = true; isLenient = true }
private const val MAX_CUSTOM_CARD_SOURCE_CHARS = 8192

private val SECTION_READERS: Map<String, Pair<String, (Context, GlobalMinusOneState, String) -> JsonElement>> = mapOf(
    "theme" to ("theme" to { _, s, _ -> buildThemeObject(s) }),
    "trigger" to ("trigger" to { _, s, _ -> buildTriggerObject(s) }),
    "ball" to ("ball" to { _, s, _ -> buildBallObject(s) }),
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

private fun buildThemeObject(state: GlobalMinusOneState) = buildJsonObject {
    val t = state.themeConfig
    put("isDarkMode", t.isDarkMode); put("followSystemDark", t.followSystemDark)
    put("panelWidthPercent", t.panelWidthPercent); put("panelHeightPercent", t.panelHeightPercent)
    put("panelHorizontalOffsetPercent", t.panelHorizontalOffsetPercent)
    put("panelVerticalPositionPercent", t.panelVerticalPositionPercent)
    put("edgeMarginPercent", t.edgeMarginPercent); put("maskColorHex", hexColor(t.maskColorHex))
    put("maskAlphaPercent", t.maskAlphaPercent); put("pageTransition", t.pageTransition.name)
    put("animationDurationMs", t.animationDurationMs); put("coverStatusBar", t.coverStatusBar)
    put("backgroundBlurRadius", t.backgroundBlurRadius); put("cardBackground", t.cardBackground)
    put("cardCornerRadiusDp", t.cardCornerRadiusDp); put("cardSpacingDp", t.cardSpacingDp)
    put("panelBgColorHex", hexColor(t.panelBgColorHex)); put("panelBgAlphaPercent", t.panelBgAlphaPercent)
    put("dockBgColorHex", t.dockBgColorHex?.let(::hexColor) ?: ""); put("dockBgAlphaPercent", t.dockBgAlphaPercent)
    put("dockCornerRadiusDp", t.dockCornerRadiusDp); put("defaultCardBgColorHex", hexColor(t.defaultCardBgColorHex))
    put("cardBgAlphaPercent", t.cardBgAlphaPercent); put("defaultTextColorHex", hexColor(t.defaultTextColorHex))
    put("textAlphaPercent", t.textAlphaPercent); put("titleColorHex", t.titleColorHex?.let(::hexColor) ?: "")
    put("titleAlphaPercent", t.titleAlphaPercent); put("accentColorHex", hexColor(t.accentColorHex))
    put("hasBgImage", t.bgImageUri.isNotBlank()); put("bgImageAlpha", t.bgImageAlpha)
}

private fun buildTriggerObject(state: GlobalMinusOneState) = buildJsonObject {
    val tr = state.triggerConfig
    put("serviceEnabled", tr.serviceEnabled); put("triggerWay", tr.triggerWay.name)
    put("triggerPosition", tr.triggerPosition.name); put("defaultShowSide", tr.defaultShowSide.name)
    put("touchWidthPercent", tr.touchWidthPercent); put("touchHeightPercent", tr.touchHeightPercent)
    put("touchOffsetPercent", tr.touchOffsetPercent); put("touchVisible", tr.touchVisible)
    put("touchAlpha", tr.touchAlpha); put("touchColorHex", hexColor(tr.touchColorHex))
    put("vibrate", tr.vibrate); put("useSystemVibrate", tr.useSystemVibrate)
    put("avoidInputMethod", tr.avoidInputMethod); put("minimumSwipeDistanceDp", tr.minimumSwipeDistanceDp)
    put("secondSlideTimeoutMs", tr.secondSlideTimeoutMs); put("sidePullHorizontalOffsetDp", tr.sidePullHorizontalOffsetDp)
    put("singleTapAction", tr.singleTapAction.name); put("doubleTapAction", tr.doubleTapAction.name)
    put("longPressAction", tr.longPressAction.name); put("swipeUpAction", tr.swipeUpAction.name)
    put("swipeDownAction", tr.swipeDownAction.name); put("swipeLeftAction", tr.swipeLeftAction.name)
    put("swipeRightAction", tr.swipeRightAction.name); put("hideInLandscape", tr.hideInLandscape)
    put("autoStartOnBoot", tr.autoStartOnBoot); put("blacklistCount", tr.blacklistPackages.size)
    put("modeProfilesCount", tr.modeProfiles.size)
}

private fun buildBallObject(state: GlobalMinusOneState) = buildJsonObject {
    val b = state.suspensionBallConfig
    put("radiusDp", b.radiusDp); put("alpha", b.alpha); put("breatheMode", b.breatheMode)
    put("breatheFrequencySeconds", b.breatheFrequencySeconds); put("autoFadeSeconds", b.autoFadeSeconds)
    put("mouseMode", b.mouseMode); put("mouseSpeed", b.mouseSpeed); put("mouseRange", b.mouseRange)
    put("posXPercent", b.posXPercent); put("posYPercent", b.posYPercent)
    put("singleTapAction", b.singleTapAction.name); put("doubleTapAction", b.doubleTapAction.name)
    put("longPressAction", b.longPressAction.name); put("swipeUpAction", b.swipeUpAction.name)
    put("swipeDownAction", b.swipeDownAction.name); put("swipeLeftAction", b.swipeLeftAction.name)
    put("swipeRightAction", b.swipeRightAction.name); put("snapToEdge", b.snapToEdge)
    put("showIcon", b.showIcon); put("defaultShowSide", b.defaultShowSide.name)
    put("vibrate", b.vibrate); put("useSystemVibrate", b.useSystemVibrate)
    put("interactionMode", b.interactionMode.name); put("positionLocked", b.positionLocked)
}

private fun buildAdvancedObject(context: Context, state: GlobalMinusOneState) = buildJsonObject {
    val a = state.advancedConfig
    put("iconClickBehavior", a.iconClickBehavior.name); put("autoCloseInLandscape", a.autoCloseInLandscape)
    put("autoCloseOnWidgetClick", a.autoCloseOnWidgetClick); put("autoStartOnBoot", a.autoStartOnBoot)
    put("gridColumns", a.gridColumns); put("heightUnitDp", a.heightUnitDp)
    put("layoutLocked", a.layoutLocked); put("settingsDarkMode", a.settingsDarkMode)
    put("settingsFollowSystemTheme", a.settingsFollowSystemTheme); put("rootModeEnabled", a.rootModeEnabled)
    put("autoJumpAccessibility", a.autoJumpAccessibility); put("highestOverlayLevel", a.highestOverlayLevel)
    put("blacklistCount", a.blacklistPackages.size); put("eyeProtectionEnabled", a.eyeProtectionEnabled)
    put("eyeProtectionColorHex", hexColor(a.eyeProtectionColorHex))
    put("autoCopyVerificationCode", a.autoCopyVerificationCode)
    put("panelOpenPageMode", a.panelOpenPageMode.name); put("lockedOpenPageId", a.lockedOpenPageId)
    put("widgetSafeMode", a.widgetSafeMode); put("customSpotlightPrefixCount", a.customSpotlightPrefixes.size)
    put("batteryCurrentUnitMode", a.batteryCurrentUnitMode.name)
    put("accessibilityKeepAliveEnabled", AccessibilityKeepAliveStore.isEnabled(context))
}

private fun buildScreenAssistantObject(context: Context, state: GlobalMinusOneState) = buildJsonObject {
    val sa = state.advancedConfig.screenAssistantConfig
    put("ocrEngine", sa.ocrEngine.name); put("ppOcrLangPack", sa.ppOcrLangPack)
    put("translateEngine", sa.translateEngine.name); put("traditionalProvider", sa.traditionalProvider.name)
    put("targetLanguage", sa.targetLanguage); put("traditionalCustomUrl", sa.traditionalCustomUrl)
    put("llmBaseUrl", sa.llmBaseUrl); put("llmModel", sa.llmModel)
    put("visionLlmBaseUrl", sa.visionLlmBaseUrl); put("visionLlmModel", sa.visionLlmModel)
    put("customOcrUrl", sa.customOcrUrl); put("breenoAutoFallbackToBuiltin", sa.breenoAutoFallbackToBuiltin)
    put("breenoUsePrivilegedShell", sa.breenoUsePrivilegedShell); put("usePrivilegedCapture", sa.usePrivilegedCapture)
    put("extractSubImagesEnabled", sa.extractSubImagesEnabled); put("lsposedViewCaptureEnabled", sa.lsposedViewCaptureEnabled)
    put("activeLexiconId", sa.activeLexiconId); put("activeLexiconName", sa.activeLexiconName)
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
            put("inheritGeometry", sp.inheritGeometry); put("inheritAppearance", sp.inheritAppearance)
            put("pageCount", state.pages.count { it.subPanelId == sp.id })
        })
    }
}

private fun buildWebDavObject(context: Context) = buildJsonObject {
    val cfg = runCatching { WebDavSyncCredentialsStore.load(context) }.getOrNull()
    put("serverUrl", AgentLogRedactor.redact(cfg?.serverUrl.orEmpty(), 120))
    put("remotePath", cfg?.remotePath.orEmpty())
    put("autoSyncWifiEnabled", WebDavSyncCredentialsStore.isAutoSyncWifiEnabledFast(context))
    put("historyRetentionCount", cfg?.historyRetentionCount ?: 0)
    put("lastSyncSummary", cfg?.lastSyncSummary.orEmpty())
    put("pendingAutoSync", WebDavSyncCredentialsStore.isPendingAutoSync(context))
}

private fun buildBrowserObject(context: Context) = buildJsonObject {
    val prefs = context.getSharedPreferences(INDEPENDENT_BROWSER_PREFS_NAME, Context.MODE_PRIVATE)
    val lib = context.getSharedPreferences("independent_browser", Context.MODE_PRIVATE)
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
    val parsedProps = runCatching { catalogJson.parseToJsonElement(rawPropsJson).jsonObject }.getOrNull()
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
