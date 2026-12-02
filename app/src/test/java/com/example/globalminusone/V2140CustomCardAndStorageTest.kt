package com.example.globalminusone

import android.content.SharedPreferences
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.customcard.BuiltInCustomCardTemplates
import com.example.globalminusone.data.customcard.CustomCardManifest
import com.example.globalminusone.data.customcard.CustomCardManifestValidator
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.CustomCardPropField
import com.example.globalminusone.data.customcard.CustomCardRuntime
import com.example.globalminusone.data.customcard.DeclarativeCardSpec
import com.example.globalminusone.data.customcard.DeclarativeEvalContext
import com.example.globalminusone.data.customcard.DeclarativeNode
import com.example.globalminusone.data.customcard.DeclarativeSpecValidator
import com.example.globalminusone.data.customcard.DeclarativeTemplateEvaluator
import com.example.globalminusone.data.storage.ConfigurationCodec
import com.example.globalminusone.data.storage.ConfigurationStore
import com.example.globalminusone.system.customcard.CustomCardHostGateway
import com.example.globalminusone.system.customcard.CustomCardNetworkSecurity
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.URL
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V2140CustomCardAndStorageTest {

    private class LocalMemoryPrefs : SharedPreferences {
        private val lock = Any()
        private val map = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = synchronized(lock) { map.toMutableMap() }
        override fun getString(key: String?, defValue: String?): String? =
            synchronized(lock) { map[key] as? String ?: defValue }
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            synchronized(lock) {
                @Suppress("UNCHECKED_CAST")
                (map[key] as? Set<String>)?.toMutableSet() ?: defValues
            }
        override fun getInt(key: String?, defValue: Int): Int = synchronized(lock) { map[key] as? Int ?: defValue }
        override fun getLong(key: String?, defValue: Long): Long = synchronized(lock) { map[key] as? Long ?: defValue }
        override fun getFloat(key: String?, defValue: Float): Float = synchronized(lock) { map[key] as? Float ?: defValue }
        override fun getBoolean(key: String?, defValue: Boolean): Boolean =
            synchronized(lock) { map[key] as? Boolean ?: defValue }
        override fun contains(key: String?): Boolean = synchronized(lock) { map.containsKey(key) }
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private var clearAll = false
            override fun putString(key: String?, value: String?) = put(key, value)
            override fun putStringSet(key: String?, values: MutableSet<String>?) = put(key, values?.toSet())
            override fun putInt(key: String?, value: Int) = put(key, value)
            override fun putLong(key: String?, value: Long) = put(key, value)
            override fun putFloat(key: String?, value: Float) = put(key, value)
            override fun putBoolean(key: String?, value: Boolean) = put(key, value)
            override fun remove(key: String?) = put(key, null)
            override fun clear(): SharedPreferences.Editor = apply { clearAll = true }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() = synchronized(lock) {
                if (clearAll) map.clear()
                pending.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
            }
            private fun put(key: String?, value: Any?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
        }
    }

    private fun withLocalTempDir(block: (File) -> Unit) {
        val dir = File("build/tmp/test-v2140-${UUID.randomUUID()}")
        assertTrue(dir.mkdirs())
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun restoreRawRollbackDoesNotClearAsyncPersistenceError() {
        withLocalTempDir { dir ->
            val stateFile = File(dir, "state_v5.json")
            val commitNotifications = AtomicInteger(0)
            val store = ConfigurationStore(
                prefs = LocalMemoryPrefs(),
                stateFile = stateFile,
                debounceMs = 0L,
                onAsyncWriteCommitted = { commitNotifications.incrementAndGet() }
            )
            val baseline = ConfigurationCodec.encode(GlobalMinusOneState())
            assertTrue(store.restoreRaw(baseline))
            assertEquals(0, commitNotifications.get())

            assertTrue(store.commitState(GlobalMinusOneState()))
            assertEquals(1, commitNotifications.get())
        }
    }

    @Test
    fun manifestValidatorRejectsDangerousAndMalformedDefinitions() {
        val badManifest = CustomCardManifest(
            schemaVersion = 2,
            id = "../Escape",
            name = " ",
            entry = "../secret.json",
            defaultW = 2,
            defaultH = 60,
            minRefreshSec = -1,
            permissions = listOf("shell", "root", "network"),
            allowedDomains = listOf("*.github.com", "127.0.0.1", "localhost"),
            propsSchema = listOf(CustomCardPropField("bad-key", "A"), CustomCardPropField("good_key", "B"))
        )
        val errors = CustomCardManifestValidator.validate(badManifest)
        assertTrue(errors.any { it.contains("schemaVersion") })
        assertTrue(errors.any { it.contains("id") })
        assertTrue(errors.any { it.contains("名称") })
        assertTrue(errors.any { it.contains("入口文件名") })
        assertTrue(errors.any { it.contains("shell") })
        assertTrue(errors.any { it.contains("root") })
        assertTrue(errors.any { it.contains("白名单域名") })

        val missingDomains = CustomCardManifest(
            id = "sample.valid.id",
            name = "Valid",
            permissions = listOf("network")
        )
        assertTrue(CustomCardManifestValidator.validate(missingDomains).any { it.contains("allowedDomains") })

        val missingPerm = CustomCardManifest(
            id = "sample.valid.id2",
            name = "Valid2",
            allowedDomains = listOf("api.github.com")
        )
        assertTrue(CustomCardManifestValidator.validate(missingPerm).any { it.contains("network") })
    }

    @Test
    fun packageStoreImportsSingleJsonAndZipAndRejectsZipSlip() {
        withLocalTempDir { dir ->
            val store = CustomCardPackageStore.forAppFilesDir(dir)
            val tpl = BuiltInCustomCardTemplates.all.first()
            val stagedJson = store.inspectPackage(tpl.rawContent.toByteArray(Charsets.UTF_8), tpl.fileName).getOrThrow()
            val installed = store.commitImport(stagedJson).getOrThrow()
            assertEquals(tpl.id, installed.manifest.id)
            assertTrue(store.listInstalled().any { it.manifest.id == tpl.id })
            assertNotNull(store.loadCard(tpl.id)?.spec)

            assertTrue(store.setEnabled(tpl.id, false))
            assertFalse(store.loadCard(tpl.id)!!.record.meta.enabled)

            val goodZip = buildZip(
                "manifest.json" to """
                    {
                      "schemaVersion": 1,
                      "id": "demo.zip.card",
                      "name": "Zip 测试卡片",
                      "runtime": "DECLARATIVE",
                      "entry": "ui/card.json"
                    }
                """.trimIndent().toByteArray(Charsets.UTF_8),
                "ui/card.json" to """
                    {"body": [{"type": "text", "text": "Hello Zip"}]}
                """.trimIndent().toByteArray(Charsets.UTF_8)
            )
            val stagedZip = store.inspectPackage(goodZip, "demo.gmocard.zip").getOrThrow()
            store.commitImport(stagedZip).getOrThrow()
            assertEquals("Hello Zip", store.loadCard("demo.zip.card")?.spec?.body?.firstOrNull()?.text)

            val slipZip = buildZip(
                "../evil.txt" to "pwn".toByteArray(Charsets.UTF_8),
                "manifest.json" to "{}".toByteArray(Charsets.UTF_8)
            )
            assertTrue(store.inspectPackage(slipZip, "evil.gmocard.zip").isFailure)

            assertTrue(store.deleteCard("demo.zip.card"))
            assertNull(store.loadCard("demo.zip.card"))
        }
    }

    @Test
    fun packageStoreIsolatesKvStorageAndEnforcesQuota() {
        withLocalTempDir { dir ->
            val store = CustomCardPackageStore.forAppFilesDir(dir)
            val tpl = BuiltInCustomCardTemplates.all[1]
            val staged = store.inspectPackage(tpl.rawContent.toByteArray(Charsets.UTF_8), tpl.fileName).getOrThrow()
            store.commitImport(staged).getOrThrow()

            assertTrue(store.writeStorage(tpl.id, mapOf("count" to "42", "note" to "ok")).isSuccess)
            assertEquals("42", store.readStorage(tpl.id)["count"])

            // Upgrading the same card ID preserves private storage.
            val upgraded = store.inspectPackage(tpl.rawContent.toByteArray(Charsets.UTF_8), tpl.fileName).getOrThrow()
            store.commitImport(upgraded).getOrThrow()
            assertEquals("42", store.readStorage(tpl.id)["count"])

            val oversized = mapOf("blob" to "x".repeat(CustomCardPackageStore.MAX_STORAGE_BYTES + 128))
            assertTrue(store.writeStorage(tpl.id, oversized).isFailure)
        }
    }

    @Test
    fun builtInSampleTemplatesAllValidateAndImportCleanly() {
        withLocalTempDir { dir ->
            val store = CustomCardPackageStore.forAppFilesDir(dir)
            assertEquals(3, BuiltInCustomCardTemplates.declarative.size)
            for (tpl in BuiltInCustomCardTemplates.declarative) {
                val staged = store.inspectPackage(tpl.rawContent.toByteArray(Charsets.UTF_8), tpl.fileName).getOrThrow()
                assertEquals(CustomCardRuntime.DECLARATIVE, staged.manifest.runtime)
                assertTrue(CustomCardManifestValidator.validate(staged.manifest).isEmpty())
                store.commitImport(staged).getOrThrow()
                val loaded = store.loadCard(tpl.id)
                assertNotNull(loaded?.spec)
            }
        }
    }

    @Test
    fun declarativeEvaluatorResolvesPropsStorageHostAndNestedData() {
        val manifest = CustomCardManifest(
            id = "demo.eval",
            name = "Eval",
            propsSchema = listOf(CustomCardPropField("repo", "Repo", "owner/name"))
        )
        val props = DeclarativeTemplateEvaluator.mergeProps(
            manifest,
            DeclarativeTemplateEvaluator.encodeProps(mapOf("repo" to "misaka02/GlobalMinusOne", "old_secret" to "leak"))
        )
        assertFalse(props.containsKey("old_secret"))
        val data = Json.parseToJsonElement(
            """{"stats":[{"value":"99"},{"value":"42"}],"pct":64,"nested":{"ok":true}}"""
        )
        val ctx = DeclarativeEvalContext(
            props = props,
            storage = mapOf("count" to "7"),
            host = mapOf("battery" to "88"),
            data = data
        )
        val rendered = DeclarativeTemplateEvaluator.renderText(
            "{{props.repo}}|{{storage.count}}|{{host.battery}}|{{data.stats.1.value}}|{{data.nested.ok}}",
            ctx
        )
        assertEquals("misaka02/GlobalMinusOne|7|88|42|true", rendered)
        assertEquals(0.64f, DeclarativeTemplateEvaluator.resolveProgress("{{data.pct}}", ctx), 0.001f)
        assertEquals(1, DeclarativeTemplateEvaluator.resolveList("data.stats", ctx, maxItems = 1).size)
    }

    @Test
    fun hostGatewayEnforcesHttpsWhitelistAndBlocksSsrfAddresses() {
        val manifest = CustomCardManifest(
            id = "demo.net",
            name = "Net",
            permissions = listOf("network"),
            allowedDomains = listOf("api.github.com")
        )
        assertTrue(
            CustomCardHostGateway.validateHttpsUrlForCard(
                "https://api.github.com/repos/misaka02/GlobalMinusOne",
                manifest
            ).isSuccess
        )
        assertTrue(CustomCardHostGateway.validateHttpsUrlForCard("http://api.github.com/a", manifest).isFailure)
        assertTrue(CustomCardHostGateway.validateHttpsUrlForCard("https://evil.example.com/a", manifest).isFailure)
        assertTrue(CustomCardHostGateway.validateHttpsUrlForCard("https://user:pass@api.github.com/a", manifest).isFailure)

        val blockedIps = listOf(
            "127.0.0.1", "10.0.0.1", "172.16.0.5", "192.168.1.1",
            "169.254.169.254", "100.64.0.1", "0.0.0.0", "::1", "fc00::1", "fe80::1", "::ffff:127.0.0.1"
        )
        blockedIps.forEach { ip ->
            assertTrue("Expected SSRF block for $ip", CustomCardHostGateway.isDisallowedAddress(InetAddress.getByName(ip)))
        }
        assertFalse(CustomCardHostGateway.isDisallowedAddress(InetAddress.getByName("1.1.1.1")))

        val state = GlobalMinusOneState(
            pages = listOf(
                PageConfig(
                    id = "p1",
                    name = "首页",
                    components = listOf(
                        ComponentItem(
                            type = ComponentType.CUSTOM_CARD,
                            title = "GitHub",
                            customCardId = "sample.github.repo",
                            customCardPropsJson = "{\"repo\":\"misaka02/GlobalMinusOne\"}"
                        )
                    )
                )
            )
        )
        val decoded = ConfigurationCodec.decodeValidatedState(ConfigurationCodec.encode(state))
        val comp = decoded.pages.first().components.first()
        assertEquals(ComponentType.CUSTOM_CARD, comp.type)
        assertEquals("sample.github.repo", comp.customCardId)
        assertTrue(comp.customCardPropsJson.contains("GlobalMinusOne"))
    }

    @Test
    fun qodoR1SecurityAndReliabilityGuardsAreEnforced() {
        withLocalTempDir { dir ->
            val store = CustomCardPackageStore.forAppFilesDir(dir)

            // Reject reserved entry filename (`manifest.json` / `meta.json` / `storage.json`)
            val reservedSingle = """
                {
                  "manifest": {"schemaVersion": 1, "id": "bad.entry.card", "name": "Bad", "entry": "manifest.json"},
                  "spec": {"body": [{"type": "text", "text": "x"}]}
                }
            """.trimIndent().toByteArray(Charsets.UTF_8)
            assertTrue(store.inspectPackage(reservedSingle, "bad.gmocard.json").isFailure)

            val reservedZip = buildZip(
                "manifest.json" to """{"schemaVersion":1,"id":"bad.zip.meta","name":"Z"}""".toByteArray(Charsets.UTF_8),
                "card.json" to """{"body":[{"type":"text","text":"ok"}]}""".toByteArray(Charsets.UTF_8),
                "meta.json" to """{"enabled":false}""".toByteArray(Charsets.UTF_8)
            )
            assertTrue(store.inspectPackage(reservedZip, "bad.gmocard.zip").isFailure)

            // Reject deeply nested declarative layout (> 6 levels) & oversized tree (> 80 nodes)
            var deepNode = DeclarativeNode(type = "text", text = "leaf")
            repeat(7) { deepNode = DeclarativeNode(type = "column", children = listOf(deepNode)) }
            assertTrue(runCatching { DeclarativeSpecValidator.validate(DeclarativeCardSpec(body = listOf(deepNode))) }.isFailure)

            val wideNodes = List(81) { DeclarativeNode(type = "text", text = "n$it") }
            assertTrue(runCatching { DeclarativeSpecValidator.validate(DeclarativeCardSpec(body = wideNodes)) }.isFailure)

            // Verify pinned IP URL formatting preserves IPv4/IPv6 brackets and path+query
            val origUrl = URL("https://api.github.com/repos/a/b?per_page=5")
            assertEquals(
                "https://140.82.121.6/repos/a/b?per_page=5",
                CustomCardNetworkSecurity.buildPinnedIpUrl(origUrl, InetAddress.getByName("140.82.121.6")).toString()
            )
            assertEquals(
                "https://[2606:4700:4700:0:0:0:0:1111]/repos/a/b?per_page=5",
                CustomCardNetworkSecurity.buildPinnedIpUrl(origUrl, InetAddress.getByName("2606:4700:4700::1111")).toString()
            )
        }
    }

    private fun buildZip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            for ((name, bytes) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return out.toByteArray()
    }
}
