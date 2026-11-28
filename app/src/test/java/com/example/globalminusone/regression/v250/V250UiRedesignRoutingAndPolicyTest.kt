package com.example.globalminusone.regression.v250

import com.example.globalminusone.data.TriggerSide
import com.example.globalminusone.ui.panel.shell.computeThumbDockCompactPrimary
import com.example.globalminusone.ui.panel.shell.computeThumbDockShowsInlineTools
import com.example.globalminusone.ui.panel.shell.resolveThumbDockMirrored
import com.example.globalminusone.ui.settings.MainWorkspaceTab
import com.example.globalminusone.ui.settings.ToolsSegment
import com.example.globalminusone.ui.settings.TriggerSegment
import com.example.globalminusone.ui.settings.resolveWorkspaceDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class V250UiRedesignRoutingAndPolicyTest {

    @Test
    fun mainWorkspaceRoutingMapsAllLegacyRoutesAndSearchTargetsCleanly() {
        assertEquals(MainWorkspaceTab.OVERVIEW, resolveWorkspaceDestination("MAIN").tab)

        val op = resolveWorkspaceDestination("OPERATION")
        assertEquals(MainWorkspaceTab.TRIGGER, op.tab)
        assertEquals(TriggerSegment.GESTURE, op.triggerSegment)

        val sb = resolveWorkspaceDestination("SB_SETTINGS")
        assertEquals(MainWorkspaceTab.TRIGGER, sb.tab)
        assertEquals(TriggerSegment.BALL, sb.triggerSegment)

        val adv = resolveWorkspaceDestination("ADVANCE")
        assertEquals(MainWorkspaceTab.TRIGGER, adv.tab)
        assertEquals(TriggerSegment.BEHAVIOR, adv.triggerSegment)

        assertEquals(MainWorkspaceTab.APPEARANCE, resolveWorkspaceDestination("THEME").tab)

        val sa = resolveWorkspaceDestination("SCREEN_ASSISTANT")
        assertEquals(MainWorkspaceTab.TOOLS, sa.tab)
        assertEquals(ToolsSegment.SCREEN, sa.toolsSegment)

        val ext = resolveWorkspaceDestination("EXTEND")
        assertEquals(MainWorkspaceTab.TOOLS, ext.tab)
        assertEquals(ToolsSegment.EXTEND, ext.toolsSegment)

        assertEquals(ToolsSegment.BACKUP, resolveWorkspaceDestination("CONFIG").toolsSegment)
        assertEquals(ToolsSegment.BACKUP, resolveWorkspaceDestination("CONFIG_IMPORT_PAGE").toolsSegment)

        assertTrue(resolveWorkspaceDestination("ABOUT").showAbout)
        assertTrue(resolveWorkspaceDestination("PERMISSIONS").expandPermissions)
        assertTrue(resolveWorkspaceDestination("TUTORIAL").showTutorial)
    }

    @Test
    fun thumbDockMirrorsOnLeftSideAndAdaptsToolsToWidth() {
        assertTrue(resolveThumbDockMirrored(TriggerSide.LEFT))
        assertFalse(resolveThumbDockMirrored(TriggerSide.RIGHT))
        assertFalse(resolveThumbDockMirrored(TriggerSide.BOTH))

        assertTrue(computeThumbDockShowsInlineTools(280f))
        assertTrue(computeThumbDockShowsInlineTools(276f))
        assertFalse(computeThumbDockShowsInlineTools(260f))

        assertTrue(computeThumbDockCompactPrimary(108f))
        assertTrue(computeThumbDockCompactPrimary(180f))
        assertFalse(computeThumbDockCompactPrimary(196f))
        assertFalse(computeThumbDockCompactPrimary(280f))
    }
}
