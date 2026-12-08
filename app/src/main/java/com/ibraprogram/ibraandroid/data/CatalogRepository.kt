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

    fun find(repo: String): CatalogApp? = _catalog.value?.apps?.firstOrNull { it.repo == repo }

    /** Loads the saved copy (instant, works offline). */
    suspend fun loadCached(ctx: Context): Catalog? = withContext(Dispatchers.IO) {
        if (_catalog.value != null) return@withContext _catalog.value
        val f = cacheFile(ctx)
        if (!f.exists()) return@withContext null
        runCatching { CatalogParser.parse(f.readText()) }.getOrNull()?.also { _catalog.value = it }
    }

    /** Fetches the newest catalog from GitHub. Throws on network failure. */
    suspend fun refresh(ctx: Context): Catalog = lock.withLock {
        withContext(Dispatchers.IO) {
            // raw.githubusercontent caches for ~5 min; a changing query gets a fresh copy
            val bust = System.currentTimeMillis() / 60_000
            val conn = (URL("${BuildConfig.CATALOG_URL}?t=$bust").openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "IBRA-ANDROID/${BuildConfig.VERSION_NAME}")
                setRequestProperty("Cache-Control", "no-cache")
            }
            try {
                if (conn.responseCode != 200) throw IllegalStateException("HTTP ${conn.responseCode}")
                val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val parsed = CatalogParser.parse(text)
                cacheFile(ctx).writeText(text)
                _catalog.value = parsed
                parsed
            } finally {
                conn.disconnect()
            }
        }
    }
}
