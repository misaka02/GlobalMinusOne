package com.example.globalminusone.data.policy

/**
 * Pure-Kotlin Hanzi -> Pinyin, ASCII CamelCase token, and T9 quick-search matcher.
 * Zero Android framework imports so unit tests run directly on the JVM and domain boundaries stay clean.
 */
class PinyinIndexProvider(
    private val fallbackCharToPinyin: ((Char) -> String?)? = null
) {
    private val runtimeCache = HashMap<Char, List<String>>()

    fun charReadings(ch: Char): List<String> {
        val curated = CURATED_HANZI_PINYIN[ch]
        if (fallbackCharToPinyin == null) return curated.orEmpty()
        if (curated != null && curated.isNotEmpty()) {
            val extra = synchronized(runtimeCache) {
                runtimeCache.getOrPut(ch) {
                    val fb = cleanFallbackReading(fallbackCharToPinyin.invoke(ch))
                    if (fb == null || fb in curated) curated else (curated + fb).take(3)
                }
            }
            return extra
        }
        return synchronized(runtimeCache) {
            runtimeCache.getOrPut(ch) {
                val fb = cleanFallbackReading(fallbackCharToPinyin.invoke(ch))
                if (fb != null) listOf(fb) else emptyList()
            }
        }
    }

    private fun cleanFallbackReading(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val firstWord = raw.trim().lowercase().split(' ', '\t', '\'', '-').firstOrNull { it.isNotEmpty() } ?: return null
        val clean = buildString {
            for (c in firstWord) {
                if (c in 'a'..'z') append(c)
            }
        }
        return clean.takeIf { it.isNotEmpty() }
    }

    fun extractSyllableTokens(text: String): List<List<String>> {
        if (text.isBlank()) return emptyList()
        val out = ArrayList<List<String>>(text.length.coerceAtMost(24))
        var i = 0
        while (i < text.length && out.size < 24) {
            val c = text[i]
            when {
                c in '\u4E00'..'\u9FFF' -> {
                    val r = charReadings(c)
                    if (r.isNotEmpty()) out += r
                    i++
                }
                c in 'a'..'z' || c in 'A'..'Z' -> {
                    val runStart = i
                    while (i < text.length && (text[i] in 'a'..'z' || text[i] in 'A'..'Z')) i++
                    var partStart = runStart
                    for (j in (runStart + 1) until i) {
                        val prev = text[j - 1]
                        val cur = text[j]
                        val nextLower = j + 1 < i && text[j + 1] in 'a'..'z'
                        if (cur in 'A'..'Z' && (prev in 'a'..'z' || nextLower)) {
                            out += listOf(text.substring(partStart, j).lowercase())
                            partStart = j
                            if (out.size >= 24) break
                        }
                    }
                    if (out.size < 24 && partStart < i) {
                        out += listOf(text.substring(partStart, i).lowercase())
                    }
                }
                c in '0'..'9' -> {
                    val runStart = i
                    while (i < text.length && text[i] in '0'..'9') i++
                    out += listOf(text.substring(runStart, i))
                }
                else -> i++
            }
        }
        return out
    }

    fun buildTextSearchKeys(text: String): TextSearchKeys {
        val rawLower = text.trim().lowercase()
        val compactLower = buildString(rawLower.length) {
            for (ch in rawLower) {
                if (ch.isLetterOrDigit() || ch in '\u4E00'..'\u9FFF') append(ch)
            }
        }
        val digitsOnly = buildString {
            for (ch in rawLower) {
                if (ch in '0'..'9') append(ch)
            }
        }
        val tokens = extractSyllableTokens(text)
        var fullCombos = listOf("")
        var initialCombos = listOf("")
        for (readings in tokens) {
            if (readings.isEmpty()) continue
            val nextFull = LinkedHashSet<String>(8)
            val nextInit = LinkedHashSet<String>(8)
            for (r in readings) {
                val initToken = if (r.isNotEmpty() && r[0] in '0'..'9') r else r.take(1)
                for (prefix in fullCombos) {
                    if (nextFull.size >= 8) break
                    nextFull += prefix + r
                }
                for (prefix in initialCombos) {
                    if (nextInit.size >= 8) break
                    nextInit += prefix + initToken
                }
            }
            if (nextFull.isNotEmpty()) fullCombos = nextFull.toList()
            if (nextInit.isNotEmpty()) initialCombos = nextInit.toList()
        }
        val fullList = if (tokens.isEmpty()) emptyList() else fullCombos.filter { it.isNotEmpty() }.distinct()
        val initList = if (tokens.isEmpty()) emptyList() else initialCombos.filter { it.isNotEmpty() }.distinct()
        val t9Fulls = fullList.map(::toT9String).filter { it.isNotEmpty() }.distinct()
        val t9Initials = initList.map(::toT9String).filter { it.isNotEmpty() }.distinct()
        return TextSearchKeys(
            rawLower = rawLower,
            compactLower = compactLower,
            syllableLists = tokens,
            fullPinyins = fullList,
            initials = initList,
            digitsOnly = digitsOnly,
            t9Fulls = t9Fulls,
            t9Initials = t9Initials
        )
    }

    companion object {
        fun charToT9Digit(c: Char): Char? = when (c.lowercaseChar()) {
            in '0'..'9' -> c
            'a', 'b', 'c' -> '2'
            'd', 'e', 'f' -> '3'
            'g', 'h', 'i' -> '4'
            'j', 'k', 'l' -> '5'
            'm', 'n', 'o' -> '6'
            'p', 'q', 'r', 's' -> '7'
            't', 'u', 'v' -> '8'
            'w', 'x', 'y', 'z' -> '9'
            else -> null
        }

        fun toT9String(text: String): String = buildString(text.length) {
            for (ch in text) {
                charToT9Digit(ch)?.let(::append)
            }
        }

        private val CURATED_HANZI_PINYIN: Map<Char, List<String>> by lazy {
            parseCuratedHanziPinyin(
                singleTable = "ai:爱碍;an:安暗案;ba:吧霸;bai:百白;ban:瓣办半版;bang:帮;bao:宝包保;bei:背备;ben:本;bi:哔笔避闭壁;bian:便边;biao:标;bo:博;" +
            "bu:布;cai:菜;cao:操;ce:册侧策;ceng:层;cha:差查;chang:场常;che:车;cheng:程;chi:池尺;chou:抽;chu:出储触除;chuang:窗;" +
            "ci:词次;cun:寸存;da:打大;dai:待;dan:单;dao:道导;de:德;deng:等;di:地滴底;dian:店点典电;ding:丁钉叮定;dong:东咚动;dou:抖斗豆;" +
            "du:度读;duan:短;duo:多;e:饿;er:二;fa:发法;fan:翻番返反;fang:方放;fei:飞;fen:分份;feng:丰;fu:付负浮覆附辅复;gai:盖;gan:感;" +
            "gao:高;ge:格;gen:跟;gong:工公宫;gou:狗购;gu:咕;guan:管关;guang:光;gui:规;guo:果;hai:海;hang:航;hao:耗;he:和盒合;" +
            "hei:黑;heng:横;hong:红;hou:后;hu:乎虎糊呼护;hua:话画花化滑;huan:还换;hui:回;huo:火;ji:计记即极击级机;jia:家加夹;" +
            "jian:建剪检间渐见键件;jiang:降江;jiao:交角教;jie:界接截解;jin:金晋近;jing:京径镜静景;jiu:九;ju:局据距;ka:卡;kai:开;ke:克刻;" +
            "kong:孔;kou:抠口;ku:酷库;kua:夸;kuai:快;kuan:宽;kuang:框;kui:馈;kuo:扩;la:拉;lan:览蓝;le:了;li:哩历离;lian:联;" +
            "liang:亮量;liao:聊;lie:列;ling:灵铃;liu:流刘;lu:露路录;luo:落;lv:滤;ma:马码;mai:麦买卖;man:漫;mang:芒;me:么;mei:美;" +
            "mi:咪密;mian:面免;min:敏;ming:名明;mo:莫模魔;mu:幕;nai:奈;nao:闹;nei:内;neng:能;niao:鸟;nong:农;ou:欧;pan:盘;pei:配;" +
            "pin:拼频;ping:屏;pu:扑;qi:器气奇企起启;qian:签千浅迁前;qiao:桥;qie:茄切;qing:情轻;qiu:球;qu:取;quan:全权;rang:让;rao:扰;" +
            "re:热;ri:日;rong:容;ru:入;sao:扫;se:色;shan:山删;shang:商上赏;she:设社;shen:深;sheng:省生声;shi:时视市士式示识实;shou:手收;" +
            "shu:数书输鼠;shuang:双;shun:顺;si:斯私;sou:搜;su:速;suan:算;sui:随;suo:索锁缩;tai:台态;tao:淘;te:特;teng:腾;ti:题提屉体;" +
            "tian:天;tiao:跳条;tie:铁贴;tong:通桶筒统;tou:透;tu:图;tuan:团;tui:退;wa:挖;wai:外;wang:网忘;wei:微卫位;wen:文问温;wo:我;" +
            "wu:物无勿误;xi:戏喜吸系;xia:下;xian:闲限线;xiang:相箱像响详项;xiao:小;xie:携;xin:信;xing:星形醒型;xiu:修;xu:许序;xuan:悬选;" +
            "xun:讯;ya:雅牙;yan:颜眼验言;ye:业夜;yi:易艺译驿一异移;yin:音银隐;ying:应映;yong:用;you:邮游有优右;yu:鱼语于;yuan:元圆缘原源;yue:悦钥;" +
            "yun:云运;zai:在载;zan:赞;ze:则;zhan:站展;zhang:障;zhao:招罩;zhe:遮;zhen:震;zheng:证政;zhi:支知置制纸;zhong:钟;" +
            "zhu:猪主助;zhuan:转;zhuang:装;zhuo:桌;zi:自字;zu:组;zui:最;zuo:左作",
                polyTable = "乐:yue,le;长:zhang,chang;重:zhong,chong;调:tiao,diao;传:chuan,zhuan;率:lv,shuai;校:xiao,jiao;秘:mi,bi;" +
            "着:zhao,zhe;藏:cang,zang;弹:tan,dan;行:xing,hang"
            )
        }

        private fun parseCuratedHanziPinyin(
            singleTable: String,
            polyTable: String
        ): Map<Char, List<String>> {
            val out = HashMap<Char, List<String>>(512)
            for (group in singleTable.split(';')) {
                val sep = group.indexOf(':')
                if (sep <= 0) continue
                val reading = listOf(group.substring(0, sep))
                for (idx in (sep + 1) until group.length) {
                    out[group[idx]] = reading
                }
            }
            for (entry in polyTable.split(';')) {
                val sep = entry.indexOf(':')
                if (sep != 1) continue
                out[entry[0]] = entry.substring(2).split(',')
            }
            return out
        }
    }
}

