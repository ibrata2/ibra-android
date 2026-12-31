package com.ibraprogram.ibraandroid.install

import android.content.Context
import com.ibraprogram.ibraandroid.BuildConfig
import com.ibraprogram.ibraandroid.data.CatalogApp
import com.ibraprogram.ibraandroid.data.CatalogParser
import com.ibraprogram.ibraandroid.data.Installed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

enum class Phase { DOWNLOADING, INSTALLING, DONE, FAILED }

data class TaskState(val phase: Phase, val progress: Int = -1, val message: String? = null)

/** Downloads APKs with progress and hands them to the system installer. */
object InstallManager {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = HashMap<String, Job>()

    private val _tasks = MutableStateFlow<Map<String, TaskState>>(emptyMap())
    val tasks: StateFlow<Map<String, TaskState>> = _tasks

    fun isBusy(repo: String): Boolean =
        _tasks.value[repo]?.phase.let { it == Phase.DOWNLOADING || it == Phase.INSTALLING }

    fun set(repo: String, state: TaskState?) {
        _tasks.update { m -> if (state == null) m - repo else m + (repo to state) }
    }

    fun start(ctx: Context, app: CatalogApp, silent: Boolean = false) {
        if (isBusy(app.repo)) return
        val appCtx = ctx.applicationContext
        set(app.repo, TaskState(Phase.DOWNLOADING, 0))
        jobs[app.repo] = scope.launch {
            try {
                val file = download(appCtx, app) { p -> set(app.repo, TaskState(Phase.DOWNLOADING, p)) }
                set(app.repo, TaskState(Phase.INSTALLING))
                Integrity.checkBeforeInstall(appCtx, file, app.packageName)
                Installer.install(appCtx, file, app, silent)
            } catch (e: kotlinx.coroutines.CancellationException) {
                set(app.repo, null)
            } catch (e: Exception) {
                set(app.repo, TaskState(Phase.FAILED, message = e.message))
            } finally {
                jobs.remove(app.repo)
            }
        }
    }

    fun cancel(repo: String) {
        jobs.remove(repo)?.cancel()
        set(repo, null)
    }

    private fun apkDir(ctx: Context) = File(ctx.cacheDir, "apks").apply { mkdirs() }

    /** Removes downloaded APKs that are no longer needed. */
    fun cleanup(ctx: Context, keep: File? = null) {
        apkDir(ctx).listFiles()?.forEach { if (it != keep && it.lastModified() < System.currentTimeMillis() - 3_600_000) it.delete() }
    }

    suspend fun download(ctx: Context, app: CatalogApp, onProgress: (Int) -> Unit): File =
        withContext(Dispatchers.IO) {
            val apk = CatalogParser.pickApk(app.apks, Installed.deviceAbis())
                ?: throw IllegalStateException("no apk")
            val target = File(apkDir(ctx), "${app.repo}-${app.versionCode}-${apk.size}.apk")
            if (target.exists() && target.length() == apk.size && apk.size > 0) {
                onProgress(100)
                return@withContext target
            }
            val part = File(target.path + ".part")
            var url = apk.url
            var conn: HttpURLConnection? = null
            // follow redirects manually (GitHub → its file storage host)
            for (i in 0 until 6) {
                val c = (URL(url).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 20_000
                    readTimeout = 60_000
                    setRequestProperty("User-Agent", "IBRA-ANDROID/${BuildConfig.VERSION_NAME}")
                    setRequestProperty("Accept", "application/octet-stream")
                }
                val code = c.responseCode
                if (code in 300..399) {
                    val loc = c.getHeaderField("Location") ?: throw IllegalStateException("redirect")
                    c.disconnect()
                    url = URL(URL(url), loc).toString()
                    continue
                }
                if (code != 200) {
                    c.disconnect()
                    throw IllegalStateException("HTTP $code")
                }
                conn = c
                break
            }
            val c = conn ?: throw IllegalStateException("too many redirects")
            try {
                val total = c.contentLengthLong.takeIf { it > 0 } ?: apk.size
                var done = 0L
                var lastPct = -1
                c.inputStream.use { input ->
                    part.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            if (total > 0) {
                                val pct = (done * 100 / total).toInt().coerceIn(0, 100)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    onProgress(pct)
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                part.delete()
                throw e
            } finally {
                c.disconnect()
            }
            if (!part.renameTo(target)) throw IllegalStateException("save failed")
            cleanup(ctx, keep = target)
            target
        }
}
