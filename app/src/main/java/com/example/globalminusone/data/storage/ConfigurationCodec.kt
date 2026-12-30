package com.example.globalminusone.data.storage

import com.example.globalminusone.data.CURRENT_STATE_SCHEMA_VERSION
import com.example.globalminusone.data.CardConfig
import com.example.globalminusone.data.CardType
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.LandscapeTriggerBehavior
import com.example.globalminusone.data.MAX_CARD_SPACING_DP
import com.example.globalminusone.data.MIN_CARD_SPACING_DP
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.ROW_GAP_INHERIT
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerSide
import com.example.globalminusone.data.TriggerStyle
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.migrateLegacyRowGapSentinels
import com.example.globalminusone.data.operations.checkConfigurationJsonEnvelope
import com.example.globalminusone.data.policy.MAX_TOUCH_ALPHA
import com.example.globalminusone.data.policy.MAX_TOUCH_OFFSET_PERCENT
import com.example.globalminusone.data.policy.MIN_TOUCH_ALPHA
import com.example.globalminusone.data.policy.MIN_TOUCH_OFFSET_PERCENT
import com.example.globalminusone.data.policy.MIN_TRIGGER_SWIPE_DP
import com.example.globalminusone.data.policy.TriggerModeProfilePolicy
import com.example.globalminusone.data.policy.normalizedPanelGeometry
import kotlin.math.roundToInt
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull

/** Thrown when a persisted or imported configuration declares a schema newer than supported. */
internal class UnsupportedFutureSchemaException(val schemaVersion: Int, message: String) :
    IllegalArgumentException(message)

private const val LEGACY_MIN_TRIGGER_SWIPE_DP = 12
private val REMOVED_LEGACY_COMPONENT_TYPES = setOf("ACTION_SPLIT_SCREEN")

