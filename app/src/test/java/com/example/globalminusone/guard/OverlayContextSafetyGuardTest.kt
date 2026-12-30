package com.example.globalminusone.guard

import com.example.globalminusone.testsupport.resolveMainPackageRoot
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Directory-wide safety guard preventing native Activity-context Dialog/AlertDialog/ModalBottomSheet
 * and unguarded BackHandler usages inside overlay-hosted panel/browser Compose code.
 */
class OverlayContextSafetyGuardTest {

    @Test
    fun overlayContextSafetyStaticGuardrail() {
        val root = resolveMainPackageRoot()
        val scanDirs = listOf(File(root, "ui/panel"), File(root, "browser"))
        val dialogAllowlist = setOf("CustomCardGuideDialog.kt")
        val dialogRegex = Regex("""(?<![A-Za-z0-9_])(AlertDialog|Dialog|ModalBottomSheet)\(""")
        val backRegex = Regex("""(?<![A-Za-z0-9_])BackHandler\(""")

        scanDirs.forEach { dir ->
            dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
                val lines = file.readLines()
                lines.forEachIndexed { idx, line ->
                    if (backRegex.containsMatchIn(line)) {
                        val window = lines.subList((idx - 5).coerceAtLeast(0), idx + 1).joinToString("\n")
                        assertTrue(
                            "Unguarded BackHandler in ${file.name}:${idx + 1}",
                            window.contains("LocalOnBackPressedDispatcherOwner.current != null")
                        )
                    }
                    if (dialogRegex.containsMatchIn(line) && file.name !in dialogAllowlist) {
                        throw AssertionError("Unexpected native Dialog/AlertDialog in ${file.name}:${idx + 1}")
                    }
                }
            }
        }
    }
}
