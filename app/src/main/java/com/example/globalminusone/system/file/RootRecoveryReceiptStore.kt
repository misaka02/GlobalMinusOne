package com.example.globalminusone.system.file

import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal object RootRecoveryReceiptStore {
    const val MAX_PERSISTED_RECORDS = 16
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun load(file: File): List<RootRecoveryRecord> {
        if (!file.isFile || file.length() > 131_072L) return emptyList()
        return try {
            val raw = file.readText(Charsets.UTF_8)
            json.decodeFromString<List<RootRecoveryRecord>>(raw).takeLast(MAX_PERSISTED_RECORDS)
        } catch (err: IOException) {
            logReceiptFailure("ROOT_RECEIPT_LOAD_FAIL", file, err)
            emptyList()
        } catch (err: SerializationException) {
            logReceiptFailure("ROOT_RECEIPT_CORRUPT", file, err)
            emptyList()
        } catch (err: IllegalArgumentException) {
            logReceiptFailure("ROOT_RECEIPT_CORRUPT", file, err)
            emptyList()
        }
    }

    fun saveAtomic(file: File, records: List<RootRecoveryRecord>) {
        val trimmed = records.takeLast(MAX_PERSISTED_RECORDS)
        val parent = file.parentFile ?: return
        if (!parent.isDirectory && !parent.mkdirs()) return
        val tmp = File(parent, "${file.name}.tmp")
        val bytes = json.encodeToString(trimmed).toByteArray(Charsets.UTF_8)
        try {
            tmp.outputStream().use {
                it.write(bytes)
                it.fd.sync()
            }
            try {
                Files.move(
                    tmp.toPath(),
                    file.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (err: IOException) {
            // Preserve previous receipt file if atomic write fails.
            logReceiptFailure("ROOT_RECEIPT_SAVE_FAIL", file, err)
        } finally {
            tmp.delete()
        }
    }

    private fun logReceiptFailure(code: String, file: File, err: Exception) {
        AppRuntimeLogStore.warn(
            RuntimeLogCategory.FILE,
            code,
            "${file.name}: ${err.javaClass.simpleName}: ${err.message.orEmpty().take(80)}"
        )
    }
}
