package com.example.globalminusone.guard

import com.example.globalminusone.screenassistant.NativeOcrStageCommand
import com.example.globalminusone.testsupport.resolveMainJavaRoot
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Directory-wide security & OCR-isolation audit across `app/src/main/java`:
 * enforces zero `System.load`/`System.loadLibrary` calls, zero reflective Field writes,
 * and read-only executable staging permissions for external native OCR assets.
 */
class MainPackageSecurityAuditTest {

    @Test
    fun `a17_07 main sources have zero reflective field writes or jni load and native ocr assets are read-only`() {
        val mainRoot = resolveMainJavaRoot()
        val reflectionFieldRef = Regex("""\bgetDeclaredField\s*\(|\bgetField\s*\(|\bjava\.lang\.reflect\.Field\b|\bfinal\s+Field\b|\bField\s+\w+""")
        val fieldWritePattern = Regex("""\b(setInt|setBoolean|setLong|setFloat|setDouble|setByte|setShort|setChar)\s*\(|getDeclaredField\s*\(\s*"modifiers"\s*\)|(?:f|field|packageInfo)\s*\.\s*set\s*\(""")
        val systemLoadPattern = Regex("""System\s*\.\s*load(?:Library)?\s*\(""")

        val violations = mutableListOf<String>()
        mainRoot.walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .forEach { file ->
                val text = file.readText()
                if (systemLoadPattern.containsMatchIn(text)) {
                    violations += "${file.name}: uses System.load/System.loadLibrary"
                }
                if (reflectionFieldRef.containsMatchIn(text) && fieldWritePattern.containsMatchIn(text)) {
                    violations += "${file.name}: potential reflective Field write"
                }
            }
        assertTrue("Runtime security audit violations: $violations", violations.isEmpty())

        val cmd = NativeOcrStageCommand.buildStageCommand(
            execPath = "/data/user/0/pkg/files/gmo-ocr",
            ortPath = "/data/user/0/pkg/files/libort.so",
            execSha256 = "a".repeat(64),
            ortSha256 = "b".repeat(64),
            stamp = "v2:test"
        )
        assertTrue(cmd.contains("chmod 0700"))
        assertTrue(cmd.contains("chmod 0500"))
    }
}
