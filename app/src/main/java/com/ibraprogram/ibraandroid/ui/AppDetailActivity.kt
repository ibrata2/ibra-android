package com.ibraprogram.ibraandroid.ui

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.ibraprogram.ibraandroid.IbraApp
import com.ibraprogram.ibraandroid.R
import com.ibraprogram.ibraandroid.data.AppRow
import com.ibraprogram.ibraandroid.data.AppStatus
import com.ibraprogram.ibraandroid.data.CatalogApp
import com.ibraprogram.ibraandroid.data.CatalogRepository
import com.ibraprogram.ibraandroid.data.Installed
import com.ibraprogram.ibraandroid.install.InstallManager
import com.ibraprogram.ibraandroid.install.Phase
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** Full page of one app: name, picture, screenshots, description, what's new. */
class AppDetailActivity : BaseActivity() {

    private lateinit var app: CatalogApp
    private var row: AppRow? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_detail)
        applyInsets(findViewById(R.id.root))
        findViewById<MaterialButton>(R.id.btn_back).setOnClickListener { finish() }

        val repo = intent.getStringExtra(EXTRA_REPO) ?: return finish()
        lifecycleScope.launch {
            CatalogRepository.loadCached(this@AppDetailActivity)
            val found = CatalogRepository.find(repo)
            if (found == null) {
                finish()
                return@launch
            }
            app = found
            bindStatic()
            bindState()
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { InstallManager.tasks.collect { bindState() } }
                launch { IbraApp.installsChanged.collect { bindState() } }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::app.isInitialized) bindState()
    }

    private fun bindStatic() {
        findViewById<TextView>(R.id.bar_title).text = app.name
        findViewById<TextView>(R.id.name).text = app.name
        UiKit.bindIcon(findViewById(R.id.icon_box), app)

        val shortDesc = findViewById<TextView>(R.id.short_desc)
        shortDesc.text = app.description
        shortDesc.visibility = if (app.description.isBlank()) View.GONE else View.VISIBLE

        val about = app.about.ifBlank { app.description }
        findViewById<TextView>(R.id.about).text = about.ifBlank { getString(R.string.no_about) }

        val news = findViewById<TextView>(R.id.news)
        news.text = app.releaseNotes
        val hasNews = app.releaseNotes.isNotBlank()
        news.visibility = if (hasNews) View.VISIBLE else View.GONE
        findViewById<View>(R.id.news_title).visibility = news.visibility

        val shots = findViewById<RecyclerView>(R.id.shots)
        val hasShots = app.screenshots.isNotEmpty()
        shots.visibility = if (hasShots) View.VISIBLE else View.GONE
        findViewById<View>(R.id.shots_title).visibility = shots.visibility
        if (hasShots) {
            shots.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
            shots.adapter = ShotsAdapter(app.screenshots) { i -> ImageViewerActivity.start(this, app.screenshots, i) }
        }

        val info = ArrayList<String>()
        info += "${getString(R.string.info_version)}: ${app.displayVersion}"
        UiKit.size(this, app.size).takeIf { it.isNotBlank() }?.let { info += "${getString(R.string.info_size)}: $it" }
        formatDate(app.releasedAt)?.let { info += "${getString(R.string.info_date)}: $it" }
        if (app.isAndroid) {
            info += "${getString(R.string.info_android)}: ${UiKit.androidName(app.minSdk)}"
            app.packageName?.let { info += "${getString(R.string.info_package)}: $it" }
            val others = app.platforms.filter { it != "android" }
            if (others.isNotEmpty()) info += getString(R.string.also_on, UiKit.platformNames(this, others))
        } else if (app.platforms.isNotEmpty()) {
            info += getString(R.string.platforms_prefix, UiKit.platformNames(this, app.platforms))
        }
        findViewById<TextView>(R.id.info).text = info.joinToString("\n")
    }

    private fun bindState() {
        if (!::app.isInitialized) return
        val r = Installed.status(this, app)
        row = r
        val task = InstallManager.tasks.value[app.repo]

        val sub = ArrayList<String>()
        if (app.category.isNotBlank()) sub += app.category
        if (r.status == AppStatus.OTHER && !app.isTv) sub += UiKit.platformNames(this, app.platforms)
        else if (r.status == AppStatus.OTHER) { if (app.displayVersion.isNotBlank()) sub += "v" + app.displayVersion }
        else sub += "v" + app.displayVersion
        UiKit.size(this, app.size).takeIf { it.isNotBlank() }?.let { sub += it }
        if (r.installedVersion != null && r.status == AppStatus.UPDATE) sub += getString(R.string.meta_installed, r.installedVersion)
        findViewById<TextView>(R.id.sub).text = sub.joinToString("  •  ")

        val action = findViewById<MaterialButton>(R.id.action)
        action.text = if (r.status == AppStatus.OTHER && app.link != null) getString(R.string.act_open_link)
        else if (r.status == AppStatus.OTHER) getString(R.string.act_open_site)
        else UiKit.actionLabel(this, r.status, task)
        action.isEnabled = r.status != AppStatus.INCOMPATIBLE && task?.phase != Phase.INSTALLING
        UiKit.styleAction(action, r.status == AppStatus.OPEN, r.status == AppStatus.INCOMPATIBLE)
        action.setOnClickListener { handleAction(app, r.status) }

        val uninstall = findViewById<MaterialButton>(R.id.uninstall)
        val installed = r.status == AppStatus.OPEN || r.status == AppStatus.UPDATE
        uninstall.visibility = if (installed && !app.isSelf && task == null) View.VISIBLE else View.GONE
        uninstall.setOnClickListener { uninstall(app) }

        UiKit.bindProgress(findViewById<LinearProgressIndicator>(R.id.progress), task)
        val status = findViewById<TextView>(R.id.status)
        val st = when {
            task != null -> UiKit.statusText(this, task)
            r.status == AppStatus.INCOMPATIBLE -> getString(R.string.meta_android_min, UiKit.androidName(app.minSdk))
            else -> null
        }
        status.text = st
        status.visibility = if (st == null) View.GONE else View.VISIBLE
        status.setTextColor(ContextCompat.getColor(this,
            if (task?.phase == Phase.FAILED || r.status == AppStatus.INCOMPATIBLE) R.color.ibra_red else R.color.ibra_muted))
    }

    private fun formatDate(iso: String): String? = runCatching {
        val p = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val d = p.parse(iso.take(19)) ?: return null
        DateFormat.getDateInstance(DateFormat.MEDIUM).format(d)
    }.getOrNull()

    private class ShotsAdapter(
        private val urls: List<String>,
        private val onClick: (Int) -> Unit,
    ) : RecyclerView.Adapter<ShotsAdapter.H>() {
        class H(val img: ImageView) : RecyclerView.ViewHolder(img)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            H(LayoutInflater.from(parent.context).inflate(R.layout.item_shot, parent, false) as ImageView)

        override fun getItemCount() = urls.size

        override fun onBindViewHolder(h: H, position: Int) {
            h.img.load(urls[position]) { crossfade(true) }
            h.img.setOnClickListener { onClick(h.bindingAdapterPosition) }
        }
    }

    companion object {
        private const val EXTRA_REPO = "repo"

        fun start(ctx: Context, repo: String) {
            ctx.startActivity(Intent(ctx, AppDetailActivity::class.java).putExtra(EXTRA_REPO, repo))
        }
    }
}
