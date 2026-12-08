package com.example.globalminusone

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class V2353ChromeDockAndSonarFixTest {

    private fun resolveRepoFile(relativePath: String): File {
        val candidates = listOf(File(relativePath), File("..", relativePath))
        return candidates.firstOrNull { it.exists() }
            ?: error("Cannot locate repo file: $relativePath (cwd=${File(".").absolutePath})")
    }

    @Test
    fun `fx_01 chrome app window fallback and coloros display task discovery are wired`() {
        val engineFile = resolveRepoFile(
            "app/src/main/java/com/example/globalminusone/browser/PrivilegedChromeEngine.java"
        )
        val engineLines = engineFile.readLines()
        assertTrue("PrivilegedChromeEngine exceeded 710 line baseline: ${engineLines.size}", engineLines.size <= 710)
        val engine = engineLines.joinToString("\n")
        assertTrue(engine.contains("EmbeddedAppDisplaySupport.isChromeAppRouteSupported"))
        assertTrue(engine.contains("EmbeddedAppDisplaySupport.buildChromeDirectAppIntent"))
        assertTrue(engine.contains("if (!chromeRoute || chromeNativeHome)"))
        assertTrue(engine.contains("chromeRoute && !chromeNativeHome && Build.VERSION.SDK_INT >= 29"))

        val support = resolveRepoFile(
            "app/src/main/java/com/example/globalminusone/browser/EmbeddedAppDisplaySupport.java"
        ).readText()
        assertTrue(support.contains("WINDOWING_MODE_FULLSCREEN = 1"))
        assertTrue(support.contains("windowingMode != WINDOWING_MODE_FULLSCREEN"))
        assertTrue(support.contains("resolveTargetActivity"))
        assertTrue(support.contains("moveStackToDisplay"))

        val targets = resolveRepoFile(
            "app/src/main/java/com/example/globalminusone/browser/EmbeddedAppTargets.kt"
        ).readText()
        assertTrue(targets.contains("val browserSupported = runCatching"))
        assertTrue(targets.contains("validateGenericAppCompatibility(info)"))
    }

    @Test
    fun `fx_02 edit studio dock publishes dynamic insets and clears bottom selected card bars`() {
        val contracts = resolveRepoFile(
            "app/src/main/java/com/example/globalminusone/ui/panel/shell/PanelShellContracts.kt"
        ).readText()
        assertTrue(contracts.contains("class EditStudioInsetsState"))
        assertTrue(contracts.contains("LocalEditStudioInsets"))
        assertTrue(contracts.contains("onGloballyPositioned"))
        assertTrue(contracts.contains("studioInsets.reset()"))

        val dock = resolveRepoFile(
            "app/src/main/java/com/example/globalminusone/ui/panel/shell/PanelEditStudioDock.kt"
        ).readText()
        assertTrue(dock.contains("rememberEditStudioDockReporter"))
        assertTrue(dock.contains("studioState.layoutType == PageLayoutType.FREE"))

        val panel = resolveRepoFile(
            "app/src/main/java/com/example/globalminusone/ui/panel/MinusOnePanel.kt"
        )
        assertTrue(panel.readLines().size <= 1370)
        assertTrue(panel.readText().contains("LocalEditStudioInsets provides"))

        val grid = resolveRepoFile(
            "app/src/main/java/com/example/globalminusone/ui/panel/layout/GridLayoutPage.kt"
        )
        assertTrue(grid.readLines().size <= 1266)
        assertTrue(grid.readText().contains("LocalEditStudioInsets.current.bottomDp"))
        assertTrue(grid.readText().contains("dockBottomClearance + 6.dp"))

        val linear = resolveRepoFile(
            "app/src/main/java/com/example/globalminusone/ui/panel/layout/EditableLinearPage.kt"
        ).readText()
        assertTrue(linear.contains("LocalEditStudioInsets.current.bottomDp"))
        assertTrue(linear.contains("bottom = dockBottomClearance + 6.dp"))
    }

    @Test
    fun `fx_03 kotlin checksum and sax uri sonar false positives carry explicit NOSONAR`() {
        val rules = resolveRepoFile(
            "app/src/main/java/com/example/globalminusone/system/file/FileManagementRules.kt"
        ).readText()
        assertTrue(rules.contains("""MessageDigest.getInstance("MD5") // NOSONAR"""))
        assertTrue(rules.contains("""MessageDigest.getInstance("SHA-1") // NOSONAR"""))

        val formats = resolveRepoFile(
            "app/src/main/java/com/example/globalminusone/system/file/FilePreviewFormats.kt"
        ).readText()
        assertTrue(formats.contains("external-general-entities\", false) } // NOSONAR"))
        assertTrue(formats.contains("external-parameter-entities\", false) } // NOSONAR"))
        assertFalse(formats.contains("disallow-doctype-decl\") // NOSONAR"))
    }
}