data class TextSearchKeys(
    val rawLower: String,
    val compactLower: String,
    val syllableLists: List<List<String>>,
    val fullPinyins: List<String>,
    val initials: List<String>,
    val digitsOnly: String,
    val t9Fulls: List<String>,
    val t9Initials: List<String>
)

data class IndexedSearchApp<T>(
    val item: T,
    val packageName: String,
    val label: String,
    val keys: TextSearchKeys,
    val packageSegments: List<String>,
    val packageCompact: String
)

object AppQuickSearchMatcher {
    private val GENERIC_PACKAGE_SEGMENTS = setOf(
        "com", "cn", "org", "net", "io", "android", "app", "apps", "mobile", "client"
    )

    fun <T> indexApps(
        apps: List<T>,
        label: (T) -> String,
        packageName: (T) -> String,
        provider: PinyinIndexProvider
    ): List<IndexedSearchApp<T>> = apps.map { app ->
        val lbl = label(app)
        val pkg = packageName(app).trim()
        val pkgLower = pkg.lowercase()
        IndexedSearchApp(
            item = app,
            packageName = pkg,
            label = lbl,
            keys = provider.buildTextSearchKeys(lbl),
            packageSegments = pkgLower.split('.', '_', '-')
                .filter { it.isNotEmpty() && it !in GENERIC_PACKAGE_SEGMENTS },
            packageCompact = pkgLower.filter { it.isLetterOrDigit() }
        )
    }