/** Configuration wire format, migration, normalization, and validation shared by persistence, import and restore. */
internal object ConfigurationCodec {
    // Reused by the section encoder so persisted fragments follow this exact v5 wire format.
    internal val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
        prettyPrint = false
    }

    private val prettyJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
        prettyPrint = true
    }

    fun encode(state: GlobalMinusOneState, pretty: Boolean = false): String =
        if (pretty) prettyJson.encodeToString(state) else json.encodeToString(state)

    /**
     * Validates optional `schemaVersion` on a decoded JSON state object and returns the resolved integer version
     * (`0` when absent on legacy pre-v2 JSON).
     */
    internal fun ensureSupportedSchemaVersion(version: Int) {
        require(version >= 0) { "配置文件版本无效（v$version）" }
        if (version > CURRENT_STATE_SCHEMA_VERSION) {
            throw UnsupportedFutureSchemaException(
                version,
                "配置文件版本过高（v$version，当前最高支持 v$CURRENT_STATE_SCHEMA_VERSION），请升级应用后再加载或导入"
            )
        }
    }

    internal fun validateStateSchemaVersion(root: JsonObject?): Int {
        val element = root?.get("schemaVersion") ?: return 0
        val primitive = element as? JsonPrimitive
        val version = primitive?.takeIf { !it.isString }?.intOrNull
            ?: throw IllegalArgumentException("配置文件 schemaVersion 格式无效")
        ensureSupportedSchemaVersion(version)
        return version
    }

    /**
     * Upgrades pre-v2 state trees (and inactive profile snapshots) in place.
     *
     * Inactive profile snapshots are upgraded at the JSON AST level rather than re-encoded via
     * `encodeDefaults = true`, preventing bloated default fields from being written back into compact
     * snapshots while guarding every snapshot with [checkConfigurationJsonEnvelope].
     */
    internal fun migrateLegacyStateTree(state: GlobalMinusOneState, outerSchemaVersion: Int): GlobalMinusOneState {
        val migratedRoot = if (outerSchemaVersion < CURRENT_STATE_SCHEMA_VERSION) {
            state.migrateLegacyRowGapSentinels()
        } else {
            state
        }
        var profileChanged = false
        val migratedProfiles = migratedRoot.profiles.map { profile ->
            if (profile.stateJson.isBlank()) {
                profile
            } else {
                // Isolate corrupt or higher-schema inactive profiles so cold-start home layout stays intact.
                val migratedJson = runCatching {
                    migrateLegacyProfileJsonInPlace(profile.stateJson)
                }.getOrNull()
                if (migratedJson != null && migratedJson != profile.stateJson) {
                    profileChanged = true
                    profile.copy(stateJson = migratedJson)
                } else {
                    profile
                }
            }
        }
        return if (profileChanged) migratedRoot.copy(profiles = migratedProfiles) else migratedRoot
    }

    private fun migrateLegacyProfileJsonInPlace(raw: String): String? {
        checkConfigurationJsonEnvelope(raw)
        val snapObj = json.parseToJsonElement(raw) as? JsonObject ?: return null
        val snapVer = validateStateSchemaVersion(snapObj)
        val sanitizedSnap = sanitizeLegacyStateJsonObject(snapObj)
        if (snapVer >= CURRENT_STATE_SCHEMA_VERSION && sanitizedSnap === snapObj) return null
        // Confirm the legacy snapshot is structurally decodable before stamping the new schema version.
        json.decodeFromJsonElement<GlobalMinusOneState>(sanitizedSnap)
        val upgraded = if (snapVer < CURRENT_STATE_SCHEMA_VERSION) {
            migrateLegacyStateJsonObject(sanitizedSnap)
        } else {
            sanitizedSnap
        }
        return json.encodeToString(JsonObject.serializer(), upgraded)
    }

    private fun migrateLegacyStateJsonObject(root: JsonObject): JsonObject {
        val updated = LinkedHashMap<String, JsonElement>(root.size + 1)
        var hasSchemaVersion = false
        for ((key, value) in root) {
            when (key) {
                "schemaVersion" -> {
                    updated[key] = JsonPrimitive(CURRENT_STATE_SCHEMA_VERSION)
                    hasSchemaVersion = true
                }
                "triggerConfig" -> updated[key] = if (value is JsonObject) migrateLegacyTriggerJsonObject(value) else value
                "pages" -> updated[key] = if (value is JsonArray) migrateLegacyPagesArray(value) else value
                "subPanelLibrary" -> updated[key] = if (value is JsonArray) migrateLegacyLibraryArray(value) else value
                else -> updated[key] = value
            }
        }
        if (!hasSchemaVersion) {
            val withSchema = LinkedHashMap<String, JsonElement>(updated.size + 1)
            withSchema["schemaVersion"] = JsonPrimitive(CURRENT_STATE_SCHEMA_VERSION)
            withSchema.putAll(updated)
            return JsonObject(withSchema)
        }
        return JsonObject(updated)
    }

    private fun migrateLegacyTriggerJsonObject(obj: JsonObject): JsonObject {
        var changed = false
        val updated = LinkedHashMap(obj)
        val rawDist = (obj["minimumSwipeDistanceDp"] as? JsonPrimitive)
            ?.takeIf { !it.isString }?.intOrNull
        if (rawDist != null && rawDist in LEGACY_MIN_TRIGGER_SWIPE_DP until MIN_TRIGGER_SWIPE_DP) {
            updated["minimumSwipeDistanceDp"] = JsonPrimitive(MIN_TRIGGER_SWIPE_DP)
            changed = true
        }
        val rawProfiles = obj["modeProfiles"] as? JsonObject
        if (rawProfiles != null) {
            val migratedProfiles = migrateLegacyModeProfilesJsonObject(rawProfiles)
            if (migratedProfiles !== rawProfiles) {
                updated["modeProfiles"] = migratedProfiles
                changed = true
            }
        }
        return if (changed) JsonObject(updated) else obj
    }

    private fun migrateLegacyModeProfilesJsonObject(profiles: JsonObject): JsonObject {
        var anyChanged = false
        val updated = LinkedHashMap<String, JsonElement>(profiles.size)
        for ((key, value) in profiles) {
            val profileObj = value as? JsonObject
            val rawDist = (profileObj?.get("minimumSwipeDistanceDp") as? JsonPrimitive)
                ?.takeIf { !it.isString }?.intOrNull
            if (profileObj != null && rawDist != null && rawDist in LEGACY_MIN_TRIGGER_SWIPE_DP until MIN_TRIGGER_SWIPE_DP) {
                val nextProfile = LinkedHashMap(profileObj)
                nextProfile["minimumSwipeDistanceDp"] = JsonPrimitive(MIN_TRIGGER_SWIPE_DP)
                updated[key] = JsonObject(nextProfile)
                anyChanged = true
            } else {
                updated[key] = value
            }
        }
        return if (anyChanged) JsonObject(updated) else profiles
    }

    private fun migrateLegacyLibraryArray(library: JsonArray): JsonArray = JsonArray(
        library.map { element ->
            val obj = element as? JsonObject ?: return@map element
            val pages = obj["pages"] as? JsonArray ?: return@map element
            val updated = LinkedHashMap(obj)
            updated["pages"] = migrateLegacyPagesArray(pages)
            JsonObject(updated)
        }
    )

    private fun migrateLegacyPagesArray(pages: JsonArray): JsonArray = JsonArray(
        pages.map { element ->
            val obj = element as? JsonObject ?: return@map element
            var changed = false
            val updated = LinkedHashMap<String, JsonElement>(obj.size)
            for ((key, value) in obj) {
                when {
                    key == "gridRowGapDp" && isLegacyNegativeOne(value) -> {
                        updated[key] = JsonPrimitive(ROW_GAP_INHERIT)
                        changed = true
                    }
                    key == "components" && value is JsonArray -> {
                        val nextComponents = migrateLegacyComponentsArray(value)
                        if (nextComponents !== value) changed = true
                        updated[key] = nextComponents
                    }
                    else -> updated[key] = value
                }
            }
            if (changed) JsonObject(updated) else obj
        }
    )

    private fun migrateLegacyComponentsArray(components: JsonArray): JsonArray {
        var anyChanged = false
        val mapped = components.map { element ->
            val obj = element as? JsonObject ?: return@map element
            var changed = false
            val updated = LinkedHashMap<String, JsonElement>(obj.size)
            for ((key, value) in obj) {
                when {
                    key == "containerRowGapDp" && isLegacyNegativeOne(value) -> {
                        updated[key] = JsonPrimitive(ROW_GAP_INHERIT)
                        changed = true
                    }
                    key == "containerComponents" && value is JsonArray -> {
                        val nextChildren = migrateLegacyComponentsArray(value)
                        if (nextChildren !== value) changed = true
                        updated[key] = nextChildren
                    }
                    else -> updated[key] = value
                }
            }
            if (changed) {
                anyChanged = true
                JsonObject(updated)
            } else {
                obj
            }
        }
        return if (anyChanged) JsonArray(mapped) else components
    }

    private fun isLegacyNegativeOne(element: JsonElement): Boolean {
        val primitive = element as? JsonPrimitive ?: return false
        return !primitive.isString && primitive.intOrNull == -1
    }

    internal fun sanitizeLegacyStateJsonObject(root: JsonObject): JsonObject {
        var changed = false
        val strippedIds = HashSet<String>()
        val updated = LinkedHashMap<String, JsonElement>(root.size)
        for ((key, value) in root) {
            when {
                key == "pages" && value is JsonArray -> {
                    val sanitized = stripRemovedComponentsFromPages(value, strippedIds)
                    if (sanitized !== value) changed = true
                    updated[key] = sanitized
                }
                key == "subPanelLibrary" && value is JsonArray -> {
                    val sanitized = stripRemovedComponentsFromLibrary(value, strippedIds)
                    if (sanitized !== value) changed = true
                    updated[key] = sanitized
                }
                else -> updated[key] = value
            }
        }
        val selectedId = (updated["selectedComponentId"] as? JsonPrimitive)?.contentOrNull
        if (selectedId != null && selectedId in strippedIds) {
            updated.remove("selectedComponentId")
            changed = true
        }
        return if (changed) JsonObject(updated) else root
    }

    internal fun sanitizeLegacyBackupPayloadJsonObject(payloadObj: JsonObject): JsonObject {
        val stateElem = payloadObj["state"] as? JsonObject ?: return payloadObj
        val sanitizedState = sanitizeLegacyStateJsonObject(stateElem)
        if (sanitizedState === stateElem) return payloadObj
        val updated = LinkedHashMap(payloadObj)
        updated["state"] = sanitizedState
        return JsonObject(updated)
    }

    private fun stripRemovedComponentsFromLibrary(library: JsonArray, strippedIds: MutableSet<String>): JsonArray {
        var anyChanged = false
        val mapped = library.map { element ->
            val obj = element as? JsonObject ?: return@map element
            val pages = obj["pages"] as? JsonArray ?: return@map element
            val nextPages = stripRemovedComponentsFromPages(pages, strippedIds)
            if (nextPages !== pages) {
                anyChanged = true
                val updated = LinkedHashMap(obj)
                updated["pages"] = nextPages
                JsonObject(updated)
            } else {
                obj
            }
        }
        return if (anyChanged) JsonArray(mapped) else library
    }

    private fun stripRemovedComponentsFromPages(pages: JsonArray, strippedIds: MutableSet<String>): JsonArray {
        var anyChanged = false
        val mapped = pages.map { element ->
            val obj = element as? JsonObject ?: return@map element
            val components = obj["components"] as? JsonArray ?: return@map element
            val nextComponents = stripRemovedComponentsArray(components, strippedIds)
            if (nextComponents !== components) {
                anyChanged = true
                val updated = LinkedHashMap(obj)
                updated["components"] = nextComponents
                JsonObject(updated)
            } else {
                obj
            }
        }
        return if (anyChanged) JsonArray(mapped) else pages
    }

    private fun stripRemovedComponentsArray(components: JsonArray, strippedIds: MutableSet<String>): JsonArray {
        var anyChanged = false
        val kept = ArrayList<JsonElement>(components.size)
        for (element in components) {
            val obj = element as? JsonObject
            if (obj == null) {
                kept += element
                continue
            }
            val rawType = (obj["type"] as? JsonPrimitive)?.contentOrNull
            if (rawType in REMOVED_LEGACY_COMPONENT_TYPES) {
                anyChanged = true
                (obj["id"] as? JsonPrimitive)?.contentOrNull?.let(strippedIds::add)
                continue
            }
            val nested = obj["containerComponents"] as? JsonArray
            if (nested != null) {
                val nextNested = stripRemovedComponentsArray(nested, strippedIds)
                if (nextNested !== nested) {
                    anyChanged = true
                    val updated = LinkedHashMap(obj)
                    updated["containerComponents"] = nextNested
                    kept += JsonObject(updated)
                    continue
                }
            }
            kept += obj
        }
        return if (anyChanged) JsonArray(kept) else components
    }

    internal fun decodeStateFromJsonObject(rawObj: JsonObject): GlobalMinusOneState =
        json.decodeFromJsonElement<GlobalMinusOneState>(sanitizeLegacyStateJsonObject(rawObj))

    fun decodeValidatedState(raw: String, isProfileSnapshot: Boolean = false): GlobalMinusOneState {
        checkConfigurationJsonEnvelope(raw)
        val rootObj = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
        val schemaVersion = validateStateSchemaVersion(rootObj)
        val decodedState = if (rootObj != null) {
            decodeStateFromJsonObject(rootObj)
        } else {
            json.decodeFromString<GlobalMinusOneState>(raw)
        }
        val prepared = prepareDecodedState(
            state = decodedState,
            rawRootObj = rootObj,
            outerSchemaVersion = schemaVersion,
            isProfileSnapshot = isProfileSnapshot
        )
        ConfigurationStateValidator.validateCoreInvariants(prepared)
        return prepared
    }

    /**
     * Unified legacy migration + normalization pipeline shared by ZIP backup archives,
     * legacy JSON files, config codes, and inactive profile snapshots.
     */
    internal fun prepareDecodedState(
        state: GlobalMinusOneState,
        rawRootObj: JsonObject?,
        outerSchemaVersion: Int,
        isProfileSnapshot: Boolean = false
    ): GlobalMinusOneState {
        val migrated = migrateLegacyStateTree(state, outerSchemaVersion)
        val patchedLegacy = applyLegacyJsonFallbacks(migrated, rawRootObj, outerSchemaVersion)
        val normalized = normalizeDecodedState(patchedLegacy)
        // Compact/legacy profile snapshots omit `"profiles"`; prevent GlobalMinusOneState's
        // non-empty defaultProfiles() from falsely triggering nested-profile rejection.
        return if (isProfileSnapshot && rawRootObj != null && "profiles" !in rawRootObj) {
            normalized.copy(profiles = emptyList())
        } else {
            normalized
        }
    }

    internal fun normalizeDecodedState(parsed: GlobalMinusOneState): GlobalMinusOneState {
        val normalizedTrigger = TriggerModeProfilePolicy.normalizeTriggerConfig(parsed.triggerConfig)
        val normalizedBlacklist = parsed.advancedConfig.blacklistPackages.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()
        val normalizedScenarios = parsed.advancedConfig.scenarioModes.map { item ->
            val vol = normalizeScenarioPercent(item.volumePercent)
            val bright = normalizeScenarioPercent(item.brightnessPercent)
            if (vol == item.volumePercent && bright == item.brightnessPercent) item
            else item.copy(volumePercent = vol, brightnessPercent = bright)
        }
        val normalizedAdvanced = parsed.advancedConfig.copy(
            autoStartOnBoot = normalizedTrigger.autoStartOnBoot,
            heightUnitDp = parsed.advancedConfig.heightUnitDp.coerceIn(0, 48),
            blacklistPackages = normalizedBlacklist,
            scenarioModes = normalizedScenarios
        )
        val syncedTrigger = normalizedTrigger.copy(
            blacklistPackages = normalizedBlacklist.sorted()
        )
        val normalizedTheme = parsed.themeConfig.normalizedPanelGeometry().let { theme ->
            val clampedSpacing = theme.cardSpacingDp.coerceIn(MIN_CARD_SPACING_DP, MAX_CARD_SPACING_DP)
            if (clampedSpacing == theme.cardSpacingDp) theme else theme.copy(cardSpacingDp = clampedSpacing)
        }
        val normalizedRoots = parsed.fileBrowserConfig.roots.map { root ->
            val trimmed = root.uri.trim()
            if (trimmed == root.uri) root else root.copy(uri = trimmed)
        }
        // A process restart or import never resumes an unconfirmed editing gesture/session.
        return parsed.copy(
            themeConfig = normalizedTheme,
            triggerConfig = syncedTrigger,
            advancedConfig = normalizedAdvanced,
            fileBrowserConfig = parsed.fileBrowserConfig.copy(roots = normalizedRoots),
            editMode = false,
            selectedComponentId = null
        )
    }

    private fun applyLegacyJsonFallbacks(
        state: GlobalMinusOneState,
        rawRootObj: JsonObject?,
        outerSchemaVersion: Int
    ): GlobalMinusOneState {
        val migratedSwipeState = if (outerSchemaVersion < CURRENT_STATE_SCHEMA_VERSION &&
            state.triggerConfig.minimumSwipeDistanceDp in LEGACY_MIN_TRIGGER_SWIPE_DP until MIN_TRIGGER_SWIPE_DP
        ) {
            state.copy(
                triggerConfig = state.triggerConfig.copy(minimumSwipeDistanceDp = MIN_TRIGGER_SWIPE_DP)
            )
        } else {
            state
        }
        if (rawRootObj == null) return migratedSwipeState
        val withTriggerFallbacks = applyLegacyTriggerMirrorFallbacks(migratedSwipeState, rawRootObj, outerSchemaVersion)
        return applyLegacyCardsOnlyFallback(withTriggerFallbacks, rawRootObj)
    }

    private fun applyLegacyTriggerMirrorFallbacks(
        state: GlobalMinusOneState,
        rawRootObj: JsonObject,
        outerSchemaVersion: Int
    ): GlobalMinusOneState {
        val rawTrigger = rawRootObj["triggerConfig"] as? JsonObject ?: return state
        val rawAdvanced = rawRootObj["advancedConfig"] as? JsonObject
        val trigger = applyLegacyTriggerCoreFields(state.triggerConfig, rawTrigger, outerSchemaVersion)
            .let { applyLegacyTriggerVisualFields(it, rawTrigger) }
        val advanced = migrateLegacyTriggerBlacklist(state.advancedConfig, trigger, rawAdvanced)
        return if (trigger === state.triggerConfig && advanced === state.advancedConfig) {
            state
        } else {
            state.copy(triggerConfig = trigger, advancedConfig = advanced)
        }
    }

    private fun applyLegacyTriggerCoreFields(
        base: com.example.globalminusone.data.TriggerConfig,
        rawTrigger: JsonObject,
        outerSchemaVersion: Int
    ): com.example.globalminusone.data.TriggerConfig {
        val enabled = if ("serviceEnabled" !in rawTrigger && "enabled" in rawTrigger) base.enabled else base.serviceEnabled
        val pos = if ("triggerPosition" !in rawTrigger && "side" in rawTrigger) {
            mapLegacyTriggerSide(base.side)
        } else {
            base.triggerPosition
        }
        val way = if ("triggerWay" !in rawTrigger && "style" in rawTrigger) {
            if (base.style == TriggerStyle.FLOATING_BALL) TriggerWay.SUSPENSION_BALL else TriggerWay.SLIDE
        } else {
            base.triggerWay
        }
        val minSwipe = if (outerSchemaVersion < CURRENT_STATE_SCHEMA_VERSION &&
            base.minimumSwipeDistanceDp in LEGACY_MIN_TRIGGER_SWIPE_DP until MIN_TRIGGER_SWIPE_DP
        ) {
            MIN_TRIGGER_SWIPE_DP
        } else {
            base.minimumSwipeDistanceDp
        }
        val landscapeBehavior = resolveLegacyLandscapeBehavior(base, rawTrigger)
        val updated = base.copy(
            serviceEnabled = enabled,
            triggerPosition = pos,
            triggerWay = way,
            minimumSwipeDistanceDp = minSwipe,
            landscapeBehavior = landscapeBehavior
        )
        return if (updated == base) base else updated
    }

    private fun resolveLegacyLandscapeBehavior(
        base: com.example.globalminusone.data.TriggerConfig,
        rawTrigger: JsonObject
    ): LandscapeTriggerBehavior? {
        if ("landscapeBehavior" in rawTrigger) return base.landscapeBehavior
        val rawHide = (rawTrigger["hideInLandscape"] as? JsonPrimitive)?.booleanOrNull ?: return base.landscapeBehavior
        return if (rawHide) LandscapeTriggerBehavior.HIDE else LandscapeTriggerBehavior.ALLOW_DIRECT
    }

    private fun mapLegacyTriggerSide(side: TriggerSide): TriggerPosition = when (side) {
        TriggerSide.RIGHT -> TriggerPosition.RIGHT
        TriggerSide.BOTH -> TriggerPosition.BOTH
        TriggerSide.LEFT -> TriggerPosition.LEFT
    }

    private fun applyLegacyTriggerVisualFields(
        base: com.example.globalminusone.data.TriggerConfig,
        rawTrigger: JsonObject
    ): com.example.globalminusone.data.TriggerConfig {
        val offset = if ("touchOffsetPercent" !in rawTrigger) {
            (rawTrigger["verticalPositionPercent"] as? JsonPrimitive)?.floatOrNull
                ?.takeIf { it.isFinite() }
                ?.let { v ->
                    (if (v <= 1.0f) (v * 100f).roundToInt() else v.roundToInt())
                        .coerceIn(MIN_TOUCH_OFFSET_PERCENT, MAX_TOUCH_OFFSET_PERCENT)
                }
                ?: base.touchOffsetPercent
        } else base.touchOffsetPercent
        val alpha = if ("touchAlpha" !in rawTrigger) {
            (rawTrigger["indicatorAlpha"] as? JsonPrimitive)?.floatOrNull
                ?.takeIf { it.isFinite() }
                ?.coerceIn(MIN_TOUCH_ALPHA, MAX_TOUCH_ALPHA)
                ?: base.touchAlpha
        } else base.touchAlpha
        val color = if ("touchColorHex" !in rawTrigger) {
            parseLegacyHexColor((rawTrigger["indicatorColorHex"] as? JsonPrimitive)?.contentOrNull)
                ?: base.touchColorHex
        } else base.touchColorHex
        val vibrate = if ("vibrate" !in rawTrigger) {
            (rawTrigger["vibrateOnTrigger"] as? JsonPrimitive)?.booleanOrNull ?: base.vibrate
        } else base.vibrate
        return if (offset == base.touchOffsetPercent && alpha == base.touchAlpha &&
            color == base.touchColorHex && vibrate == base.vibrate
        ) base else base.copy(
            touchOffsetPercent = offset,
            touchAlpha = alpha,
            touchColorHex = color,
            vibrate = vibrate
        )
    }

    private fun migrateLegacyTriggerBlacklist(
        advanced: com.example.globalminusone.data.AdvancedConfig,
        trigger: com.example.globalminusone.data.TriggerConfig,
        rawAdvanced: JsonObject?
    ): com.example.globalminusone.data.AdvancedConfig {
        val advHasBlacklist = rawAdvanced != null && "blacklistPackages" in rawAdvanced
        if (advHasBlacklist || trigger.blacklistPackages.isEmpty() || advanced.blacklistPackages.isNotEmpty()) {
            return advanced
        }
        val migrated = trigger.blacklistPackages.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()
        return if (migrated.isEmpty()) advanced else advanced.copy(blacklistPackages = migrated)
    }

    private fun parseLegacyHexColor(raw: String?): Long? {
        val hex = raw?.trim()?.removePrefix("#") ?: return null
        return when (hex.length) {
            6 -> hex.toLongOrNull(16)?.let { 0xFF000000L or it }
            8 -> hex.toLongOrNull(16)
            else -> null
        }
    }

    /**
     * Legacy v1/pre-pages JSON files only carried `cards` without a `pages` array.
     * Convert them into a real home page instead of letting default pages shadow user cards.
     */
    private fun applyLegacyCardsOnlyFallback(
        state: GlobalMinusOneState,
        rawRootObj: JsonObject
    ): GlobalMinusOneState {
        if ("pages" in rawRootObj) return state
        val rawCards = rawRootObj["cards"] as? JsonArray ?: return state
        if (rawCards.isEmpty() || state.cards.isEmpty()) return state
        val activeCards = state.cards.sortedBy { it.order }.let { sorted ->
            sorted.filter { it.enabled }.ifEmpty { sorted }
        }
        val components = activeCards.mapIndexed { idx, card -> convertLegacyCardToComponent(card, idx) }
        val legacyPage = PageConfig(
            id = "legacy-cards-home",
            name = "旧版首页",
            layoutType = PageLayoutType.LINEAR,
            components = components
        )
        return state.copy(pages = listOf(legacyPage), currentPageIndex = 0)
    }

    private fun convertLegacyCardToComponent(card: CardConfig, index: Int): ComponentItem {
        val type = when (card.type) {
            CardType.HEADER_GLANCE -> ComponentType.HITOKOTO_CARD
            CardType.QUICK_ACTIONS -> ComponentType.OPERATION_BAR
            CardType.SYSTEM_CONTROL -> ComponentType.BRIGHTNESS_BAR
            CardType.APP_GRID -> ComponentType.APP_DRAWER_CARD
            CardType.TODO_NOTES -> ComponentType.NOTE_CARD
            CardType.CLIPBOARD -> ComponentType.CLIPBOARD_CARD
            CardType.SYSTEM_MONITOR -> ComponentType.STAT_BATTERY_DETAIL
            CardType.APP_WIDGET -> ComponentType.APP_WIDGET
            CardType.CUSTOM_IMAGE -> ComponentType.SINGLE_IMAGE
        }
        val id = card.id.trim().ifEmpty { "legacy-card-$index" }
        return ComponentItem(
            id = id,
            type = type,
            title = card.title.ifBlank { type.label },
            w = type.defaultW,
            h = type.defaultH,
            widgetId = if (type == ComponentType.APP_WIDGET) (card.widgetId ?: -1) else -1,
            imageUri = if (type == ComponentType.SINGLE_IMAGE) card.customImageUri.orEmpty() else ""
        )
    }

    private fun normalizeScenarioPercent(value: Int): Int =
        if (value < 0) -1 else value.coerceIn(0, 100)
}
