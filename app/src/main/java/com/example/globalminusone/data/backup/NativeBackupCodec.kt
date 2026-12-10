package com.example.globalminusone.data.backup

import com.example.globalminusone.data.*
import com.example.globalminusone.data.customcard.CustomCardFileOps
import com.example.globalminusone.data.panels.SafeZipReader
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import com.example.globalminusone.data.BoundWidgetInfo
import com.example.globalminusone.data.CURRENT_STATE_SCHEMA_VERSION
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.storage.ConfigurationCodec
import com.example.globalminusone.data.MAX_CARD_SPACING_DP
import com.example.globalminusone.data.MAX_GRID_GAP_DP
import com.example.globalminusone.data.MAX_ICON_LABEL_GAP_DP
import com.example.globalminusone.data.MIN_CARD_SPACING_DP
import com.example.globalminusone.data.MIN_GRID_GAP_DP
import com.example.globalminusone.data.MIN_ICON_LABEL_GAP_DP
import com.example.globalminusone.data.ROW_GAP_INHERIT
import com.example.globalminusone.data.operations.checkConfigurationJsonEnvelope
import com.example.globalminusone.data.policy.containerIconSizeDp
import com.example.globalminusone.data.policy.containerRowGapDp
import com.example.globalminusone.data.operations.flattenComponents
import com.example.globalminusone.data.migrateLegacyRowGapSentinels
import com.example.globalminusone.data.operations.validateComponentTrees

@Serializable
data class BackupPreference(val type: String, val value: String = "", val values: List<String> = emptyList())

@Serializable
data class NativeBackupPayload(
    val state: GlobalMinusOneState,
    val browserLibrary: Map<String, BackupPreference> = emptyMap(),
    val browserSettings: Map<String, BackupPreference> = emptyMap(),
    /** Original image reference to ZIP entry. References are rewritten only after validation. */
    val assets: Map<String, String> = emptyMap(),
    val warnings: List<String> = emptyList(),
    val installationId: String = "",
    val configurationOnly: Boolean = false,
    val exportSummary: BackupSourceSummary? = null,
    val customCardPackages: Map<String, String> = emptyMap(),
    val customCardStates: Map<String, CustomCardBackupState> = emptyMap(),
    val companionPreferences: Map<String, Map<String, BackupPreference>> = emptyMap(),
    val aiSessionsJson: String = ""
)

@Serializable
internal data class BackupManifest(val format: String = "GlobalMinusOne", val version: Int = 1,
    val hashes: Map<String, String>)

data class DecodedNativeBackup(
    val payload: NativeBackupPayload,
    val assets: Map<String, ByteArray>,
    val customCardArchives: Map<String, ByteArray> = emptyMap(),
    val incompleteDataReasons: List<String> = emptyList()
)

@Serializable
internal data class PendingBackupExportSpec(
    val mode: BackupExportMode,
    val selectedPageIds: List<String> = emptyList(),
    val includeCustomCards: Boolean = true,
    val includeCustomCardStorage: Boolean = false
)

internal fun encodePendingBackupExportSpec(spec: PendingBackupExportSpec): String =
    NativeBackupCodec.json.encodeToString(spec)

internal fun decodePendingBackupExportSpec(raw: String?): PendingBackupExportSpec? {
    if (raw.isNullOrBlank()) return null
    return runCatching { NativeBackupCodec.json.decodeFromString<PendingBackupExportSpec>(raw) }.getOrNull()
}