    fun <T> matchApps(
        indexed: List<IndexedSearchApp<T>>,
        rawQuery: String,
        t9Mode: Boolean = false,
        recentPackages: List<String> = emptyList(),
        maxResults: Int = 24
    ): List<T> {
        val q = cleanQuery(rawQuery)
        val recencyMap = HashMap<String, Int>(recentPackages.size * 2 + 1)
        recentPackages.forEachIndexed { idx, pkg ->
            if (pkg.isNotEmpty() && pkg !in recencyMap) recencyMap[pkg] = recentPackages.size - idx
        }
        if (q.isEmpty()) {
            return indexed.sortedWith(
                compareByDescending<IndexedSearchApp<T>> { recencyMap[it.packageName] ?: 0 }
                    .thenBy { it.label.lowercase() }
            ).take(maxResults).map { it.item }
        }
        val scored = ArrayList<Pair<IndexedSearchApp<T>, Int>>(indexed.size.coerceAtMost(32))
        for (entry in indexed) {
            val s = scoreEntry(entry, q, t9Mode)
            if (s > 0) scored += entry to s
        }
        return scored.sortedWith(
            compareByDescending<Pair<IndexedSearchApp<T>, Int>> { it.second }
                .thenByDescending { recencyMap[it.first.packageName] ?: 0 }
                .thenBy { it.first.label.length }
                .thenBy { it.first.label.lowercase() }
        ).take(maxResults).map { it.first.item }
    }

