package com.ibraprogram.ibraandroid.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build

enum class AppStatus { INSTALL, UPDATE, OPEN, INCOMPATIBLE, OTHER }

data class AppRow(
    val app: CatalogApp,
    val status: AppStatus,
    val installedVersion: String?,
)

object Installed {

    @Suppress("DEPRECATION")
    fun info(ctx: Context, pkg: String?): PackageInfo? {
        if (pkg.isNullOrBlank()) return null
        return try {
            if (Build.VERSION.SDK_INT >= 33) {
                ctx.packageManager.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
            } else {
                ctx.packageManager.getPackageInfo(pkg, 0)
            }
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
    }

    @Suppress("DEPRECATION")
    fun versionCode(p: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else p.versionCode.toLong()

    fun status(ctx: Context, app: CatalogApp): AppRow {
        if (!app.isAndroid || app.packageName == null) return AppRow(app, AppStatus.OTHER, null)
        val p = info(ctx, app.packageName)
        val status = when {
            p == null && Build.VERSION.SDK_INT < app.minSdk -> AppStatus.INCOMPATIBLE
            p == null -> AppStatus.INSTALL
            versionCode(p) < app.versionCode -> AppStatus.UPDATE
            else -> AppStatus.OPEN
        }
        return AppRow(app, status, p?.versionName)
    }

    fun icon(ctx: Context, pkg: String?): Drawable? {
        val p = info(ctx, pkg) ?: return null
        return runCatching { p.applicationInfo?.loadIcon(ctx.packageManager) }.getOrNull()
    }

    fun launchIntent(ctx: Context, pkg: String): Intent? {
        val pm = ctx.packageManager
        return pm.getLaunchIntentForPackage(pkg)
            ?: pm.getLeanbackLaunchIntentForPackage(pkg)
    }

    /** Who installed [pkg]; IBRA ANDROID can update its own installs silently. */
    @Suppress("DEPRECATION")
    fun installerOf(ctx: Context, pkg: String): String? = runCatching {
        if (Build.VERSION.SDK_INT >= 30) {
            ctx.packageManager.getInstallSourceInfo(pkg).installingPackageName
        } else {
            ctx.packageManager.getInstallerPackageName(pkg)
        }
    }.getOrNull()

    fun deviceAbis(): List<String> = Build.SUPPORTED_ABIS.toList()
}
