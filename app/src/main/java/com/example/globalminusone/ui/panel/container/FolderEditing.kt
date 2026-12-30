package com.example.globalminusone.ui.panel.container

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf

/** A folder owns its editing session; opening a child menu must not enable panel editing. */
internal val LocalFolderEditing = compositionLocalOf { false }
internal val LocalFolderIconSizeDp = compositionLocalOf<Int?> { null }
internal val LocalFolderGridSpacing = compositionLocalOf<com.example.globalminusone.data.policy.ContainerIconVerticalSpacing?> { null }
internal val LocalFolderEditAction = staticCompositionLocalOf<(() -> Unit)?> { null }
internal val LocalFolderOpenProperties = staticCompositionLocalOf<((com.example.globalminusone.data.ComponentItem) -> Unit)?> { null }
internal val LocalInContainerChild = compositionLocalOf { false }

/** One controller per item, registered by that item's actual application menu. */
internal class FolderItemInteraction {
    var finishHoldMenu: (() -> Unit)? = null
}
internal val LocalFolderItemInteraction = staticCompositionLocalOf<FolderItemInteraction?> { null }
