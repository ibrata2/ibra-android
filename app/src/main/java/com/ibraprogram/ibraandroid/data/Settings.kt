package com.ibraprogram.ibraandroid.data

import android.content.Context
import android.content.SharedPreferences

class Settings(ctx: Context) {
    private val p: SharedPreferences = ctx.getSharedPreferences("ibra_settings", Context.MODE_PRIVATE)

    var autoUpdate: Boolean
        get() = p.getBoolean("auto_update", true)
        set(v) = p.edit().putBoolean("auto_update", v).apply()

    var wifiOnly: Boolean
        get() = p.getBoolean("wifi_only", false)
        set(v) = p.edit().putBoolean("wifi_only", v).apply()

    var notifyUpdates: Boolean
        get() = p.getBoolean("notify", true)
        set(v) = p.edit().putBoolean("notify", v).apply()

    var lastNotified: String
        get() = p.getString("last_notified", "") ?: ""
        set(v) = p.edit().putString("last_notified", v).apply()

    var askedNotifications: Boolean
        get() = p.getBoolean("asked_notif", false)
        set(v) = p.edit().putBoolean("asked_notif", v).apply()
}
