package com.ibraprogram.ibraandroid.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.ibraprogram.ibraandroid.R
import com.ibraprogram.ibraandroid.data.CatalogApp
import com.ibraprogram.ibraandroid.ui.MainActivity

object Notifier {
    private const val CH_UPDATES = "updates"
    private const val CH_INSTALL = "installs"
    private const val ID_UPDATES = 1000

    fun createChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CH_UPDATES, ctx.getString(R.string.ch_updates), NotificationManager.IMPORTANCE_DEFAULT)
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_INSTALL, ctx.getString(R.string.ch_installs), NotificationManager.IMPORTANCE_HIGH)
        )
    }

    private fun allowed(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun openApp(ctx: Context, tab: String? = null): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (tab != null) i.putExtra(MainActivity.EXTRA_TAB, tab)
        return PendingIntent.getActivity(ctx, tab.hashCode(), i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    fun updatesAvailable(ctx: Context, apps: List<CatalogApp>) {
        if (!allowed(ctx) || apps.isEmpty()) return
        val title = ctx.resources.getQuantityString(R.plurals.updates_title, apps.size, apps.size)
        val text = apps.joinToString("، ") { it.name }
        val n = NotificationCompat.Builder(ctx, CH_UPDATES)
            .setSmallIcon(R.drawable.ic_notify)
            .setColor(ContextCompat.getColor(ctx, R.color.ibra_red))
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openApp(ctx, MainActivity.TAB_UPDATES))
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(ctx).notify(ID_UPDATES, n) }
    }

    fun clearUpdates(ctx: Context) = NotificationManagerCompat.from(ctx).cancel(ID_UPDATES)

    /** Android needs a tap to install; when we're in the background we ask with a notification. */
    fun confirmInstall(ctx: Context, repo: String, name: String, confirm: Intent) {
        if (!allowed(ctx)) return
        val pi = PendingIntent.getActivity(ctx, repo.hashCode(), confirm,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(ctx, CH_INSTALL)
            .setSmallIcon(R.drawable.ic_notify)
            .setColor(ContextCompat.getColor(ctx, R.color.ibra_red))
            .setContentTitle(ctx.getString(R.string.notif_ready_title, name))
            .setContentText(ctx.getString(R.string.notif_ready_text))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        runCatching { NotificationManagerCompat.from(ctx).notify(repo.hashCode(), n) }
    }

    fun cancelConfirm(ctx: Context, repo: String) =
        NotificationManagerCompat.from(ctx).cancel(repo.hashCode())

    fun installed(ctx: Context, repo: String, name: String) {
        if (!allowed(ctx)) return
        val n = NotificationCompat.Builder(ctx, CH_INSTALL)
            .setSmallIcon(R.drawable.ic_notify)
            .setColor(ContextCompat.getColor(ctx, R.color.ibra_red))
            .setContentTitle(ctx.getString(R.string.notif_done_title, name))
            .setContentIntent(openApp(ctx))
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(ctx).notify(repo.hashCode(), n) }
    }
}
