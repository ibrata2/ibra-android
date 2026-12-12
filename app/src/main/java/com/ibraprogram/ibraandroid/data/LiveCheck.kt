package com.ibraprogram.ibraandroid.data

import android.content.Context
import com.ibraprogram.ibraandroid.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL

/**
 * "البحث عن تحديثات للتطبيقات": asks the source of each installed app directly
 * for its newest release, so a version published a minute ago shows up now
 * instead of waiting for the hourly catalog.
 */
object LiveCheck {

    data class Result(val updates: Int, val checked: Int, val failed: Boolean)

    /** Newer releases found live, by repo; merged into the catalog until it catches up. */
    private val found = HashMap<String, CatalogApp>()

    @Synchronized
    fun overrides(): Map<String, CatalogApp> = HashMap(found)

    /** Keeps only finds that the fresh catalog doesn't already contain. */
    @Synchronized
    fun prune(catalogApps: List<CatalogApp>) {
        val byRepo = catalogApps.associateBy { it.repo }
        found.keys.toList().forEach { repo ->
            val live = found[repo] ?: return@forEach
            val cat = byRepo[repo]
            if (cat != null && cat.apks.any { a -> live.apks.any { it.url == a.url } }) found.remove(repo)
        }
    }

    private fun norm(v: String?) = v.orEmpty().trim().removePrefix("v").removePrefix("V").lowercase()

    suspend fun run(ctx: Context, apps: List<CatalogApp>): Result = withContext(Dispatchers.IO) {
        val targets = apps.filter { !it.isTv && it.isAndroid && it.packageName != null && Installed.info(ctx, it.packageName) != null }
        val gate = Semaphore(4)
        var failed = false
        val results = coroutineScope {
            targets.map { app ->
                async {
                    gate.withPermit {
                        runCatching { latest(app) }.onFailure { failed = true }.getOrNull()
                    }
                }
            }.awaitAll()
        }
        var updates = 0
        synchronized(this@LiveCheck) {
            for ((i, live) in results.withIndex()) {
                val app = targets[i]
                if (live == null) continue
                val sameAsCatalog = app.apks.any { a -> live.apks.any { it.url == a.url } }
                val installed = Installed.info(ctx, app.packageName) ?: continue
                val alreadyHave = norm(installed.versionName) == norm(live.versionName) ||
                    norm(installed.versionName) == norm(live.version)
                if (!sameAsCatalog && !alreadyHave) {
                    // newer than what the catalog knows: mark it as one step above the installed version
                    found[app.repo] = live.copy(versionCode = Installed.versionCode(installed) + 1)
                    updates++
                } else {
                    found.remove(app.repo)
                }
            }
        }
        Result(updates, targets.size, failed && results.all { it == null })
    }

    /** Newest stable release with an APK, shaped like the catalog entry. */
    private fun latest(app: CatalogApp): CatalogApp? {
        val url = "https://api.github.com/repos/${BuildConfig.SOURCE_OWNER}/${app.repo}/releases?per_page=8"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "IBRA-ANDROID/${BuildConfig.VERSION_NAME}")
        }
        val text = try {
            if (conn.responseCode != 200) throw IllegalStateException("HTTP ${conn.responseCode}")
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
        val arr = JSONArray(text)
        for (i in 0 until arr.length()) {
            val r = arr.optJSONObject(i) ?: continue
            if (r.optBoolean("draft") || r.optBoolean("prerelease")) continue
            val assets = r.optJSONArray("assets") ?: continue
            val apks = ArrayList<ApkFile>()
            for (j in 0 until assets.length()) {
                val a = assets.optJSONObject(j) ?: continue
                val name = a.optString("name")
                if (!name.endsWith(".apk", true)) continue
                apks += ApkFile(name, a.optString("browser_download_url"), a.optLong("size"), abiOf(name))
            }
            if (apks.isEmpty()) continue
            apks.sortByDescending { score(it.name) }
            val tag = r.optString("tag_name")
            return app.copy(
                version = tag,
                versionName = norm(tag),
                apks = apks,
                size = apks.first().size,
                releaseNotes = r.optString("body").take(3000).ifBlank { app.releaseNotes },
                releasedAt = r.optString("published_at"),
            )
        }
        return null
    }

    private fun abiOf(name: String): String {
        val n = name.lowercase()
        return when {
            "universal" in n -> "universal"
            "arm64" in n || "aarch64" in n -> "arm64-v8a"
            "armeabi" in n || "armv7" in n -> "armeabi-v7a"
            "x86_64" in n || "x64" in n -> "x86_64"
            "x86" in n -> "x86"
            else -> "universal"
        }
    }

    private fun score(name: String): Int {
        val n = name.lowercase()
        var s = 0
        if ("debug" in n) s -= 100
        if ("unsigned" in n) s -= 50
        if (abiOf(n) == "universal") s += 20
        return s
    }
}
