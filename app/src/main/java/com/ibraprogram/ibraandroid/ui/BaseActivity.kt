package com.ibraprogram.ibraandroid.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import android.text.format.Formatter
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import coil.dispose
import coil.load
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.ibraprogram.ibraandroid.R
import com.ibraprogram.ibraandroid.data.AppStatus
import com.ibraprogram.ibraandroid.data.CatalogApp
import com.ibraprogram.ibraandroid.data.CatalogRepository
import com.ibraprogram.ibraandroid.data.Installed
import com.ibraprogram.ibraandroid.install.InstallManager
import com.ibraprogram.ibraandroid.install.Phase
import com.ibraprogram.ibraandroid.install.TaskState

/** Shared install / open / uninstall behaviour for every screen. */
abstract class BaseActivity : AppCompatActivity() {

    private var pendingInstall: String? = null

    /** Android 15 draws behind the system bars; keep content clear of them. */
    protected fun applyInsets(root: View) {
        val l = root.paddingLeft
        val t = root.paddingTop
        val r = root.paddingRight
        val b = root.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.updatePadding(left = l + bars.left, top = t + bars.top, right = r + bars.right,
                bottom = b + maxOf(bars.bottom, ime.bottom))
            insets
        }
    }

    override fun onResume() {
        super.onResume()
        val repo = pendingInstall ?: return
        if (canInstall()) {
            pendingInstall = null
            CatalogRepository.find(repo)?.let { InstallManager.start(this, it) }
        }
    }

    private fun canInstall(): Boolean =
        Build.VERSION.SDK_INT < 26 || packageManager.canRequestPackageInstalls()

    fun startInstall(app: CatalogApp) {
        if (canInstall()) {
            InstallManager.start(this, app)
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.perm_install_title)
            .setMessage(R.string.perm_install_text)
            .setPositiveButton(R.string.perm_go) { _, _ ->
                pendingInstall = app.repo
                if (Build.VERSION.SDK_INT >= 26) {
                    val i = Intent(AndroidSettings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))
                    try { startActivity(i) } catch (_: ActivityNotFoundException) {
                        startActivity(Intent(AndroidSettings.ACTION_SECURITY_SETTINGS))
                    }
                }
            }
            .setNegativeButton(R.string.act_cancel, null)
            .show()
    }

    fun handleAction(app: CatalogApp, status: AppStatus) {
        val task = InstallManager.tasks.value[app.repo]
        if (task != null && task.phase == Phase.DOWNLOADING) {
            InstallManager.cancel(app.repo)
            return
        }
        if (task != null && task.phase == Phase.INSTALLING) return
        when (status) {
            AppStatus.INSTALL, AppStatus.UPDATE -> startInstall(app)
            AppStatus.OPEN -> openApp(app)
            AppStatus.OTHER -> app.link?.let { openUrl(it) } ?: openUrl(CatalogRepository.catalog.value?.site?.ifBlank { null } ?: SITE)
            AppStatus.INCOMPATIBLE -> Unit
        }
    }

    fun openApp(app: CatalogApp) {
        val pkg = app.packageName ?: return
        val i = Installed.launchIntent(this, pkg)
        if (i == null) {
            Toast.makeText(this, R.string.err_open, Toast.LENGTH_SHORT).show()
            return
        }
        try { startActivity(i) } catch (_: Exception) {
            Toast.makeText(this, R.string.err_open, Toast.LENGTH_SHORT).show()
        }
    }

    fun uninstall(app: CatalogApp) {
        val pkg = app.packageName ?: return
        MaterialAlertDialogBuilder(this)
            .setMessage(getString(R.string.uninstall_confirm, app.name))
            .setPositiveButton(R.string.act_uninstall) { _, _ ->
                runCatching {
                    @Suppress("DEPRECATION")
                    startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")))
                }
            }
            .setNegativeButton(R.string.act_cancel, null)
            .show()
    }

    fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, url, Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        const val SITE = "https://ibraprogram.netlify.app/"
    }
}

object UiKit {

    fun size(ctx: Context, bytes: Long): String =
        if (bytes <= 0) "" else Formatter.formatShortFileSize(ctx, bytes)

