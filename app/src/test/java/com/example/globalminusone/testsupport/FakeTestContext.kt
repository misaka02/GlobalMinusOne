package com.example.globalminusone.testsupport

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Lightweight ContextWrapper backed by temporary directories and in-memory SharedPreferences. */
internal open class FakeTestContext(
    private val rootDir: File,
    private val pkgName: String = "com.example.globalminusone",
    private val prefsFactory: (String) -> SharedPreferences = { MemoryPreferences() }
) : ContextWrapper(null) {
    private val prefsMap = ConcurrentHashMap<String, SharedPreferences>()

    override fun getApplicationContext(): Context = this
    override fun getPackageName(): String = pkgName
    override fun getFilesDir(): File = File(rootDir, "files").apply { mkdirs() }
    override fun getCacheDir(): File = File(rootDir, "cache").apply { mkdirs() }
    override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
        prefsMap.computeIfAbsent(name ?: "default") { prefsFactory(it) }
}
