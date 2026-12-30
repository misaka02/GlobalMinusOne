package com.example.globalminusone.system.file

import com.example.globalminusone.system.privilege.RootWritePolicy

internal const val MAX_EDIT_TEXT_BYTES = com.example.globalminusone.data.policy.MAX_EDIT_TEXT_BYTES
typealias EditableFileText = com.example.globalminusone.data.policy.EditableFileText

internal fun textFingerprint(bytes: ByteArray): String =
    com.example.globalminusone.data.policy.textFingerprint(bytes)

internal fun requireUnchangedText(bytes: ByteArray, expectedFingerprint: String) =
    com.example.globalminusone.data.policy.requireUnchangedText(bytes, expectedFingerprint)

internal fun decodeEditableText(bytes: ByteArray): EditableFileText =
    com.example.globalminusone.data.policy.decodeEditableText(bytes)

internal fun editableTextBytes(text: String): ByteArray =
    com.example.globalminusone.data.policy.editableTextBytes(text)

internal fun supportsTextEditing(entry: BrowserEntry): Boolean {
    if (entry.isDirectory) return false
    if (entry.location.rootAccess) return entry.location.path?.let { RootWritePolicy.refusal(it) == null } == true
    return entry.mimeType.startsWith("text/") || entry.mimeType in setOf("application/json", "application/xml", "application/javascript") ||
        entry.name.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT) in
        setOf("txt", "md", "json", "csv", "xml", "html", "htm", "log", "ini", "conf", "yaml", "yml", "css", "js", "kt", "java", "sh", "sql")
}
