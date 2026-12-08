package com.example.globalminusone

import com.example.globalminusone.browser.EmbeddedAppLaunchPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class V2352FloatingWindowFixTest {

    private fun resolveRepoFile(relativePath: String): File {
        val candidates = listOf(File(relativePath), File("..", relativePath))
        return candidates.firstOrNull { it.exists() }
            ?: error("Cannot locate repo file: $relativePath (cwd=${File(".").absolutePath})")
    }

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

    @Test
    fun `fw_01 embedded targets allow generic singleTask apps without blocking dialogs`() {
        val targetsSource = resolveRepoFile(
            "app/src/main/java/com/example/globalminusone/browser/EmbeddedAppTargets.kt"
        ).readText()
        assertTrue(targetsSource.contains("validateGenericAppCompatibility(info)"))
        assertTrue(targetsSource.contains("EmbeddedAppLaunchPlan.genericFlags"))
        assertFalse(targetsSource.contains("应用主界面为 singleTask/singleInstance 模式，不支持独立小窗任务"))
        assertTrue(targetsSource.contains("runCatching { resources.getBoolean(resource) }.getOrNull()"))
    }

    @Test
    fun `fw_02 engine degrades task anchor and ime cleanly and restores borrowed tasks`() {
        val engineFile = resolveRepoFile(
            "app/src/main/java/com/example/globalminusone/browser/PrivilegedChromeEngine.java"
        )
        val lines = engineFile.readLines()
        assertTrue("PrivilegedChromeEngine.java exceeded 710 line baseline: ${lines.size}", lines.size <= 710)
        val engineSource = lines.joinToString("\n")
        assertTrue(engineSource.contains("EmbeddedAppDisplaySupport.configureImeBestEffort"))
        assertTrue(engineSource.contains("EmbeddedAppDisplaySupport.collectPreexistingTasks"))
        assertTrue(engineSource.contains("EmbeddedAppDisplaySupport.findExistingTopLevelTaskId"))
        assertTrue(engineSource.contains("EmbeddedAppDisplaySupport.moveTaskToDisplay"))
        assertTrue(engineSource.contains("borrowedTaskId = existingTask"))
        val supportSource = resolveRepoFile(
            "app/src/main/java/com/example/globalminusone/browser/EmbeddedAppDisplaySupport.java"
        ).readText()
        assertTrue(supportSource.contains("MAX_RUNNING_TASKS = 4096"))
        assertTrue(supportSource.contains("isConfirmedOffVirtualDisplay"))
        val closeIdx = engineSource.indexOf("public synchronized void close()")
        val restoreIdx = engineSource.indexOf("restoreBorrowedTaskToDefaultDisplay", closeIdx)
        val guardIdx = engineSource.indexOf("if (!restored)", restoreIdx)
        val removeIdx = engineSource.indexOf("removeOwnedTasks()", closeIdx)
        val releaseIdx = engineSource.indexOf("ownedDisplay.release()", closeIdx)
        assertTrue(
            closeIdx > 0 && restoreIdx > closeIdx && guardIdx > restoreIdx &&
                removeIdx > guardIdx && releaseIdx > removeIdx
        )
    }

    @Test
    fun `fw_03_04_05 backend pool host restore and reconfigure and menu shell fixes are present`() {
        val poolSource = resolveRepoFile(
            "app/src/main/java/com/example/globalminusone/browser/EmbeddedBackendPool.kt"
        ).readText()
        assertTrue(
            poolSource.contains("listOf(ChromeSurfaceView.Backend.SHIZUKU, ChromeSurfaceView.Backend.ROOT)")
        )

        val hostSource = resolveRepoFile(
            "app/src/main/java/com/example/globalminusone/service/embedded/EmbeddedApplicationWindowHost.kt"
        ).readText()
        val restoreStart = hostSource.indexOf("fun restore()")
        val restoreEnd = hostSource.indexOf("private fun dock(", restoreStart)
        val restoreBody = hostSource.substring(restoreStart, restoreEnd)
        val regCheckIdx = restoreBody.indexOf("if (!rootRegistration.registered)")
        val setActiveIdx = restoreBody.indexOf("setActiveWindow(this)")
        assertTrue(regCheckIdx > 0 && setActiveIdx > regCheckIdx)
        val flushStart = hostSource.indexOf("private fun flushCoalescedLayoutSync()")
        val flushEnd = hostSource.indexOf("private fun installDrag(", flushStart)
        val flushBody = hostSource.substring(flushStart, flushEnd)
        assertFalse(flushBody.contains("updateRoot(initialAttach = true)"))
        val reconfigStart = hostSource.indexOf("fun reconfigure()")
        val reconfigEnd = hostSource.indexOf("fun dispose()", reconfigStart)
        val reconfigBody = hostSource.substring(reconfigStart, reconfigEnd)
        assertFalse(reconfigBody.contains("updateRoot(initialAttach = true)"))

        val menuSource = resolveRepoFile(
            "app/src/main/java/com/example/globalminusone/ui/panel/cards/AppContextMenu.kt"
        ).readText()
        assertFalse(menuSource.contains("无法以小窗打开："))
        val disabledAction = "面板小窗（不可用：\$reason）"
        assertTrue(menuSource.contains(disabledAction))
        assertTrue(menuSource.contains("enabled = false"))
    }
}
