package com.ibraprogram.ibraandroid.install

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import com.ibraprogram.ibraandroid.IbraApp
import com.ibraprogram.ibraandroid.R
import com.ibraprogram.ibraandroid.work.Notifier
import java.io.File

class InstallResultReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val repo = intent.getStringExtra(Installer.EXTRA_REPO) ?: return
        val name = intent.getStringExtra(Installer.EXTRA_NAME) ?: repo
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm: Intent? = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirm == null) {
                    InstallManager.set(repo, TaskState(Phase.FAILED, message = context.getString(R.string.err_install)))
                    return
                }
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (IbraApp.isForeground) {
                    runCatching { context.startActivity(confirm) }
                        .onFailure { Notifier.confirmInstall(context, repo, name, confirm) }
                } else {
                    Notifier.confirmInstall(context, repo, name, confirm)
                }
                InstallManager.set(repo, TaskState(Phase.INSTALLING))
            }
            PackageInstaller.STATUS_SUCCESS -> {
                intent.getStringExtra(Installer.EXTRA_FILE)?.let { File(it).delete() }
                InstallManager.set(repo, null)
                Notifier.cancelConfirm(context, repo)
                if (!IbraApp.isForeground) Notifier.installed(context, repo, name)
                IbraApp.installsChanged.tryEmit(repo)
            }
            else -> {
                val msg = when (status) {
                    PackageInstaller.STATUS_FAILURE_ABORTED -> null // person pressed cancel
                    PackageInstaller.STATUS_FAILURE_CONFLICT,
                    PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> context.getString(R.string.err_signature)
                    PackageInstaller.STATUS_FAILURE_STORAGE -> context.getString(R.string.err_storage)
                    PackageInstaller.STATUS_FAILURE_INVALID -> context.getString(R.string.err_invalid)
                    PackageInstaller.STATUS_FAILURE_BLOCKED -> context.getString(R.string.err_blocked)
                    else -> intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                        ?: context.getString(R.string.err_install)
                }
                InstallManager.set(repo, if (msg == null) null else TaskState(Phase.FAILED, message = msg))
                Notifier.cancelConfirm(context, repo)
                IbraApp.installsChanged.tryEmit(repo)
            }
        }
    }
}
