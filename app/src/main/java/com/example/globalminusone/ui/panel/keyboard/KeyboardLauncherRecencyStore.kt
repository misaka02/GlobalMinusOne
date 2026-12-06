package com.example.globalminusone.ui.panel.keyboard

import android.content.Context
import androidx.compose.runtime.mutableIntStateOf
import com.example.globalminusone.data.AppAppearanceOverride
import com.example.globalminusone.data.policy.AppQuickSearchMatcher
import com.example.globalminusone.data.policy.IndexedSearchApp
import com.example.globalminusone.data.policy.computeFrecencyRankOrder
import com.example.globalminusone.system.AppAndIntentLauncher
import com.example.globalminusone.ui.PlatformPinyinProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Lightweight persisted MRU + launch-frequency store backed by private SharedPreferences so
 * frequently opened apps remain pinned in the closest thumb slots across service restarts.
 */
internal object KeyboardLauncherRecencyStore {
    private const val PREFS_NAME = "gmo_kbd_launcher_recency"
    private const val KEY_RECENTS = "recents_csv"
    private const val KEY_COUNTS = "counts_csv"
    private const val MAX_ITEMS = 36

    private val lock = Any()
    private val recents = ArrayDeque<String>(MAX_ITEMS + 2)
    private val counts = HashMap<String, Int>(MAX_ITEMS + 2)
    private val revision = mutableIntStateOf(0)

    @Volatile
    private var loaded = false

    fun ensureLoaded(context: Context) {
        if (loaded) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val rawRecents = prefs.getString(KEY_RECENTS, "").orEmpty()
        val rawCounts = prefs.getString(KEY_COUNTS, "").orEmpty()
        synchronized(lock) {
            if (loaded) return
            recents.clear()
            counts.clear()
            rawRecents.split('\n').forEach { line ->
                val pkg = line.trim()
                if (pkg.isNotEmpty() && pkg !in recents && recents.size < MAX_ITEMS) {
                    recents.addLast(pkg)
                }
            }
            rawCounts.split('\n').forEach { entry ->
                val sep = entry.indexOf('=')
                if (sep > 0 && sep < entry.length - 1) {
                    val pkg = entry.substring(0, sep).trim()
                    val count = entry.substring(sep + 1).toIntOrNull() ?: 0
                    if (pkg.isNotEmpty() && count > 0) {
                        counts[pkg] = count.coerceAtMost(9999)
                    }
                }
            }
            loaded = true
            revision.intValue += 1
        }
    }

    fun snapshot(): Pair<Int, List<String>> = synchronized(lock) {
        revision.intValue to computeFrecencyRankOrder(counts, recents.toList(), MAX_ITEMS)
    }

    fun recordLaunch(context: Context, packageName: String) {
        ensureLoaded(context)
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return
        val serializedRecents: String
        val serializedCounts: String
        synchronized(lock) {
            recents.remove(pkg)
            recents.addFirst(pkg)
            while (recents.size > MAX_ITEMS) recents.removeLast()
            counts[pkg] = ((counts[pkg] ?: 0) + 1).coerceAtMost(9999)
            revision.intValue += 1
            serializedRecents = recents.joinToString("\n")
            serializedCounts = counts.entries.joinToString("\n") { (k, v) -> "$k=$v" }
        }
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_RECENTS, serializedRecents)
            .putString(KEY_COUNTS, serializedCounts)
            .apply()
    }
}

internal data class KeyboardSearchMatchWindow(
    val candidates: List<KeyboardCandidateEntry> = emptyList(),
    val reachableKeys: Set<Char>? = null,
    val isReady: Boolean = false
)

/**
 * Process-shared app search index and bounded Top-K matcher so multiple keyboard launcher cards
 * share one background index build and never block keystrokes with synchronous Int.MAX_VALUE sorts.
 */
internal object KeyboardSharedAppIndexCache {
    const val DEFAULT_TOP_K_WINDOW = 48
    const val EXPANDED_TOP_K_WINDOW = 240

    private val buildMutex = Mutex()
    @Volatile private var cachedKey: Pair<Int, Int>? = null
    @Volatile private var cachedIndex: List<IndexedSearchApp<KeyboardCandidateEntry>> = emptyList()

    fun peekCached(listGen: Int, appearancesHash: Int): List<IndexedSearchApp<KeyboardCandidateEntry>>? =
        cachedIndex.takeIf { cachedKey == (listGen to appearancesHash) && it.isNotEmpty() }

    suspend fun getOrBuild(
        context: Context,
        listGen: Int,
        appearances: Map<String, AppAppearanceOverride>,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        computeDispatcher: CoroutineDispatcher = Dispatchers.Default
    ): List<IndexedSearchApp<KeyboardCandidateEntry>> {
        val key = listGen to appearances.hashCode()
        peekCached(listGen, key.second)?.let { return it }
        return buildMutex.withLock {
            peekCached(listGen, key.second)?.let { return@withLock it }
            val apps = withContext(ioDispatcher) { AppAndIntentLauncher.getInstalledApps(context) }
            val built = withContext(computeDispatcher) {
                val entries = apps.map { app ->
                    val custom = appearances[app.packageName]
                    KeyboardCandidateEntry(
                        packageName = app.packageName,
                        label = custom?.displayName?.takeIf { it.isNotBlank() } ?: app.label,
                        iconUri = custom?.iconUri.orEmpty()
                    )
                }
                AppQuickSearchMatcher.indexApps(
                    apps = entries,
                    label = { it.label },
                    packageName = { it.packageName },
                    provider = PlatformPinyinProvider.instance
                )
            }
            cachedIndex = built
            cachedKey = key
            built
        }
    }

    fun computeBoundedMatchWindow(
        indexedApps: List<IndexedSearchApp<KeyboardCandidateEntry>>,
        query: String,
        isT9: Boolean,
        recentPackages: List<String>,
        maxWindow: Int = DEFAULT_TOP_K_WINDOW,
        t9Chars: List<Char> = T9_SEARCH_CHARS,
        qwertyChars: List<Char> = QWERTY_SEARCH_CHARS
    ): KeyboardSearchMatchWindow {
        if (indexedApps.isEmpty()) return KeyboardSearchMatchWindow(emptyList(), null, isReady = false)
        val safeLimit = maxWindow.coerceIn(1, EXPANDED_TOP_K_WINDOW)
        val matched = AppQuickSearchMatcher.matchApps(
            indexedApps, query, t9Mode = isT9, recentPackages = recentPackages, maxResults = safeLimit
        )
        val reachable = if (query.isEmpty()) null else {
            AppQuickSearchMatcher.nextReachableKeys(
                indexedApps, query, if (isT9) t9Chars else qwertyChars, isT9
            )
        }
        return KeyboardSearchMatchWindow(candidates = matched, reachableKeys = reachable, isReady = true)
    }

    fun clear() {
        cachedKey = null
        cachedIndex = emptyList()
    }

    fun resetForTests() = clear()
}
