package com.ibraprogram.ibraandroid.install

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import com.ibraprogram.ibraandroid.BuildConfig
import java.io.File
import java.security.MessageDigest

/** Signature checks: is this copy of IBRA ANDROID genuine, and is a downloaded APK safe to install? */
object Integrity {
    /** Old key (2025, made public by mistake) and the new private key (2026). */
    const val OLD = "0F0BC45E820C92CD289DC877C201EE8005B7AEACA1E1320FED781F1EFEA74C08"
    const val NEW = "252F870FDFB1B5ECDBA29FD22671ADB613F09F872D8D4D2C34D371859889C6A9"

    private fun sha(b: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02X".format(it) }

    @Suppress("DEPRECATION")
    private val flags get() =
        if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES

    @Suppress("DEPRECATION")
    private fun signers(pi: PackageInfo?): Set<String> {
        if (pi == null) return emptySet()
        return if (Build.VERSION.SDK_INT >= 28) {
            val si = pi.signingInfo ?: return emptySet()
            val arr = if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
            (arr ?: emptyArray()).map { sha(it.toByteArray()) }.toSet()
        } else {
            (pi.signatures ?: emptyArray()).map { sha(it.toByteArray()) }.toSet()
        }
    }

    fun ofInstalled(ctx: Context, pkg: String): Set<String> =
        try { signers(ctx.packageManager.getPackageInfo(pkg, flags)) } catch (e: Exception) { emptySet() }

    fun ofArchive(ctx: Context, apk: File): Set<String> =
        try { signers(ctx.packageManager.getPackageArchiveInfo(apk.path, flags)) } catch (e: Exception) { emptySet() }

    /** False when somebody re-signed / modified this app. */
    fun selfGenuine(ctx: Context): Boolean {
        if (BuildConfig.DEBUG) return true
        val s = ofInstalled(ctx, ctx.packageName)
        if (s.isEmpty()) return true
        return if (Build.VERSION.SDK_INT >= 28) NEW in s else (OLD in s || NEW in s)
    }

    /** Throws when the downloaded file is not the real app. */
    fun checkBeforeInstall(ctx: Context, apk: File, pkg: String?) {
        val got = ofArchive(ctx, apk)
        if (got.isEmpty()) return
        if (pkg == ctx.packageName) {
            val ok = if (Build.VERSION.SDK_INT >= 28) NEW in got else (OLD in got || NEW in got)
            if (!ok) { apk.delete(); throw IllegalStateException("تحديث IBRA ANDROID هذا مو أصلي — انلغى التثبيت") }
            return
        }
        if (pkg == null) return
        val have = ofInstalled(ctx, pkg)
        if (have.isNotEmpty() && have.intersect(got).isEmpty()) {
            apk.delete()
            throw IllegalStateException("هذا الملف مو أصلي — توقيعه يختلف عن التطبيق المنصب، انلغى التثبيت")
        }
    }
}
