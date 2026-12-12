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
    /** From tv-apps.json (قسم التلفزيون): another developer's app. */
    val isTv: Boolean = false,
    /** Download page, opened when the APK can't be installed from here. */
    val link: String? = null,
) {
    val displayVersion: String
        get() = versionName.ifBlank { version.removePrefix("v") }
}

data class Catalog(
    val generatedAt: String,
    val site: String,
    /** What the store shows (after the choices made in the control panel). */
    val apps: List<CatalogApp>,
    /** Every app, hidden ones too — used for updating apps already installed. */
    val all: List<CatalogApp> = apps,
    val showOther: Boolean = true,
)

/** One app's settings from the control panel. */
data class AppControl(
    val visible: Boolean,
    val featured: Boolean,
    val order: Int?,
    val name: String?,
    val description: String?,
    val about: String?,
    val icon: String?,
    val category: String?,
)

data class StoreControl(
    val configured: Boolean,
    val autoPublish: Boolean,
    val showOther: Boolean,
    val apps: Map<String, AppControl>,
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
                isTv = o.optBoolean("tv", false),
                link = o.str("link").takeIf { it.startsWith("https://") || it.startsWith("http://") },
            )
        }
        return Catalog(root.str("generatedAt"), root.str("site"), apps)
    }

    fun parseControl(text: String): StoreControl {
        val root = JSONObject(text)
        val apps = HashMap<String, AppControl>()
        root.optJSONObject("apps")?.let { o ->
            val keys = o.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = o.optJSONObject(k) ?: continue
                apps[k] = AppControl(
                    visible = v.optBoolean("visible", true),
                    featured = v.optBoolean("featured", false),
                    order = if (v.has("order") && !v.isNull("order")) v.optInt("order") else null,
                    name = v.str("name").ifBlank { null },
                    description = v.str("description").ifBlank { null },
                    about = v.str("about").ifBlank { null },
                    icon = v.str("icon").takeIf { it.startsWith("https://") },
                    category = v.str("category").ifBlank { null },
                )
            }
        }
        return StoreControl(
            configured = root.str("updatedAt").isNotBlank(),
            autoPublish = root.optBoolean("autoPublish", false),
            showOther = root.optBoolean("showOther", true),
            apps = apps,
        )
    }

    /**
     * Applies the control panel: hides what he turned off, new apps wait for
     * approval (unless auto-publish is on), renames / re-describes, puts
     * featured apps first and keeps his order.
     */
    fun applyControl(catalog: Catalog, control: StoreControl?): Catalog {
        if (control == null || !control.configured) return catalog.copy(all = catalog.apps)
        val all = catalog.apps.map { a ->
            val c = control.apps[a.repo] ?: return@map a
            a.copy(
                name = c.name ?: a.name,
                description = c.description ?: a.description,
                about = c.about ?: a.about,
                icon = c.icon ?: a.icon,
                category = c.category ?: a.category,
            )
        }
        val index = catalog.apps.withIndex().associate { it.value.repo to it.index }
        val shown = all.filter { a ->
            val c = control.apps[a.repo]
            // TV apps show unless he hides them in the control panel
            val on = c?.visible ?: (a.isTv || control.autoPublish)
            on && (a.isAndroid || a.isTv || control.showOther)
        }.sortedWith(
            compareByDescending<CatalogApp> { control.apps[it.repo]?.featured == true }
                .thenBy { control.apps[it.repo]?.order ?: (5000 + (index[it.repo] ?: 0)) }
        )
        return Catalog(catalog.generatedAt, catalog.site, shown, all, control.showOther)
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
