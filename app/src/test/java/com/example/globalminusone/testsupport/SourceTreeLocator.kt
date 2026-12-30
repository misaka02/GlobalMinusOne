package com.example.globalminusone.testsupport

import java.io.File

/** Resolves `app/src/main/java` regardless of whether JVM tests run from repo root or `app/`. */
internal fun resolveMainJavaRoot(): File {
    val candidates = listOf(
        File("src/main/java"),
        File("app/src/main/java"),
        File("../app/src/main/java")
    )
    return candidates.firstOrNull { it.isDirectory }
        ?: error("Cannot locate app/src/main/java from ${File(".").absolutePath}")
}

/** Resolves `app/src/main/java/com/example/globalminusone` regardless of test working directory. */
internal fun resolveMainPackageRoot(): File =
    File(resolveMainJavaRoot(), "com/example/globalminusone").also { dir ->
        check(dir.isDirectory) {
            "Cannot locate main package directory at ${dir.absolutePath}"
        }
    }
