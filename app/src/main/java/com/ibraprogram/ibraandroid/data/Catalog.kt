package com.ibraprogram.ibraandroid.data

import org.json.JSONArray
import org.json.JSONObject

data class ApkFile(
    val name: String,
    val url: String,
    val size: Long,
    val abi: String,
)

data class CatalogApp(
    val repo: String,
    val isAndroid: Boolean,
    val name: String,
    val description: String,
    val about: String,
    val category: String,
    val version: String,
    val versionName: String,
    val versionCode: Long,
    val packageName: String?,
    val minSdk: Int,
    val size: Long,
    val icon: String?,
    val screenshots: List<String>,
    val releaseNotes: String,
    val releasedAt: String,
    val platforms: List<String>,
    val apks: List<ApkFile>,
    val isSelf: Boolean,
) {
    val displayVersion: String
        get() = versionName.ifBlank { version.removePrefix("v") }
}

data class Catalog(
    val generatedAt: String,
    val site: String,
    val apps: List<CatalogApp>,
)

object CatalogParser {

    fun parse(text: String): Catalog {
        val root = JSONObject(text)
        val arr = root.optJSONArray("apps") ?: JSONArray()
        val apps = ArrayList<CatalogApp>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val repo = o.optString("repo")
            if (repo.isBlank()) continue
            apps += CatalogApp(
                repo = repo,
                isAndroid = o.optString("kind") == "android",
                name = o.optString("name").ifBlank { repo },
                description = o.optString("description"),
                about = o.optString("about"),
                category = o.optString("category"),
                version = o.optString("version"),
                versionName = o.str("versionName"),
                versionCode = o.optLong("versionCode", 0L),
                packageName = o.str("package").ifBlank { null },
                minSdk = o.optInt("minSdk", 1),
                size = o.optLong("size", 0L),
                icon = o.str("icon").ifBlank { null },
                screenshots = o.optJSONArray("screenshots").strings(),
                releaseNotes = o.str("releaseNotes"),
                releasedAt = o.str("releasedAt"),
                platforms = o.optJSONArray("platforms").strings(),
                apks = o.optJSONArray("apks").let { a ->
                    val list = ArrayList<ApkFile>()
                    if (a != null) for (j in 0 until a.length()) {
                        val f = a.optJSONObject(j) ?: continue
                        val url = f.optString("url")
                        if (url.startsWith("https://")) {
                            list += ApkFile(f.optString("name"), url, f.optLong("size", 0L), f.optString("abi", "universal"))
                        }
                    }
                    list
                },
                isSelf = o.optBoolean("self", false),
            )
        }
        return Catalog(root.str("generatedAt"), root.str("site"), apps)
    }

    /** null-safe string (org.json returns "null" for JSON nulls with optString). */
    private fun JSONObject.str(key: String): String =
        if (isNull(key)) "" else optString(key, "")

    private fun JSONArray?.strings(): List<String> {
        if (this == null) return emptyList()
        val out = ArrayList<String>(length())
        for (i in 0 until length()) {
            val s = optString(i, "")
            if (s.isNotBlank() && s != "null") out += s
        }
        return out
    }

    /**
     * Picks the APK for this device: universal first, then the first ABI the
     * device supports (in the device's own preference order), then anything.
     */
    fun pickApk(apks: List<ApkFile>, deviceAbis: List<String>): ApkFile? {
        if (apks.isEmpty()) return null
        apks.firstOrNull { it.abi == "universal" && !it.name.contains("debug", true) }?.let { return it }
        for (abi in deviceAbis) {
            apks.firstOrNull { it.abi == abi }?.let { return it }
        }
        return apks.first()
    }
}