internal fun isFullRemoteBaselineRestore(payload: NativeBackupPayload, selection: BackupImportSelection): Boolean {
    if (!payload.isFullBackupExport() || payload.configurationOnly) return false
    val eff = selection.sanitizeForPayload(payload)
    val allPages = payload.state.pages.map { it.id }
    val allCards = payload.customCardPackages.keys
    val flagsComplete = listOf(
        eff.restoreFullUserData,
        eff.pageImportMode == PageImportMode.REPLACE_ALL,
        eff.selectedPageIds.containsAll(allPages),
        eff.importThemeAndPanel,
        eff.importTriggersAndBall,
        !payload.includesBrowserData() || eff.importBrowserData,
        !payload.includesProfiles() || eff.importProfiles,
        payload.companionPreferences.isEmpty() || eff.importCompanionSettings
    ).all { it }
    return flagsComplete && hasCompleteCustomCardsForBaseline(allCards, eff)
}

private fun hasCompleteCustomCardsForBaseline(allCards: Set<String>, eff: BackupImportSelection): Boolean =
    allCards.isEmpty() || (
        eff.importCustomCards && eff.includeCustomCardStorage &&
            (eff.customCardIdsFilter == null || eff.customCardIdsFilter.containsAll(allCards))
        )

/** No Android calls: archive validation always finishes before the caller touches live preferences. */
object NativeBackupCodec {
    const val MAX_ARCHIVE_BYTES = 48 * 1024 * 1024
    const val MAX_ASSET_BYTES = 4 * 1024 * 1024
    const val MAX_ENTRIES = 325
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private const val PAYLOAD = "configuration.json"
    private const val MANIFEST = "manifest.json"
    private val assetPath = Regex("assets/[0-9a-f]{64}\\.bin")

    fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it.toInt() and 255) }

    fun readBounded(input: InputStream, limit: Int): ByteArray {
        val result = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            require(result.size().toLong() + count <= limit) { "备份内容超过安全大小限制" }
            result.write(buffer, 0, count)
        }
        return result.toByteArray()
    }

    fun write(output: OutputStream, backup: DecodedNativeBackup) {
        validatePayload(backup.payload)
        require(backup.assets.keys == backup.payload.assets.values.toSet()) { "资源清单不匹配" }
        require(backup.customCardArchives.keys == backup.payload.customCardPackages.values.toSet()) { "自定义卡片清单不匹配" }
        val entries = linkedMapOf(PAYLOAD to json.encodeToString(backup.payload).toByteArray(Charsets.UTF_8))
        require(entries.getValue(PAYLOAD).size <= 8_000_000) { "配置文件过大" }
        backup.assets.forEach { (name, bytes) ->
            require(assetPath.matches(name) && bytes.size <= MAX_ASSET_BYTES && name == "assets/${sha256(bytes)}.bin") { "资源无效" }
            entries[name] = bytes
        }
        backup.customCardArchives.forEach { (name, bytes) ->
            require(
                CustomCardBackupCodec.ENTRY_PATH_REGEX.matches(name) &&
                    bytes.size <= CustomCardBackupCodec.MAX_CUSTOM_CARD_ARCHIVE_BYTES &&
                    CustomCardFileOps.hasZipMagic(bytes)
            ) { "自定义卡片归档无效" }
            entries[name] = bytes
        }
        require(entries.size + 1 <= MAX_ENTRIES && entries.values.sumOf { it.size.toLong() } <= MAX_ARCHIVE_BYTES - 128_000) { "备份过大" }
        val manifest = json.encodeToString(BackupManifest(hashes = entries.mapValues { sha256(it.value) })).toByteArray()
        require(manifest.size <= 128_000) { "备份清单过大" }
        ZipOutputStream(output).use { zip ->
            (linkedMapOf(MANIFEST to manifest) + entries).forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry()
            }
        }
    }

    fun read(input: InputStream): DecodedNativeBackup = readArchive(readBounded(input, MAX_ARCHIVE_BYTES))

    private fun decodeStrictUtf8(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset): String =
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes, offset, length))
            .toString()

    private fun readArchive(archive: ByteArray): DecodedNativeBackup {
        // Streaming ZIP traversal accepts complete local entries even if the central directory
        // or its tail was lost. Require the same complete archive structure as Panels imports
        // before decoding configuration or offering a restore preview.
        val entries = SafeZipReader.readEntriesFromBytes(
            archiveBytes = archive,
            maxEntries = MAX_ENTRIES,
            maxEntryBytes = 8_000_000,
            maxTotalUncompressedBytes = MAX_ARCHIVE_BYTES
        ) { entry ->
            val name = entry.name
            val allowed = name == MANIFEST || name == PAYLOAD ||
                assetPath.matches(name) || CustomCardBackupCodec.ENTRY_PATH_REGEX.matches(name)
            require(!entry.isDirectory && allowed) {
                "备份含有不支持的路径"
            }
            val limit = when {
                name == MANIFEST -> 128_000
                name == PAYLOAD -> 8_000_000
                CustomCardBackupCodec.ENTRY_PATH_REGEX.matches(name) -> CustomCardBackupCodec.MAX_CUSTOM_CARD_ARCHIVE_BYTES
                else -> MAX_ASSET_BYTES
            }
            require(entry.uncompressedSize in 0..limit.toLong()) { "备份内容超过安全大小限制" }
        }
        val manifestRaw = decodeStrictUtf8(requireNotNull(entries.remove(MANIFEST)) { "缺少备份清单" })
        checkConfigurationJsonEnvelope(manifestRaw)
        val manifest = json.decodeFromString<BackupManifest>(manifestRaw)
        require(manifest.format == "GlobalMinusOne" && manifest.version == 1) { "不支持此备份版本" }
        require(manifest.hashes.keys == entries.keys && PAYLOAD in entries) { "备份文件缺失或存在多余文件" }
        entries.forEach { (name, bytes) -> require(sha256(bytes) == manifest.hashes[name]) { "备份校验失败：$name" } }
        val raw = decodeStrictUtf8(requireNotNull(entries.remove(PAYLOAD)))
        checkConfigurationJsonEnvelope(raw)
        val stateObj = runCatching {
            json.parseToJsonElement(raw).jsonObject["state"] as? JsonObject
        }.getOrNull()
        val schemaVersion = ConfigurationCodec.validateStateSchemaVersion(stateObj)
        val decodedPayload = json.decodeFromString<NativeBackupPayload>(raw)
        val payload = decodedPayload.copy(
            state = ConfigurationCodec.migrateLegacyStateTree(decodedPayload.state, schemaVersion)
        )
        validatePayload(payload)
        val assets = entries.filterKeys { assetPath.matches(it) }
        val customCards = entries.filterKeys { CustomCardBackupCodec.ENTRY_PATH_REGEX.matches(it) }
        require(assets.keys == payload.assets.values.toSet()) { "资源清单不匹配" }
        assets.forEach { (name, bytes) -> require(name == "assets/${sha256(bytes)}.bin") { "资源摘要不符" } }
        require(customCards.keys == payload.customCardPackages.values.toSet()) { "自定义卡片清单不匹配" }
        customCards.forEach { (_, bytes) -> require(CustomCardFileOps.hasZipMagic(bytes)) { "自定义卡片归档无效" } }
        return DecodedNativeBackup(payload, assets, customCards)
    }

    /** Old JSON files replace configuration only; absent browser data must never mean clear it. */
    fun readCompatible(input: InputStream, currentBrowserLibrary: Map<String, BackupPreference>,
        currentBrowserSettings: Map<String, BackupPreference>): DecodedNativeBackup {
        val bytes = readBounded(input, MAX_ARCHIVE_BYTES)
        val start = if (bytes.size >= 3 && bytes[0] == 0xef.toByte() && bytes[1] == 0xbb.toByte() && bytes[2] == 0xbf.toByte()) 3 else 0
        val first = (start until bytes.size).firstOrNull { when (bytes[it].toInt()) { 9, 10, 13, 32 -> false; else -> true } }
        if (first == null || bytes[first] != '{'.code.toByte()) return readArchive(bytes)
        require(bytes.size <= 8_000_000) { "旧配置文件过大" }
        val raw = decodeStrictUtf8(bytes, start, bytes.size - start)
        checkConfigurationJsonEnvelope(raw)
        val rootObj = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
        require(rootObj != null && hasRecognizedLegacyStateFields(rootObj)) {
            "配置码缺少有效配置字段，未识别为负一屏配置"
        }
        val schemaVersion = ConfigurationCodec.validateStateSchemaVersion(rootObj)
        val state = ConfigurationCodec.migrateLegacyStateTree(
            json.decodeFromString<GlobalMinusOneState>(raw),
            schemaVersion
        )
        val payload = NativeBackupPayload(state, currentBrowserLibrary, currentBrowserSettings,
            warnings = listOf("旧格式仅配置，现有书签/历史/浏览器偏好保留；图片仅保留原引用，不包含图片文件。", "系统授权与小部件绑定不随旧配置文件迁移。"), configurationOnly = true)
        validatePayload(payload)
        return DecodedNativeBackup(payload, emptyMap())
    }

    fun hasRecognizedLegacyStateFields(rootObj: JsonObject): Boolean {
        val pages = rootObj["pages"]
        if (pages != null && pages !is JsonArray) return false
        val cards = rootObj["cards"]
        if (cards != null && cards !is JsonArray) return false
        val hasArray = pages is JsonArray || cards is JsonArray
        val objectKeys = listOf(
            "themeConfig", "triggerConfig", "advancedConfig",
            "suspensionBallConfig", "fileBrowserConfig", "screenAssistantConfig"
        )
        return hasArray || objectKeys.any { key -> rootObj[key] is JsonObject }
    }

    fun validateState(state: GlobalMinusOneState, snapshot: Boolean = false) {
        ConfigurationCodec.ensureSupportedSchemaVersion(state.schemaVersion)
        require(state.pages.isNotEmpty() && state.pages.size <= 1000 && state.currentPageIndex in state.pages.indices) { "页面配置无效" }
        require(state.pages.any { it.subPanelId.isEmpty() }) { "主面板至少需保留一页" }
        require(state.subPanels.size <= 64 && state.subPanels.all { it.id.isNotBlank() } &&
            state.subPanels.map { it.id }.distinct().size == state.subPanels.size) { "子面板配置无效" }
        val validSubPanelIds = state.subPanels.map { it.id }.toSet()
        require(state.pages.all { it.subPanelId.isEmpty() || it.subPanelId in validSubPanelIds }) { "子面板页面引用无效" }
        require(state.subPanelLibrary.size <= 64 && state.subPanelLibrary.all { it.id.isNotBlank() } &&
            state.subPanelLibrary.map { it.id }.distinct().size == state.subPanelLibrary.size) { "子面板仓库无效" }
        state.subPanelLibrary.forEach { validateComponentTrees(it.pages) }
        require(state.pages.all { it.id.isNotBlank() } && state.pages.map { it.id }.distinct().size == state.pages.size) { "页面 ID 无效" }
        require(state.advancedConfig.gridColumns in 8..64 && state.triggerConfig.minimumSwipeDistanceDp in 16..160) { "网格或触发设置无效" }
        require(state.fileBrowserConfig.roots.all { it.uri.isNotBlank() } && state.fileBrowserConfig.roots.map { it.uri }.distinct().size == state.fileBrowserConfig.roots.size) { "文件目录配置无效" }
        require(state.pages.all {
            it.gridColumnCount in 0..12 && it.gridRowCount in 0..24 && it.gridIconSizeDp in 0..192 &&
                it.gridItemGapDp in MIN_GRID_GAP_DP..MAX_GRID_GAP_DP &&
                (it.gridRowGapDp == ROW_GAP_INHERIT || it.gridRowGapDp in MIN_GRID_GAP_DP..MAX_GRID_GAP_DP)
        }) { "页面网格参数无效" }
        require(state.themeConfig.cardSpacingDp in MIN_CARD_SPACING_DP..MAX_CARD_SPACING_DP) { "主题卡片间距参数无效" }
        require(state.pages.flatMap { it.components.flattenComponents() }.all { it.containerIconSizeDp in 0..192 }) { "容器图标参数无效" }
        require(state.pages.flatMap { it.components.flattenComponents() }.all {
            it.containerItemGapDp in MIN_GRID_GAP_DP..MAX_GRID_GAP_DP &&
                (it.containerRowGapDp == ROW_GAP_INHERIT || it.containerRowGapDp in MIN_GRID_GAP_DP..MAX_GRID_GAP_DP) &&
                it.containerItemPaddingVerticalDp in 0..48 &&
                it.containerIconLabelGapDp in MIN_ICON_LABEL_GAP_DP..MAX_ICON_LABEL_GAP_DP
        }) { "容器纵向间距参数无效" }
        validateComponentTrees(state.pages)
        state.pages.forEach { page -> page.components.flattenComponents().forEach {
            require(it.w in 1..100_000 && it.h in 1..100_000 && it.x in 0..1_000_000 && it.y in 0..1_000_000) { "卡片尺寸或位置无效" }
        } }
        require(state.profiles.size <= 200 && state.profiles.map { it.id }.distinct().size == state.profiles.size) { "方案库无效" }
        if (snapshot) require(state.profiles.isEmpty()) { "方案快照不能嵌套方案库" }
        state.profiles.forEach { profile -> if (profile.stateJson.isNotBlank()) {
            checkConfigurationJsonEnvelope(profile.stateJson)
            val snapObj = runCatching { json.parseToJsonElement(profile.stateJson) as? JsonObject }.getOrNull()
            ConfigurationCodec.validateStateSchemaVersion(snapObj)
            validateState(json.decodeFromString(profile.stateJson), snapshot = true)
        } }
    }

    fun validatePayload(payload: NativeBackupPayload) {
        validateState(payload.state)
        validatePreferences(payload.browserLibrary, library = true)
        validatePreferences(payload.browserSettings, library = false)
        require(payload.assets.size <= 256 && payload.assets.all { it.key.length <= 8192 && assetPath.matches(it.value) }) { "资源引用无效" }
        require(payload.warnings.size <= 512 && payload.warnings.all { it.length <= 1000 }) { "警告清单过大" }
        require(payload.installationId.length <= 128) { "安装标识无效" }
        require(
            !payload.configurationOnly ||
                (payload.assets.isEmpty() && payload.customCardPackages.isEmpty() &&
                    payload.customCardStates.isEmpty() && payload.companionPreferences.isEmpty() &&
                    payload.aiSessionsJson.isBlank())
        ) {
            "旧配置不能携带备份资源"
        }
        require(payload.assets.keys.all { it in collectImageReferences(payload.state) }) { "资源不是配置引用的图片" }
        BackupPayloadConsistencyValidator.validate(payload)
        CustomCardBackupCodec.validatePayloadSection(payload)
        CompanionBackupRegistry.validateCompanionPrefs(payload.companionPreferences)
        CompanionBackupRegistry.validateAiSessionsJson(payload.aiSessionsJson)
    }

    fun validatePreferences(values: Map<String, BackupPreference>, library: Boolean) {
        require(values.size <= 256) { "浏览器设置过多" }
        values.forEach { (key, pref) ->
            require(key.length in 1..256 && pref.value.length <= 512_000 && pref.values.size <= 1000) { "浏览器设置过大" }
            when (pref.type) {
                "string" -> Unit
                "boolean" -> require(pref.value == "true" || pref.value == "false")
                "int" -> require(pref.value.toIntOrNull() != null)
                "long" -> require(pref.value.toLongOrNull() != null)
                "float" -> require(pref.value.toFloatOrNull()?.isFinite() == true)
                "set" -> require(pref.values.all { it.length <= 8192 })
                else -> error("不支持的浏览器设置类型")
            }
            if (library && key in setOf("bookmarks", "history")) {
                require(pref.type == "string") { "浏览器记录类型无效" }
                checkConfigurationJsonEnvelope(pref.value)
                val array = json.parseToJsonElement(pref.value) as? JsonArray ?: error("浏览器记录无效")
                require(array.size <= 100) { "浏览器记录过多" }
                array.forEach { item ->
                    val obj = item as? JsonObject ?: error("浏览器记录无效")
                    val url = obj["url"] as? JsonPrimitive
                    val title = obj["title"] as? JsonPrimitive
                    require(url != null && url.isString && title != null && title.isString) { "浏览器记录字段无效" }
                }
            }
            if (!library) {
                val expected = when (key) {
                    "search_engine" -> "string"
                    "night_mode", "ad_block", "bottom_bar", "no_image" -> "boolean"
                    "reader_font_sp" -> "int"
                    "window_width_fraction", "window_height_fraction", "window_x_fraction", "window_y_fraction" -> "float"
                    else -> null
                }
                require(expected == null || pref.type == expected) { "浏览器设置类型无效：$key" }
            }
        }
    }

    fun collectImageReferences(state: GlobalMinusOneState): Set<String> {
        val refs = linkedSetOf<String>()
        mapImages(state) { it.also { value -> if (value.isNotBlank()) refs += value } }
        return refs
    }

    /** Explicit image fields only. Intent strings, commands and arbitrary text are never rewritten. */
    fun mapImages(state: GlobalMinusOneState, transform: (String) -> String): GlobalMinusOneState {
        fun components(items: List<ComponentItem>): List<ComponentItem> = items.map { item -> item.copy(
            iconUri = transform(item.iconUri), imageUri = transform(item.imageUri),
            photoCubeUris = item.photoCubeUris.map(transform), containerComponents = components(item.containerComponents)) }
        return state.copy(themeConfig = state.themeConfig.copy(bgImageUri = transform(state.themeConfig.bgImageUri)),
            pages = state.pages.map { it.copy(bgImageUri = transform(it.bgImageUri), components = components(it.components)) },
            subPanelLibrary = state.subPanelLibrary.map { tpl -> tpl.copy(pages = tpl.pages.map {
                it.copy(bgImageUri = transform(it.bgImageUri), components = components(it.components)) }) },
            appAppearanceOverrides = state.appAppearanceOverrides.mapValues { (_, value) -> value.copy(iconUri = transform(value.iconUri)) },
            cards = state.cards.map { it.copy(customImageUri = it.customImageUri?.let(transform)) },
            profiles = state.profiles.map { profile -> if (profile.stateJson.isBlank()) profile else profile.copy(
                stateJson = json.encodeToString(mapImages(json.decodeFromString(profile.stateJson), transform))) })
    }

    /** Widget host IDs and URI grants belong to an installation; preserve cards for rebinding. */
    fun verifiedWidgetBindings(state: GlobalMinusOneState, isValid: (BoundWidgetInfo) -> Boolean): GlobalMinusOneState {
        val bindings = state.boundWidgets.filter(isValid)
        val validIds = bindings.map { it.appWidgetId }.toSet()
        fun components(items: List<ComponentItem>): List<ComponentItem> = items.map { it.copy(widgetId = it.widgetId.takeIf { id -> id in validIds } ?: -1,
            containerComponents = components(it.containerComponents)) }
        return state.copy(editMode = false, selectedComponentId = null, boundWidgets = bindings,
            pages = state.pages.map { it.copy(components = components(it.components)) }, cards = state.cards.map { it.copy(widgetId = it.widgetId?.takeIf { id -> id in validIds }) },
            profiles = state.profiles.map { if (it.stateJson.isBlank()) it else it.copy(
                stateJson = json.encodeToString(verifiedWidgetBindings(json.decodeFromString(it.stateJson), isValid))) })
    }
}
