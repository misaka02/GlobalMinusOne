package com.example.globalminusone.data.agent

/**
 * Compile-time-only metadata annotation on settings fields (`@Retention(SOURCE)` -> 0 DEX bytes).
 * `tools/dev-toolkit/generate_catalog_tsv.py` scans these annotations + `catalog_manifest.json`
 * to deterministically regenerate `app/src/main/resources/gmo_catalog/catalog.tsv`.
 */
@Target(AnnotationTarget.PROPERTY, AnnotationTarget.VALUE_PARAMETER)
@Retention(AnnotationRetention.SOURCE)
annotation class SettingMeta(
    val section: String,
    val title: String,
    val desc: String,
    val kind: Char = 'R',
    val min: Float = 0f,
    val max: Float = 0f,
    val enumCode: String = "",
    val permission: String = "",
    val typeOverride: String = "",
    val rangeOverride: String = "",
    val searchId: String = "",
    val searchTarget: String = "",
    val searchGroup: String = "",
    val searchCategory: String = "",
    val searchSubtitle: String = "",
    val searchKeywords: String = ""
)
