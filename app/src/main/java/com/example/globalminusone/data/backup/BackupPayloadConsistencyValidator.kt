package com.example.globalminusone.data.backup

internal object BackupPayloadConsistencyValidator {
    private val validModes = setOf(
        BackupExportMode.FULL.name,
        BackupExportMode.SELECTED_PAGES.name,
        BackupExportMode.SETTINGS_ONLY.name
    )

    fun validate(payload: NativeBackupPayload) {
        val summary = payload.exportSummary ?: return
        require(summary.exportMode in validModes) { "备份导出模式标记无效：${summary.exportMode}" }
        require(!(payload.configurationOnly && summary.exportMode == BackupExportMode.FULL.name)) {
            "备份模式冲突：configurationOnly 不能标记为完整备份"
        }
        when (summary.exportMode) {
            BackupExportMode.SETTINGS_ONLY.name -> validateSettingsOnly(payload, summary)
            BackupExportMode.SELECTED_PAGES.name -> validateSelectedPages(payload, summary)
        }
        if (summary.includesBrowserData == false) {
            require(payload.browserLibrary.isEmpty() && payload.browserSettings.isEmpty()) {
                "备份清单声明不含浏览器数据，但负载中存在浏览器记录"
            }
        }
        if (summary.includesProfiles == false) {
            require(payload.state.profiles.isEmpty()) {
                "备份清单声明不含方案数据，但负载中存在方案列表"
            }
        }
    }

    private fun validateSettingsOnly(payload: NativeBackupPayload, summary: BackupSourceSummary) {
        require(summary.includesBrowserData != true && summary.includesProfiles != true) {
            "设置模板模式不能声明包含浏览器或方案数据"
        }
        val emptyPayload = payload.browserLibrary.isEmpty() &&
            payload.browserSettings.isEmpty() &&
            payload.state.profiles.isEmpty() &&
            payload.assets.isEmpty() &&
            payload.customCardPackages.isEmpty() &&
            payload.customCardStates.isEmpty() &&
            payload.companionPreferences.isEmpty() &&
            payload.aiSessionsJson.isBlank()
        require(emptyPayload) { "设置模板备份包中存在超出范围的模块数据" }
    }

    private fun validateSelectedPages(payload: NativeBackupPayload, summary: BackupSourceSummary) {
        require(summary.includesBrowserData != true && summary.includesProfiles != true) {
            "选页备份模式不能声明包含浏览器或方案数据"
        }
        val valid = payload.browserLibrary.isEmpty() &&
            payload.browserSettings.isEmpty() &&
            payload.state.profiles.isEmpty() &&
            payload.companionPreferences.isEmpty() &&
            payload.aiSessionsJson.isBlank()
        require(valid) { "选页备份包中存在未授权的浏览器或方案数据" }
    }
}
