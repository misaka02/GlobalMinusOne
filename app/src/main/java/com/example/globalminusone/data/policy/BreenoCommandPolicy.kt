package com.example.globalminusone.data.policy

/**
 * Pure protocol & QS-tile allowlist policies for ColorOS SmartSideBar / Breeno recognition,
 * placed in Layer 1 (`data/policy`) so both `system/privilege` and `screenassistant` share a
 * single source of truth without creating a `system <-> screenassistant` cycle.
 */
internal object BreenoSystemProtocol {
    const val action = "oplus.intent.action.DIRECT_SIDEBAR_SERVICE"
    const val servicePackage = "com.coloros.colordirectservice"
    const val component = "com.coloros.colordirectservice/com.coloros.colordirectservice.InvokeEntranceService"
    const val sidebarPackage = "com.coloros.smartsidebar"
    const val featureUri = "oppo.sidebar.feature:小布识屏"

    fun command(target: String): String {
        require(target == component)
        return "am start-foreground-service --user current -n '$target' -a '$action' --es extra_entrance_function 'full_screen_ocr' --es triggered_app '$sidebarPackage'"
    }

    fun accepted(exit: Int?, stdout: String, stderr: String): Boolean {
        val out = stdout.trim()
        return exit == 0 && stderr.isBlank() && out.startsWith("Starting service: Intent {") &&
            (out.contains("cmp=$component") || out.contains("cmp=$servicePackage/.InvokeEntranceService")) &&
            !Regex("(?i)error|exception|denial|denied|requires permission|not found|not exported|unable").containsMatchIn(out)
    }
}

internal object BreenoTilePolicy {
    val packages = listOf("com.coloros.directui", "com.oplus.directui")
    const val sentMarker = "GMO_BREENO_TILE_REQUEST_SENT"

    fun isRecognitionLabel(label: String) =
        label.trim() in setOf("小布识屏", "Breeno识屏", "Breeno 识屏", "Breeno Touch", "Screen recognition")

    fun validComponent(component: String): Boolean =
        component.split('/').let { p ->
            p.size == 2 && p[0] in packages && p[1].matches(Regex("(?:\\.|[A-Za-z_])[A-Za-z0-9_.$]*"))
        }

    private fun isTileActive(comp: String, activeTiles: Set<String>): Boolean {
        val pkg = comp.substringBefore('/')
        val cls = comp.substringAfter('/')
        val full = if (cls.startsWith('.')) "$pkg/$pkg$cls" else comp
        val short = if (cls.startsWith("$pkg.")) "$pkg/${cls.removePrefix(pkg)}" else comp
        return "custom($full)" in activeTiles || "custom($short)" in activeTiles || "custom($comp)" in activeTiles
    }

    fun selectPreferredTile(candidates: List<String>, activeSysuiTiles: String? = null): String? {
        val valid = candidates.asSequence().map { it.trim() }.filter(::validComponent).distinct().toList()
        if (valid.isEmpty()) return null
        if (!activeSysuiTiles.isNullOrBlank()) {
            val active = activeSysuiTiles.split(',').map { it.trim() }.toSet()
            valid.firstOrNull { isTileActive(it, active) }?.let { return it }
        }
        return valid.minWithOrNull(
            compareBy(
                { packages.indexOf(it.substringBefore('/')).let { i -> if (i < 0) Int.MAX_VALUE else i } },
                { if (it.contains("recogni", true) || it.contains("direct", true)) 0 else 1 },
                { it.length },
                { it }
            )
        )
    }

    fun command(component: String): String {
        require(validComponent(component)) { "未匹配到小布识屏磁贴" }
        val quoted = "'" + component.replace("'", "'\"'\"'") + "'"
        val pkg = component.substringBefore('/')
        val cls = component.substringAfter('/')
        val full = if (cls.startsWith('.')) "$pkg/$pkg$cls" else component
        val short = if (cls.startsWith("$pkg.")) "$pkg/${cls.removePrefix(pkg)}" else component
        return "h=\$(cmd statusbar help 2>&1); case \"\$h\" in *click-tile*) ;; *) echo '系统不支持click-tile'; exit 69;; esac; " +
            "t=\$(settings --user current get secure sysui_qs_tiles) || exit 70; " +
            "case ,\$t, in *,'custom($full)',*|*,'custom($short)',*) ;; *) echo '请先将小布识屏磁贴添加到系统快捷设置'; exit 71;; esac; " +
            "r=\$(cmd statusbar click-tile $quoted 2>&1); c=\$?; [ \$c -eq 0 ] || { printf '%s\\n' \"\$r\"; exit \$c; }; " +
            "[ -z \"\$r\" ] || { printf '%s\\n' \"\$r\"; exit 72; }; printf '$sentMarker\\n'"
    }

    fun requestWasSent(exitCode: Int?, output: String, diagnostic: String = "") =
        exitCode == 0 && diagnostic.isBlank() && output.trim() == sentMarker
}
