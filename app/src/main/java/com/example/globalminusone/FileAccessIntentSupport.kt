package com.example.globalminusone

import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.example.globalminusone.data.customcard.PanelCustomCardImportTarget
import com.example.globalminusone.system.ai.AiCaptureReturnTarget
import com.example.globalminusone.system.ai.ScreenCaptureAiBridge
import com.example.globalminusone.system.file.PanelFileBrowser

internal fun isOneShotPanelImportAction(action: String?): Boolean =
    action == FileAccessActivity.ACTION_PICK_CUSTOM_CARD_FILE ||
        action == FileAccessActivity.ACTION_PICK_BACKUP_PAGE_FILE

internal fun isAiAttachmentPickAction(action: String?): Boolean =
    action == FileAccessActivity.ACTION_PICK_AI_IMAGE ||
        action == FileAccessActivity.ACTION_PICK_AI_FILE

internal fun readAiCaptureReturnTarget(intent: Intent): AiCaptureReturnTarget =
    AiCaptureReturnTarget.entries.firstOrNull {
        it.name == intent.getStringExtra(FileAccessActivity.EXTRA_AI_RETURN_TARGET)
    } ?: AiCaptureReturnTarget.SETTINGS_AI

internal fun dispatchAiAttachmentPickCompletion(
    context: Context,
    target: AiCaptureReturnTarget,
    toast: String
) {
    if (toast.isNotBlank()) {
        Toast.makeText(context.applicationContext, toast, Toast.LENGTH_SHORT).show()
    }
    when (target) {
        AiCaptureReturnTarget.PANEL_AI_POD -> {
            ScreenCaptureAiBridge.requestReopenPanelPod()
            PanelFileBrowser.completeAccess(context, "", returnToBrowser = false)
        }
        AiCaptureReturnTarget.PANEL_SUB_AI -> {
            PanelFileBrowser.completeAccess(context, "", returnToBrowser = false)
        }
        AiCaptureReturnTarget.SETTINGS_AI,
        AiCaptureReturnTarget.NONE -> Unit
    }
}

internal fun readCustomCardImportTarget(intent: Intent): PanelCustomCardImportTarget {
    val gc = intent.getIntExtra("target_grid_col", -1)
    val gr = intent.getIntExtra("target_grid_row", -1)
    return PanelCustomCardImportTarget(
        pageId = intent.getStringExtra(FileAccessActivity.EXTRA_PAGE_ID),
        containerId = intent.getStringExtra("container_id"),
        beforeComponentId = intent.getStringExtra("before_component_id"),
        targetGridCell = if (gc >= 0 && gr >= 0) gc to gr else null
    )
}