    fun <T> nextReachableKeys(
        indexed: List<IndexedSearchApp<T>>,
        currentQuery: String,
        candidateKeys: List<Char>,
        t9Mode: Boolean
    ): Set<Char> {
        val q = cleanQuery(currentQuery)
        if (q.isEmpty()) return candidateKeys.toSet()
        val reachable = HashSet<Char>(candidateKeys.size)
        for (c in candidateKeys) {
            val probe = q + c.lowercaseChar()
            if (indexed.any { scoreEntry(it, probe, t9Mode) > 0 }) {
                reachable += c
            }
        }
        return reachable
    }

    fun cleanQuery(raw: String): String = buildString(raw.length) {
        for (ch in raw.trim().lowercase()) {
            if (ch.isLetterOrDigit() || ch in '\u4E00'..'\u9FFF') append(ch)
        }
    }

    fun scoreTextMatch(keys: TextSearchKeys, rawQuery: String, t9Mode: Boolean = false): Int {
        val q = cleanQuery(rawQuery)
        if (q.isEmpty()) return 0
        val base = scoreKeys(keys, q, t9Mode)
        if (base > 0) return base
        if (q.length >= 2 && isOrderedSubsequence(keys.compactLower, q)) return 320
        return 0
    }

    private fun <T> scoreEntry(entry: IndexedSearchApp<T>, q: String, t9Mode: Boolean): Int {
        val k = entry.keys
        val textScore = scoreKeys(k, q, t9Mode)
        if (textScore > 0) return textScore
        if (q.length >= 2 && entry.packageSegments.any { it.startsWith(q) }) return 520
        if (q.length >= 3 && entry.packageCompact.contains(q)) return 460
        if (q.length >= 2) {
            if (isOrderedSubsequence(k.compactLower, q) ||
                k.initials.any { isOrderedSubsequence(it, q) } ||
                k.fullPinyins.any { isOrderedSubsequence(it, q) }
            ) {
                return 340
            }
        }
        return 0
    }

