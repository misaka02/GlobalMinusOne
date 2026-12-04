package com.example.globalminusone.system.file

import android.os.Environment
import com.example.globalminusone.data.FileBrowserPolicy
import java.io.File
import java.nio.file.Files
import java.util.Locale

internal object FileSymlinkDeleteHelper {
    data class Target(val file: File, val isSymlink: Boolean)

    fun resolveCheckedSharedDeleteTarget(rawPath: String, hasAllFilesAccess: Boolean): Target {
        check(hasAllFilesAccess) { "未获共享存储管理权限；请使用目录授权或明确授权共享存储" }
        @Suppress("DEPRECATION")
        return resolveCheckedLocalDeleteTarget(Environment.getExternalStorageDirectory(), rawPath)
    }

    fun resolveCheckedLocalDeleteTarget(root: File, rawPath: String): Target {
        val raw = File(rawPath)
        if (Files.isSymbolicLink(raw.toPath())) {
            val parentCanonical = requireNotNull(raw.parentFile?.canonicalFile) { "路径无效" }
            check(allowsLexicalSymlinkLocation(root, parentCanonical, raw.name)) {
                "无法管理共享存储范围以外或Android/data、Android/obb中的文件"
            }
            return Target(File(parentCanonical, raw.name), isSymlink = true)
        }
        val canonical = raw.canonicalFile
        check(FileBrowserPolicy.allowsSharedPath(root, canonical)) {
            "无法管理共享存储范围以外或Android/data、Android/obb中的文件"
        }
        return Target(canonical, isSymlink = false)
    }

    private fun allowsLexicalSymlinkLocation(root: File, parentCanonical: File, linkName: String): Boolean {
        if (linkName in setOf("", ".", "..") || linkName.any { it == '/' || it == '\\' }) return false
        if (!FileBrowserPolicy.allowsSharedPath(root, parentCanonical)) return false
        val rootCanonical = root.canonicalFile.path
        val lexicalPath = File(parentCanonical, linkName).path
        if (lexicalPath != rootCanonical && !lexicalPath.startsWith(rootCanonical + File.separator)) return false
        val parts = lexicalPath.removePrefix(rootCanonical).trimStart(File.separatorChar)
            .split(File.separatorChar).map { it.lowercase(Locale.ROOT) }
        return !(parts.size >= 2 && parts[0] == "android" && parts[1] in setOf("data", "obb"))
    }

    fun deleteLocalPathWithoutFollowingSymlinks(root: File, rawTarget: File, depth: Int = 0) {
        check(depth < 64) { "目录嵌套过深，删除已停止" }
        val target = resolveCheckedLocalDeleteTarget(root, rawTarget.path)
        if (!target.isSymlink && target.file.isDirectory) {
            target.file.listFiles().orEmpty().forEach { child ->
                deleteLocalPathWithoutFollowingSymlinks(root, child, depth + 1)
            }
        }
        check(Files.deleteIfExists(target.file.toPath())) { "删除失败：${rawTarget.name}" }
    }
}
