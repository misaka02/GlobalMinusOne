package com.example.globalminusone.browser

import com.example.globalminusone.browser.EmbeddedAppLaunchPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class EmbeddedLaunchGenericFlagsTest {

    @Test
    fun `fw_01 genericFlags allows singleTask singleInstance and non-resizable apps`() {
        val isolated = 0x10000000 or 0x08000000 or 0x00800000
        val sharedOrSingle = 0x10000000 or 0x00800000

        assertTrue(EmbeddedAppLaunchPlan.supportsIsolatedTask(0, 0, true))
        assertTrue(EmbeddedAppLaunchPlan.supportsIsolatedTask(1, 0, true))
        assertTrue(EmbeddedAppLaunchPlan.supportsIsolatedTask(4, 0, true))
        assertFalse(EmbeddedAppLaunchPlan.supportsIsolatedTask(2, 0, true))
        assertFalse(EmbeddedAppLaunchPlan.supportsIsolatedTask(3, 0, true))
        assertFalse(EmbeddedAppLaunchPlan.supportsIsolatedTask(0, 1, true))
        assertFalse(EmbeddedAppLaunchPlan.supportsIsolatedTask(0, 0, false))

        assertEquals(isolated, EmbeddedAppLaunchPlan.genericFlags(35, 0, 0, true, true))
        assertEquals(isolated, EmbeddedAppLaunchPlan.genericFlags(37, 4, 0, true, true))
        assertEquals(sharedOrSingle, EmbeddedAppLaunchPlan.genericFlags(36, 2, 0, true, true))
        assertEquals(sharedOrSingle, EmbeddedAppLaunchPlan.genericFlags(36, 3, 0, true, true))
        assertEquals(sharedOrSingle, EmbeddedAppLaunchPlan.genericFlags(35, 0, 1, true, true))
        assertEquals(sharedOrSingle, EmbeddedAppLaunchPlan.genericFlags(35, 0, 0, true, false))

        listOf(
            { EmbeddedAppLaunchPlan.genericFlags(30, 0, 0, true, true) },
            { EmbeddedAppLaunchPlan.genericFlags(38, 0, 0, true, true) },
            { EmbeddedAppLaunchPlan.genericFlags(35, 2, 0, false, true) }
        ).forEach { invalid ->
            try {
                invalid()
                fail("Expected invalid launch plan to throw")
            } catch (_: IllegalStateException) {
                // expected
            }
        }
    }
}