    /** Shows the installed app's real icon, else the catalog picture, else the first letter. */
    fun bindIcon(box: View, app: CatalogApp) {
        val ctx = box.context
        val letter = box.findViewById<TextView>(R.id.letter)
        val image = box.findViewById<ImageView>(R.id.icon)
        letter.text = app.name.trim().take(1).uppercase()
        image.dispose()
        image.visibility = View.INVISIBLE
        val local = Installed.icon(ctx, app.packageName)
        if (local != null) {
            image.setImageDrawable(local)
            image.visibility = View.VISIBLE
            return
        }
        val url = app.icon ?: return
        image.load(url) {
            crossfade(true)
            listener(
                onSuccess = { _, _ -> image.visibility = View.VISIBLE },
                onError = { _, _ -> image.visibility = View.INVISIBLE },
            )
        }
    }

    fun styleAction(b: com.google.android.material.button.MaterialButton, tonal: Boolean, muted: Boolean = false) {
        val ctx = b.context
        if (muted) {
            b.backgroundTintList = android.content.res.ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.ibra_stroke))
            b.setTextColor(ContextCompat.getColor(ctx, R.color.ibra_muted))
            return
        }
        b.backgroundTintList = android.content.res.ColorStateList.valueOf(
            ContextCompat.getColor(ctx, if (tonal) R.color.ibra_red_soft else R.color.ibra_red))
        b.setTextColor(if (tonal) ContextCompat.getColor(ctx, R.color.ibra_red) else android.graphics.Color.WHITE)
    }

    fun bindProgress(p: com.google.android.material.progressindicator.LinearProgressIndicator, task: TaskState?) {
        val wantIndeterminate = when (task?.phase) {
            Phase.DOWNLOADING -> task.progress < 0
            Phase.INSTALLING -> true
            else -> {
                p.visibility = View.GONE
                return
            }
        }
        if (p.isIndeterminate != wantIndeterminate) {
            p.visibility = View.INVISIBLE // indeterminate can only change while hidden
            p.isIndeterminate = wantIndeterminate
        }
        if (!wantIndeterminate && task != null) p.setProgressCompat(task.progress, true)
        p.visibility = View.VISIBLE
    }

    fun actionLabel(ctx: Context, status: AppStatus, task: TaskState?): String = when {
        task?.phase == Phase.DOWNLOADING -> ctx.getString(R.string.act_cancel)
        task?.phase == Phase.INSTALLING -> ctx.getString(R.string.waiting)
        task?.phase == Phase.FAILED -> ctx.getString(R.string.act_retry)
        status == AppStatus.INSTALL -> ctx.getString(R.string.act_install)
        status == AppStatus.UPDATE -> ctx.getString(R.string.act_update)
        status == AppStatus.OPEN -> ctx.getString(R.string.act_open)
        status == AppStatus.INCOMPATIBLE -> ctx.getString(R.string.act_incompatible)
        else -> ctx.getString(R.string.act_view)
    }

    fun statusText(ctx: Context, task: TaskState?): String? = when (task?.phase) {
        Phase.DOWNLOADING -> ctx.getString(R.string.downloading, task.progress.coerceAtLeast(0))
        Phase.INSTALLING -> ctx.getString(R.string.installing)
        Phase.FAILED -> task.message ?: ctx.getString(R.string.err_install)
        else -> null
    }

    fun platformNames(ctx: Context, list: List<String>): String = list.joinToString("، ") {
        when (it) {
            "android" -> ctx.getString(R.string.platform_android)
            "windows" -> ctx.getString(R.string.platform_windows)
            "ios" -> ctx.getString(R.string.platform_ios)
            "mac" -> ctx.getString(R.string.platform_mac)
            "linux" -> ctx.getString(R.string.platform_linux)
            else -> it
        }
    }

    fun androidName(sdk: Int): String = when {
        sdk <= 21 -> "5.0"
        sdk == 22 -> "5.1"
        sdk == 23 -> "6"
        sdk == 24 -> "7"
        sdk == 25 -> "7.1"
        sdk == 26 -> "8"
        sdk == 27 -> "8.1"
        sdk == 28 -> "9"
        sdk == 29 -> "10"
        sdk == 30 -> "11"
        sdk == 31 -> "12"
        sdk == 32 -> "12L"
        sdk == 33 -> "13"
        sdk == 34 -> "14"
        sdk == 35 -> "15"
        else -> "16+"
    }
}
