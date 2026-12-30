package com.example.globalminusone.data

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import java.util.UUID

/** 配置文件方案元数据 */
@Immutable
@Serializable
data class ConfigProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val author: String = "默认",
    val description: String = "",
    val updatedAt: Long = System.currentTimeMillis(),
    val stateJson: String = ""
)

/** 待办事项 */
@Immutable
@Serializable
data class TodoItem(
    val id: String = UUID.randomUUID().toString(),
    val content: String,
    val done: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

/** 剪贴板记录 */
@Immutable
@Serializable
data class ClipboardRecord(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val pinned: Boolean = false,
    val timestamp: Long = System.currentTimeMillis()
)

/**
 * 绑定的小部件信息
 */
@Immutable
@Serializable
data class BoundWidgetInfo(
    val appWidgetId: Int,
    val providerPackage: String,
    val providerClass: String,
    val label: String,
    val heightDp: Int = 180
)

/** 应用自定义显示名称与图标覆盖 */
@Immutable
@Serializable
data class AppAppearanceOverride(
    val displayName: String = "",
    val iconUri: String = ""
)
