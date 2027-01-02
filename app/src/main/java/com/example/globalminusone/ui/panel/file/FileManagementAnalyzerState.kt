package com.example.globalminusone.ui.panel.file

import androidx.compose.runtime.mutableStateOf
import com.example.globalminusone.system.file.DuplicateFileGroup
import com.example.globalminusone.system.file.FileCategory
import com.example.globalminusone.system.file.FileScanResult
import com.example.globalminusone.system.file.FileSearchResult

/** Results and selections belong to one directory, independently of inspector/editor drafts. */
internal data class FileManagementSearchOwner(val rootKey: String?, val query: String, val category: FileCategory)

internal class FileManagementAnalyzerState {
    var rootKey: String? = null
        private set
    val statistics = mutableStateOf<FileScanResult?>(null)
    val duplicateGroups = mutableStateOf<List<DuplicateFileGroup>?>(null)
    val duplicateTruncated = mutableStateOf(false)
    val duplicateTruncationReasons = mutableStateOf<List<String>>(emptyList())
    val results = mutableStateOf<FileSearchResult?>(null)
    val query = mutableStateOf("")
    val category = mutableStateOf(FileCategory.ALL)

    fun updateQuery(value: String) {
        if (query.value == value) return
        query.value = value
        invalidateSearch()
    }

    fun updateCategory(value: FileCategory) {
        if (category.value == value) return
        category.value = value
        invalidateSearch()
    }

    fun searchOwner() = FileManagementSearchOwner(rootKey, query.value.trim(), category.value)

    fun publishSearch(owner: FileManagementSearchOwner, value: FileSearchResult) {
        if (owner != searchOwner()) return
        val distinctEntries = deduplicateAnalyzerEntries(value.entries)
        results.value = if (distinctEntries.size == value.entries.size) value else value.copy(entries = distinctEntries)
    }

    fun appendSearch(owner: FileManagementSearchOwner, next: FileSearchResult) {
        if (owner != searchOwner()) return
        val existing = results.value ?: run {
            publishSearch(owner, next)
            return
        }
        val merged = deduplicateAnalyzerEntries(existing.entries + next.entries)
        results.value = next.copy(entries = merged)
    }

    private fun invalidateSearch() {
        results.value = null
        selected.value = emptySet()
        selecting.value = false
    }
    val selected = mutableStateOf<Set<String>>(emptySet())
    val selecting = mutableStateOf(false)

    fun bindRoot(key: String?) {
        if (rootKey == key) return
        rootKey = key
        invalidate()
    }

    fun publishDuplicateScan(scan: com.example.globalminusone.system.file.DuplicateScanResult?) {
        duplicateGroups.value = scan?.groups
        duplicateTruncated.value = scan?.truncated == true
        duplicateTruncationReasons.value = scan?.truncationReasons.orEmpty()
    }

    fun invalidate() {
        statistics.value = null
        duplicateGroups.value = null
        duplicateTruncated.value = false
        duplicateTruncationReasons.value = emptyList()
        results.value = null
        selected.value = emptySet()
        selecting.value = false
    }
}
