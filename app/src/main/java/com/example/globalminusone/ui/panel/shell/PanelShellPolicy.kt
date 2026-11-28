package com.example.globalminusone.ui.panel.shell

import com.example.globalminusone.data.TriggerSide

/** Returns true when panel width has comfortable room for inline Browser & File quick buttons on the thumb dock. */
internal fun computeThumbDockShowsInlineTools(panelWidthDp: Float): Boolean = panelWidthDp >= 276f

/** Returns true when narrow panel width (<196dp) must collapse Add/Edit into the popup strip to prevent dock clipping. */
internal fun computeThumbDockCompactPrimary(panelWidthDp: Float): Boolean = panelWidthDp < 196f

/** Mirrors the thumb dock ordering on LEFT trigger side so primary actions stay beside the active thumb. */
internal fun resolveThumbDockMirrored(activeSide: TriggerSide): Boolean = activeSide == TriggerSide.LEFT
