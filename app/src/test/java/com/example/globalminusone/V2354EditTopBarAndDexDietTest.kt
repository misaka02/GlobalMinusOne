package com.example.globalminusone

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class V2354EditTopBarAndDexDietTest {

    private fun resolveRepoFile(relativePath: String): File {
        val candidates = listOf(File(relativePath), File("..", relativePath))
        return candidates.firstOrNull { it.exists() }
            ?: candidates.first()
    }

    @Test
    fun `fx_01 edit studio eliminates secondary drawers defaults to top and places grid params bar at top`() {
        val drawersFile = resolveRepoFile(
            "app/src/main/java/com/example/globalminusone/ui/panel/shell/PanelEditStudioDrawers.kt"
        )
        assertFalse("PanelEditStudioDrawers.kt must be deleted", drawersFile.exists())

        val contracts = resolveRepoFile(
            "app/src/main/java/com/example/globalminusone/ui/panel/shell/PanelShellContracts.kt"
        ).readText()
        assertFalse(contracts.contains("EditStudioDrawer"))
        assertTrue(contracts.contains("var dockTop by mutableStateOf(true)"))
        assertTrue(contracts.contains("fun reset() = update(0.dp, 0.dp, true)"))

        val dock = resolveRepoFile(
            "app/src/main/java/com/example/globalminusone/ui/panel/shell/PanelEditStudioDock.kt"
        ).readText()
        assertFalse(dock.contains("EditStudioDrawer"))
        assertTrue(dock.contains("\"dock_top_v2\""))
        assertTrue(dock.contains("getBoolean(PREF_DOCK_TOP, true)"))
        assertTrue(dock.contains("EditStudioDirectToolRail"))
        assertTrue(dock.contains("StudioLayoutSegment"))
        for (chip in listOf("边框", "尺寸", "外观", "触发", "新建页")) {
            assertTrue("Missing direct edit chip: $chip", dock.contains("\"$chip\""))
        }
        val mainBarIdx = dock.indexOf("EditStudioMainBar(")
        val topGridIdx = dock.indexOf("if (dockTop && !collapsed)")
        assertTrue(mainBarIdx in 1 until topGridIdx)

        val gridBar = resolveRepoFile(
            "app/src/main/java/com/example/globalminusone/ui/panel/shell/PanelEditGridStyleBar.kt"
        ).readText()
        assertTrue(gridBar.contains("PanelEditGridStyleCard"))
        assertTrue(gridBar.contains("紧凑对齐"))
        assertTrue(gridBar.contains("网格参数 ▾"))
        assertTrue(gridBar.contains("GridDimensionControls"))
        assertTrue(gridBar.contains("CardReorderAnimationSyncBlock"))

        val panel = resolveRepoFile(
            "app/src/main/java/com/example/globalminusone/ui/panel/MinusOnePanel.kt"
        )
        assertTrue("MinusOnePanel exceeded 1370 line cap: ${panel.readLines().size}", panel.readLines().size <= 1370)
        assertTrue(panel.readText().contains("PanelEditGridStyleCard("))
    }

    @Test
    fun `fx_02 proguard dex diet and release dex budget gate are configured without stripping warning or error logs`() {
        val proguard = resolveRepoFile("app/proguard-rules.pro").readText()
        assertTrue(proguard.contains("-repackageclasses 'g'"))
        assertTrue(proguard.contains("-assumenosideeffects class android.util.Log"))
        assertTrue(proguard.contains("public static int v(...);"))
        assertTrue(proguard.contains("public static int d(...);"))
        assertTrue(proguard.contains("public static int i(...);"))
        assertFalse(proguard.contains("public static int w("))
        assertFalse(proguard.contains("public static int e("))
        assertFalse(proguard.contains("public static int wtf("))

        if (resolveRepoFile("tools/dev-toolkit").isDirectory) {
            val budgetScript = resolveRepoFile("tools/dev-toolkit/check_dex_budget.py")
            val baselineFile = resolveRepoFile("tools/dev-toolkit/dex-size-baseline.json")
            assertTrue(budgetScript.exists())
            assertTrue(baselineFile.exists())

            val buildGate = resolveRepoFile("tools/dev-toolkit/Run-BuildGate.ps1").readText()
            assertTrue(buildGate.contains("check_dex_budget.py"))
        }
    }
}
