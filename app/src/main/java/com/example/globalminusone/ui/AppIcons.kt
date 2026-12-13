package com.example.globalminusone.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/**
 * 轻量矢量图标库，替代庞大的 material-icons-extended 依赖。
 * 路径数据存储在打包资源 `gmo_templates/app_icons.tsv` 中，避免大量字符串与委托类进入 DEX。
 */
object AppIcons {
    val Rounded get() = this
    val Default get() = this
    val Filled get() = this
    val Outlined get() = this

    object AutoMirrored {
        val Filled get() = AppIcons
        val Rounded get() = AppIcons
        val Default get() = AppIcons
        val Outlined get() = AppIcons
    }

    private val cache = HashMap<String, ImageVector>(128)
    private val pathTable: Map<String, List<String>> by lazy { loadPathTable() }

    private fun loadPathTable(): Map<String, List<String>> {
        val stream = AppIcons::class.java.classLoader
            ?.getResourceAsStream("gmo_templates/app_icons.tsv")
            ?: error("Missing bundled icon table: gmo_templates/app_icons.tsv")
        val map = HashMap<String, List<String>>(128)
        stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            for (line in lines) {
                val tab = line.indexOf('\t')
                if (tab <= 0) continue
                map[line.substring(0, tab)] = line.substring(tab + 1).split('|')
            }
        }
        return map
    }

    internal fun cached(name: String, vararg paths: String): ImageVector = synchronized(cache) {
        cache.getOrPut(name) { buildVector(name, paths.asList()) }
    }

    private fun byName(name: String): ImageVector = synchronized(cache) {
        cache.getOrPut(name) {
            val paths = pathTable[name] ?: error("Missing icon path for $name")
            buildVector(name, paths)
        }
    }

    private fun buildVector(name: String, paths: List<String>): ImageVector {
        val builder = ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        )
        for (p in paths) {
            builder.addPath(
                pathData = PathParser().parsePathString(p).toNodes(),
                fill = SolidColor(Color.Black)
            )
        }
        return builder.build()
    }

    val AccessTime: ImageVector get() = byName("AccessTime")
    val Add: ImageVector get() = byName("Add")
    val Apps: ImageVector get() = byName("Apps")
    val ArrowBack: ImageVector get() = byName("ArrowBack")
    val ArrowDownward: ImageVector get() = byName("ArrowDownward")
    val ArrowDropDown: ImageVector get() = byName("ArrowDropDown")
    val ArrowForward: ImageVector get() = byName("ArrowForward")
    val ArrowUpward: ImageVector get() = byName("ArrowUpward")
    val BatteryChargingFull: ImageVector get() = byName("BatteryChargingFull")
    val BatteryStd: ImageVector get() = byName("BatteryStd")
    val Bluetooth: ImageVector get() = byName("Bluetooth")
    val Bolt: ImageVector get() = byName("Bolt")
    val BrightnessMedium: ImageVector get() = byName("BrightnessMedium")
    val Calculate: ImageVector get() = byName("Calculate")
    val CenterFocusStrong: ImageVector get() = byName("CenterFocusStrong")
    val Chat: ImageVector get() = byName("Chat")
    val Check: ImageVector get() = byName("Check")
    val CheckCircle: ImageVector get() = byName("CheckCircle")
    val Checklist: ImageVector get() = byName("Checklist")
    val Clear: ImageVector get() = byName("Clear")
    val Close: ImageVector get() = byName("Close")
    val ContentCopy: ImageVector get() = byName("ContentCopy")
    val ContentPaste: ImageVector get() = byName("ContentPaste")
    val Dashboard: ImageVector get() = byName("Dashboard")
    val Delete: ImageVector get() = byName("Delete")
    val DeleteOutline: ImageVector get() = byName("DeleteOutline")
    val DirectionsBus: ImageVector get() = byName("DirectionsBus")
    val DragHandle: ImageVector get() = byName("DragHandle")
    val Edit: ImageVector get() = byName("Edit")
    val EditNote: ImageVector get() = byName("EditNote")
    val Explore: ImageVector get() = byName("Explore")
    val FlashlightOff: ImageVector get() = byName("FlashlightOff")
    val FlashlightOn: ImageVector get() = byName("FlashlightOn")
    val Flight: ImageVector get() = byName("Flight")
    val Folder: ImageVector get() = byName("Folder")
    val FormatQuote: ImageVector get() = byName("FormatQuote")
    val GridView: ImageVector get() = byName("GridView")
    val History: ImageVector get() = byName("History")
    val Home: ImageVector get() = byName("Home")
    val Image: ImageVector get() = byName("Image")
    val KeyboardArrowDown: ImageVector get() = byName("KeyboardArrowDown")
    val KeyboardArrowLeft: ImageVector get() = byName("KeyboardArrowLeft")
    val KeyboardArrowRight: ImageVector get() = byName("KeyboardArrowRight")
    val KeyboardArrowUp: ImageVector get() = byName("KeyboardArrowUp")
    val Language: ImageVector get() = byName("Language")
    val Layers: ImageVector get() = byName("Layers")
    val LocationOn: ImageVector get() = byName("LocationOn")
    val Lock: ImageVector get() = byName("Lock")
    val Memory: ImageVector get() = byName("Memory")
    val Menu: ImageVector get() = byName("Menu")
    val Mic: ImageVector get() = byName("Mic")
    val MoreHoriz: ImageVector get() = byName("MoreHoriz")
    val MoreVert: ImageVector get() = byName("MoreVert")
    val Nfc: ImageVector get() = byName("Nfc")
    val Nightlight: ImageVector get() = byName("Nightlight")
    val Notifications: ImageVector get() = byName("Notifications")
    val OpenInNew: ImageVector get() = byName("OpenInNew")
    val Palette: ImageVector get() = byName("Palette")
    val Payments: ImageVector get() = byName("Payments")
    val Person: ImageVector get() = byName("Person")
    val PlayArrow: ImageVector get() = byName("PlayArrow")
    val PowerSettingsNew: ImageVector get() = byName("PowerSettingsNew")
    val PushPin: ImageVector get() = byName("PushPin")
    val QrCodeScanner: ImageVector get() = byName("QrCodeScanner")
    val Refresh: ImageVector get() = byName("Refresh")
    val Remove: ImageVector get() = byName("Remove")
    val RestartAlt: ImageVector get() = byName("RestartAlt")
    val ScreenRotation: ImageVector get() = byName("ScreenRotation")
    val Screenshot: ImageVector get() = byName("Screenshot")
    val Search: ImageVector get() = byName("Search")
    val Security: ImageVector get() = byName("Security")
    val Settings: ImageVector get() = byName("Settings")
    val Storage: ImageVector get() = byName("Storage")
    val SwapHoriz: ImageVector get() = byName("SwapHoriz")
    val TextFields: ImageVector get() = byName("TextFields")
    val TouchApp: ImageVector get() = byName("TouchApp")
    val Tune: ImageVector get() = byName("Tune")
    val Vibration: ImageVector get() = byName("Vibration")
    val ViewAgenda: ImageVector get() = byName("ViewAgenda")
    val Visibility: ImageVector get() = byName("Visibility")
    val VisibilityOff: ImageVector get() = byName("VisibilityOff")
    val VolumeMute: ImageVector get() = byName("VolumeMute")
    val VolumeUp: ImageVector get() = byName("VolumeUp")
    val Warning: ImageVector get() = byName("Warning")
    val Widgets: ImageVector get() = byName("Widgets")
    val Wifi: ImageVector get() = byName("Wifi")
    val WifiTethering: ImageVector get() = byName("WifiTethering")
    val Code: ImageVector get() = byName("Code")
    val SwapVert: ImageVector get() = byName("SwapVert")
    val FilterList: ImageVector get() = byName("FilterList")
    val Fingerprint: ImageVector get() = byName("Fingerprint")
    val Share: ImageVector get() = byName("Share")
    val Info: ImageVector get() = byName("Info")
    val Translate: ImageVector get() = byName("Translate")
    val CropFree: ImageVector get() = byName("CropFree")
    val AutoAwesome: ImageVector get() = byName("AutoAwesome")
    val PhotoLibrary: ImageVector get() = byName("PhotoLibrary")
    val Keyboard: ImageVector get() = byName("Keyboard")
    val Backspace: ImageVector get() = byName("Backspace")
    val DarkMode: ImageVector get() = Nightlight
    val Shield: ImageVector get() = Security
}
