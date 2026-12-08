package com.ibraprogram.ibraandroid.install

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import com.ibraprogram.ibraandroid.data.CatalogApp
import java.io.File

object Installer {

    const val EXTRA_REPO = "repo"
    const val EXTRA_NAME = "name"
    const val EXTRA_FILE = "file"
    const val EXTRA_SILENT = "silent"

    /**
     * Installs through PackageInstaller. On Android 12+ an update of an app that
     * IBRA ANDROID installed earlier goes through without asking, like the Play Store.
     * Otherwise Android shows its own "Install / Update" confirmation.
     */
    fun install(ctx: Context, apk: File, app: CatalogApp, silent: Boolean) {
        val pi = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        app.packageName?.let { params.setAppPackageName(it) }
        params.setSize(apk.length())
        if (Build.VERSION.SDK_INT >= 31) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        if (Build.VERSION.SDK_INT >= 26) {
            params.setInstallReason(android.content.pm.PackageManager.INSTALL_REASON_USER)
        }
        val id = pi.createSession(params)
        try {
            pi.openSession(id).use { session ->
                session.openWrite("base.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out, 64 * 1024) }
                    session.fsync(out)
                }
                val intent = Intent(ctx, InstallResultReceiver::class.java)
                    .setPackage(ctx.packageName)
                    .putExtra(EXTRA_REPO, app.repo)
                    .putExtra(EXTRA_NAME, app.name)
                    .putExtra(EXTRA_FILE, apk.absolutePath)
                    .putExtra(EXTRA_SILENT, silent)
                var flags = PendingIntent.FLAG_UPDATE_CURRENT
                if (Build.VERSION.SDK_INT >= 31) flags = flags or PendingIntent.FLAG_MUTABLE
                val pending = PendingIntent.getBroadcast(ctx, id, intent, flags)
                session.commit(pending.intentSender)
            }
        } catch (e: Exception) {
            runCatching { pi.abandonSession(id) }
            throw e
        }
    }
}
