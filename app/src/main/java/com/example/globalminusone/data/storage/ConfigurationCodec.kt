package com.example.globalminusone.data.storage

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import com.example.globalminusone.data.CURRENT_STATE_SCHEMA_VERSION
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.operations.checkConfigurationJsonEnvelope
import com.example.globalminusone.data.migrateLegacyRowGapSentinels
import com.example.globalminusone.data.policy.normalizedPanelGeometry
import com.example.globalminusone.data.operations.validateComponentTrees

/** Thrown when a persisted or imported configuration declares a schema newer than supported. */
internal class UnsupportedFutureSchemaException(val schemaVersion: Int, message: String) :
    IllegalArgumentException(message)

/** Configuration wire format and validation shared by persistence, import and restore. */
internal object ConfigurationCodec {
    // Reused by the section encoder so persisted fragments follow this exact v5 wire format.
    internal val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    private val prettyJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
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

    internal fun migrateLegacyStateTree(state: GlobalMinusOneState, outerSchemaVersion: Int): GlobalMinusOneState {
        val migratedRoot = if (outerSchemaVersion < CURRENT_STATE_SCHEMA_VERSION) {
            state.migrateLegacyRowGapSentinels()
        } else {
            state
        }
        var profileChanged = false
        val migratedProfiles = migratedRoot.profiles.map { profile ->
            val snapObj = if (profile.stateJson.isBlank()) null else {
                runCatching { json.parseToJsonElement(profile.stateJson) as? JsonObject }.getOrNull()
            }
            if (snapObj == null) {
                profile
            } else {
                // Isolate corrupt or higher-schema inactive profiles so cold-start home layout stays intact.
                runCatching {
                    val snapVer = validateStateSchemaVersion(snapObj)
                    if (snapVer < CURRENT_STATE_SCHEMA_VERSION) {
                        val snap = json.decodeFromString<GlobalMinusOneState>(profile.stateJson).migrateLegacyRowGapSentinels()
                        profileChanged = true
                        profile.copy(stateJson = encode(snap))
                    } else {
                        profile
                    }
                }.getOrDefault(profile)
            }
        }
        return if (profileChanged) migratedRoot.copy(profiles = migratedProfiles) else migratedRoot
    }

    fun decodeValidatedState(raw: String): GlobalMinusOneState {
        checkConfigurationJsonEnvelope(raw)
        val rootObj = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
        val schemaVersion = validateStateSchemaVersion(rootObj)
        val parsed = migrateLegacyStateTree(json.decodeFromString<GlobalMinusOneState>(raw), schemaVersion)
        require(parsed.advancedConfig.gridColumns in 8..64) { "网格列数必须在 8 到 64 之间" }
        require(parsed.pages.isNotEmpty()) { "配置必须至少包含一页" }
        require(parsed.currentPageIndex in parsed.pages.indices) { "当前页面下标无效" }
        require(parsed.triggerConfig.minimumSwipeDistanceDp in 16..160) { "最小滑动距离必须在 16 到 160 dp 之间" }
        val directoryUris = parsed.fileBrowserConfig.roots.map { it.uri }
        require(directoryUris.all { it.isNotBlank() }) { "文件目录地址不能为空" }
        require(directoryUris.distinct().size == directoryUris.size) { "文件目录地址不能重复" }
        validateComponentTrees(parsed.pages)
        val bounded = parsed.copy(
            themeConfig = parsed.themeConfig.normalizedPanelGeometry(),
            triggerConfig = parsed.triggerConfig.copy(
                sidePullHorizontalOffsetDp = parsed.triggerConfig.sidePullHorizontalOffsetDp.coerceIn(-1, 160)
            )
        )
        // A process restart never resumes an unconfirmed editing gesture/session.
        return bounded.copy(editMode = false, selectedComponentId = null)
    }
}