    private fun scoreKeys(k: TextSearchKeys, q: String, t9Mode: Boolean): Int {
        if (k.compactLower == q || k.rawLower == q) return 1000
        if (k.rawLower.startsWith(q) || k.compactLower.startsWith(q)) return 960
        if (k.initials.any { it == q }) return 950
        if (k.fullPinyins.any { it == q }) return 920
        if (k.initials.any { it.startsWith(q) }) return 900
        if (k.digitsOnly.isNotEmpty() && k.digitsOnly == q) return 880
        if (t9Mode && q.all { it in '0'..'9' }) {
            if (k.t9Initials.any { it == q }) return 870
            if (k.t9Initials.any { it.startsWith(q) }) return 835
        }
        if (k.fullPinyins.any { it.startsWith(q) }) return 850
        if (k.digitsOnly.isNotEmpty() && k.digitsOnly.startsWith(q)) return 825
        if (matchesSyllablePrefix(k.syllableLists, q, t9 = false, requireFirstToken = true)) return 805
        if (t9Mode && q.all { it in '0'..'9' }) {
            if (k.t9Fulls.any { it.startsWith(q) }) return 785
            if (matchesSyllablePrefix(k.syllableLists, q, t9 = true, requireFirstToken = true)) return 760
            if (matchesSyllablePrefix(k.syllableLists, q, t9 = true, requireFirstToken = false)) return 700
            if (k.t9Initials.any { it.contains(q) } || k.t9Fulls.any { it.contains(q) }) return 615
        }
        if (k.rawLower.contains(q) || k.compactLower.contains(q)) return 720
        if (matchesSyllablePrefix(k.syllableLists, q, t9 = false, requireFirstToken = false)) return 680
        if (k.fullPinyins.any { it.contains(q) }) return 650
        if (k.initials.any { it.contains(q) }) return 620
        if (k.digitsOnly.isNotEmpty() && k.digitsOnly.contains(q)) return 600
        return 0
    }

    internal fun matchesSyllablePrefix(
        syllableLists: List<List<String>>,
        query: String,
        t9: Boolean = false,
        requireFirstToken: Boolean = true
    ): Boolean {
        if (query.isEmpty() || syllableLists.isEmpty()) return false
        val startRange = if (requireFirstToken) 0..0 else syllableLists.indices
        val memo = HashMap<Int, Boolean>()
        fun dfs(tokIdx: Int, qi: Int): Boolean {
            if (qi == query.length) return true
            if (tokIdx >= syllableLists.size) return false
            val key = (tokIdx shl 8) or qi
            memo[key]?.let { return it }
            val readings = syllableLists[tokIdx]
            var hit = false
            for (raw in readings) {
                val cand = if (t9) PinyinIndexProvider.toT9String(raw) else raw
                if (cand.isEmpty()) continue
                val remaining = query.length - qi
                // Option 1: initial char of token -> move to next token.
                if (cand[0] == query[qi] && dfs(tokIdx + 1, qi + 1)) {
                    hit = true
                    break
                }
                // Option 2: full syllable/word consumed -> move to next token.
                if (cand.length > 1 && remaining >= cand.length &&
                    query.regionMatches(qi, cand, 0, cand.length) &&
                    dfs(tokIdx + 1, qi + cand.length)
                ) {
                    hit = true
                    break
                }
                // Option 3: prefix at end of query -> match complete.
                if (remaining in 2..cand.length && query.regionMatches(qi, cand, 0, remaining)) {
                    hit = true
                    break
                }
            }
            memo[key] = hit
            return hit
        }
        for (start in startRange) {
            if (dfs(start, 0)) return true
        }
        return false
    }

    internal fun isOrderedSubsequence(haystack: String, needle: String): Boolean {
        if (needle.isEmpty()) return true
        if (haystack.length < needle.length) return false
        var ni = 0
        for (ch in haystack) {
            if (ch == needle[ni]) {
                ni++
                if (ni == needle.length) return true
            }
        }
        return false
    }
}
