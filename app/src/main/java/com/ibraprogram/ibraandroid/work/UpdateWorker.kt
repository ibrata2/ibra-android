package com.ibraprogram.ibraandroid.work

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.ibraprogram.ibraandroid.data.AppStatus
import com.ibraprogram.ibraandroid.data.CatalogRepository
import com.ibraprogram.ibraandroid.data.Installed
import com.ibraprogram.ibraandroid.data.Settings
import com.ibraprogram.ibraandroid.install.InstallManager
import com.ibraprogram.ibraandroid.install.Installer
import java.util.concurrent.TimeUnit

/**
 * Runs every few hours in the background: downloads the catalog, finds new
 * versions of installed IBRA apps and updates them (silently when Android
 * allows it, otherwise with a notification).
 */
class UpdateWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val settings = Settings(ctx)
        val catalog = runCatching { CatalogRepository.refresh(ctx) }.getOrElse { return Result.retry() }
        val updates = catalog.apps.map { Installed.status(ctx, it) }
            .filter { it.status == AppStatus.UPDATE }
            .map { it.app }
        if (updates.isEmpty()) {
            Notifier.clearUpdates(ctx)
            settings.lastNotified = ""
            return Result.success()
        }

        val leftover = ArrayList(updates)
        if (settings.autoUpdate && Build.VERSION.SDK_INT >= 31) {
            // IBRA ANDROID itself last: updating it restarts this process
            for (app in updates.sortedBy { it.isSelf }) {
                val pkg = app.packageName ?: continue
                val ours = pkg == ctx.packageName || Installed.installerOf(ctx, pkg) == ctx.packageName
                if (!ours || InstallManager.isBusy(app.repo)) continue
                runCatching {
                    val file = InstallManager.download(ctx, app) { }
                    Installer.install(ctx, file, app, silent = true)
                    leftover.remove(app)
                }
            }
        }

        if (settings.notifyUpdates && leftover.isNotEmpty()) {
            val key = leftover.joinToString(",") { "${it.repo}:${it.versionCode}" }
            if (key != settings.lastNotified) {
                Notifier.updatesAvailable(ctx, leftover)
                settings.lastNotified = key
            }
        }
        return Result.success()
    }

    companion object {
        private const val NAME = "ibra-auto-update"

        fun schedule(ctx: Context) {
            val wifi = Settings(ctx).wifiOnly
            val req = PeriodicWorkRequestBuilder<UpdateWorker>(4, TimeUnit.HOURS, 1, TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(if (wifi) NetworkType.UNMETERED else NetworkType.CONNECTED)
                        .setRequiresStorageNotLow(true)
                        .build()
                )
                .build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
        }
    }
}

/** Re-arms the update check after a reboot or after IBRA ANDROID updates itself. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        UpdateWorker.schedule(context)
    }
}
