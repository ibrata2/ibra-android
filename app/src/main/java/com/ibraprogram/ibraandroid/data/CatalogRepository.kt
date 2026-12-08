package com.ibraprogram.ibraandroid.data

import android.content.Context
import com.ibraprogram.ibraandroid.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Downloads the catalog of all IBRA PROGRAM apps and keeps a copy for offline use. */
object CatalogRepository {

    private val _catalog = MutableStateFlow<Catalog?>(null)
    val catalog: StateFlow<Catalog?> = _catalog
    private val lock = Mutex()

    private fun cacheFile(ctx: Context) = File(ctx.filesDir, "catalog.json")
    private fun controlFile(ctx: Context) = File(ctx.filesDir, "control.json")

    private fun cachedControl(ctx: Context): StoreControl? = runCatching {
        CatalogParser.parseControl(controlFile(ctx).readText())
    }.getOrNull()

    private fun get(url: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("User-Agent", "IBRA-ANDROID/${BuildConfig.VERSION_NAME}")
            setRequestProperty("Cache-Control", "no-cache")
        }
        try {
            if (conn.responseCode != 200) throw IllegalStateException("HTTP ${conn.responseCode}")
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    fun find(repo: String): CatalogApp? = _catalog.value?.all?.firstOrNull { it.repo == repo }

    /** Loads the saved copy (instant, works offline). */
    suspend fun loadCached(ctx: Context): Catalog? = withContext(Dispatchers.IO) {
        if (_catalog.value != null) return@withContext _catalog.value
        val f = cacheFile(ctx)
        if (!f.exists()) return@withContext null
        runCatching { CatalogParser.applyControl(CatalogParser.parse(f.readText()), cachedControl(ctx)) }
            .getOrNull()?.also { _catalog.value = it }
    }

    /** Fetches the newest catalog from GitHub. Throws on network failure. */
    suspend fun refresh(ctx: Context): Catalog = lock.withLock {
        withContext(Dispatchers.IO) {
            // raw.githubusercontent caches for ~5 min; a changing query gets a fresh copy
            val bust = System.currentTimeMillis() / 60_000
            val text = get("${BuildConfig.CATALOG_URL}?t=$bust")
            val parsed = CatalogParser.parse(text)
            cacheFile(ctx).writeText(text)
            // the control panel's choices; if the site can't be reached use the last saved copy
            val control = runCatching {
                val c = get(BuildConfig.CONTROL_URL)
                CatalogParser.parseControl(c).also { controlFile(ctx).writeText(c) }
            }.getOrNull() ?: cachedControl(ctx)
            LiveCheck.prune(parsed.apps)
            withLive(CatalogParser.applyControl(parsed, control)).also { _catalog.value = it }
        }
    }

    /** Puts versions found by "البحث عن تحديثات" on top of the catalog. */
    private fun withLive(c: Catalog): Catalog {
        val live = LiveCheck.overrides()
        if (live.isEmpty()) return c
        fun swap(list: List<CatalogApp>) = list.map { a ->
            live[a.repo]?.let { l ->
                // keep the panel's name / picture / text, take the new version and files
                a.copy(version = l.version, versionName = l.versionName, versionCode = l.versionCode,
                    apks = l.apks, size = l.size, releaseNotes = l.releaseNotes, releasedAt = l.releasedAt)
            } ?: a
        }
        return c.copy(apps = swap(c.apps), all = swap(c.all))
    }

    /** Checks every installed app at its source right now. */
    suspend fun checkLive(ctx: Context): LiveCheck.Result {
        val c = _catalog.value ?: refresh(ctx)
        val r = LiveCheck.run(ctx, c.all)
        _catalog.value = withLive(_catalog.value ?: c)
        return r
    }
}
