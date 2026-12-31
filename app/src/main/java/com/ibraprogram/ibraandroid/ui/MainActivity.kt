package com.ibraprogram.ibraandroid.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.ibraprogram.ibraandroid.BuildConfig
import com.ibraprogram.ibraandroid.IbraApp
import com.ibraprogram.ibraandroid.R
import com.ibraprogram.ibraandroid.data.AppRow
import com.ibraprogram.ibraandroid.data.AppStatus
import com.ibraprogram.ibraandroid.data.CatalogRepository
import com.ibraprogram.ibraandroid.data.Installed
import com.ibraprogram.ibraandroid.data.Settings
import com.ibraprogram.ibraandroid.install.InstallManager
import com.ibraprogram.ibraandroid.work.Notifier
import com.ibraprogram.ibraandroid.work.UpdateWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : BaseActivity() {

    private lateinit var adapter: AppsAdapter
    private lateinit var swipe: SwipeRefreshLayout
    private lateinit var empty: TextView
    private lateinit var notice: TextView
    private lateinit var chips: ChipGroup
    private lateinit var chipUpdates: Chip
    private lateinit var selfBanner: MaterialCardView
    private lateinit var updateAllRow: View

    private var rows: List<AppRow> = emptyList()
    private var selfRow: AppRow? = null
    private var tab = TAB_ALL
    private var query = ""
    private var loaded = false
    private var offline = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        applyInsets(findViewById(R.id.root))
        if (!com.ibraprogram.ibraandroid.install.Integrity.selfGenuine(this)) {
            android.app.AlertDialog.Builder(this)
                .setTitle("نسخة غير أصلية")
                .setMessage("هذه النسخة من IBRA ANDROID معدّلة وغير أصلية وقد تكون خطرة.\nاحذفها ونزّل النسخة الأصلية من موقع:\nhttps://ibraprogram.netlify.app/")
                .setCancelable(false)
                .setPositiveButton("فتح الموقع") { _, _ ->
                    startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(BuildConfig.SITE_URL)))
                    finish()
                }
                .setNegativeButton("خروج") { _, _ -> finish() }
                .show()
            return
        }

        swipe = findViewById(R.id.swipe)
        empty = findViewById(R.id.empty)
        notice = findViewById(R.id.notice)
        chips = findViewById(R.id.chips)
        chipUpdates = findViewById(R.id.chip_updates)
        selfBanner = findViewById(R.id.self_banner)
        updateAllRow = findViewById(R.id.update_all_row)

        adapter = AppsAdapter(
            onOpen = { AppDetailActivity.start(this, it.app.repo) },
            onAction = { r ->
                if (r.status == AppStatus.OTHER && r.app.link == null) AppDetailActivity.start(this, r.app.repo)
                else handleAction(r.app, r.status)
            },
        )
        val list = findViewById<RecyclerView>(R.id.list)
        // wide screens (tablets, TVs, car screens) get two or three columns
        val widthDp = resources.configuration.screenWidthDp
        list.layoutManager = GridLayoutManager(this, when {
            widthDp >= 1100 -> 3
            widthDp >= 700 -> 2
            else -> 1
        })
        list.adapter = adapter
        list.itemAnimator = null

        swipe.setColorSchemeColors(ContextCompat.getColor(this, R.color.ibra_red))
        swipe.setOnRefreshListener { refresh() }

        chips.setOnCheckedStateChangeListener { _, ids ->
            tab = when (ids.firstOrNull()) {
                R.id.chip_updates -> TAB_UPDATES
                R.id.chip_installed -> TAB_INSTALLED
                R.id.chip_games -> TAB_GAMES
                R.id.chip_other -> TAB_OTHER
                R.id.chip_tv -> TAB_TV
                else -> TAB_ALL
            }
            render()
        }
        val search = findViewById<EditText>(R.id.search)
        search.setOnEditorActionListener { _, _, _ -> closeKeyboard(); true }
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(rv: RecyclerView, state: Int) {
                if (state == RecyclerView.SCROLL_STATE_DRAGGING) closeKeyboard()
            }
        })
        findViewById<MaterialButton>(R.id.btn_check_updates).setOnClickListener { checkNow() }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString()?.trim().orEmpty()
                render()
            }
        })
        findViewById<MaterialButton>(R.id.btn_settings).setOnClickListener { showSettings() }
        findViewById<MaterialButton>(R.id.btn_about).setOnClickListener { showAbout() }
        findViewById<MaterialButton>(R.id.update_all_btn).setOnClickListener { updateAll() }
        findViewById<MaterialButton>(R.id.self_btn).setOnClickListener {
            selfRow?.let { startInstall(it.app) }
        }

        handleTabExtra(intent)

        lifecycleScope.launch {
            if (CatalogRepository.loadCached(this@MainActivity) != null) {
                loaded = true
                rebuild()
            } else {
                empty.setText(R.string.loading)
                empty.visibility = View.VISIBLE
            }
            refresh()
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                InstallManager.tasks.collect { render() }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                IbraApp.installsChanged.collect { rebuild() }
            }
        }
        askNotifications()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleTabExtra(intent)
    }

    override fun onResume() {
        super.onResume()
        if (loaded) rebuild() // something may have been installed / removed meanwhile
        Notifier.clearUpdates(this)
    }

    private fun handleTabExtra(i: Intent?) {
        if (::chips.isInitialized && i?.getStringExtra(EXTRA_TAB) == TAB_UPDATES) chips.check(R.id.chip_updates)
    }

    private fun refresh() {
        swipe.isRefreshing = true
        lifecycleScope.launch {
            offline = try {
                CatalogRepository.refresh(this@MainActivity)
                false
            } catch (e: Exception) {
                true
            }
            loaded = loaded || CatalogRepository.catalog.value != null
            swipe.isRefreshing = false
            rebuild()
        }
    }

    private fun rebuild() {
        val catalog = CatalogRepository.catalog.value ?: run { render(); return }
        lifecycleScope.launch {
            rows = withContext(Dispatchers.Default) {
                catalog.apps.map { Installed.status(this@MainActivity, it) }
            }
            selfRow = catalog.all.firstOrNull { it.isSelf }?.let { Installed.status(this@MainActivity, it) }
            val chipOther = findViewById<Chip>(R.id.chip_other)
            val chipTv = findViewById<Chip>(R.id.chip_tv)
            chipTv.visibility = if (rows.any { it.app.isTv }) View.VISIBLE else View.GONE
            if (chipTv.visibility != View.VISIBLE && tab == TAB_TV) chips.check(R.id.chip_all)
            chipOther.visibility = if (catalog.showOther && rows.any { it.status == AppStatus.OTHER && !it.app.isTv }) View.VISIBLE else View.GONE
            if (chipOther.visibility != View.VISIBLE && tab == TAB_OTHER) chips.check(R.id.chip_all)
            render()
        }
    }

    private fun matches(r: AppRow): Boolean {
        if (query.isEmpty()) return true
        val a = r.app
        return a.name.contains(query, true) || a.description.contains(query, true) ||
            a.repo.contains(query, true) || a.category.contains(query, true)
    }

    private fun render() {
        if (!::adapter.isInitialized) return
        val updates = rows.filter { it.status == AppStatus.UPDATE }
        chipUpdates.text = if (updates.isEmpty()) getString(R.string.tab_updates)
        else getString(R.string.tab_updates_n, updates.size)

        val self = selfRow?.takeIf { it.status == AppStatus.UPDATE }
        selfBanner.visibility = if (self != null) View.VISIBLE else View.GONE
        if (self != null) {
            findViewById<TextView>(R.id.self_text).text = getString(R.string.self_update_text, self.app.displayVersion)
        }

        val shown = rows.filter { r ->
            when (tab) {
                TAB_UPDATES -> r.status == AppStatus.UPDATE
                TAB_INSTALLED -> r.status == AppStatus.OPEN || r.status == AppStatus.UPDATE
                TAB_TV -> r.app.isTv
                TAB_GAMES -> r.status != AppStatus.OTHER && !r.app.isTv && (r.app.category.contains("ألعاب") || r.app.category.contains("game", true))
                TAB_OTHER -> r.status == AppStatus.OTHER && !r.app.isTv
                // TV apps live in their own tab; a search finds them from "الكل" too
                else -> (r.status != AppStatus.OTHER && !r.app.isTv) || (r.app.isTv && query.isNotEmpty())
            } && matches(r)
        }
        val tasks = InstallManager.tasks.value
        adapter.submitList(shown.map { UiRow(it, tasks[it.app.repo]) })

        val others = updates.filter { !it.app.isSelf }
        updateAllRow.visibility = if (others.size >= 2 || (tab == TAB_UPDATES && others.isNotEmpty())) View.VISIBLE else View.GONE
        findViewById<TextView>(R.id.update_all_text).text = getString(R.string.updates_count, others.size)

        notice.visibility = if (offline && loaded) View.VISIBLE else View.GONE
        notice.setText(R.string.offline_note)

        when {
            !loaded && offline -> { empty.setText(R.string.err_network); empty.visibility = View.VISIBLE }
            !loaded -> { empty.setText(R.string.loading); empty.visibility = View.VISIBLE }
            shown.isEmpty() -> {
                empty.setText(if (tab == TAB_UPDATES && query.isEmpty()) R.string.empty_updates else R.string.empty_list)
                empty.visibility = View.VISIBLE
            }
            else -> empty.visibility = View.GONE
        }
    }

    private fun updateAll() {
        val list = rows.filter { it.status == AppStatus.UPDATE && !it.app.isSelf }
        if (list.isEmpty()) return
        // check the install permission once, then queue every update
        startInstall(list.first().app)
        list.drop(1).forEach { InstallManager.start(this, it.app) }
    }

    private fun askNotifications() {
        if (Build.VERSION.SDK_INT < 33) return
        val s = Settings(this)
        if (s.askedNotifications) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        s.askedNotifications = true
        ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7)
    }

    private fun showSettings() {
        val s = Settings(this)
        val v = LayoutInflater.from(this).inflate(R.layout.dialog_settings, null)
        val auto = v.findViewById<MaterialSwitch>(R.id.sw_auto)
        val wifi = v.findViewById<MaterialSwitch>(R.id.sw_wifi)
        val notify = v.findViewById<MaterialSwitch>(R.id.sw_notify)
        auto.isChecked = s.autoUpdate
        wifi.isChecked = s.wifiOnly
        notify.isChecked = s.notifyUpdates
        auto.setOnCheckedChangeListener { _, c -> s.autoUpdate = c }
        notify.setOnCheckedChangeListener { _, c -> s.notifyUpdates = c }
        wifi.setOnCheckedChangeListener { _, c -> s.wifiOnly = c; UpdateWorker.schedule(this) }

        val lang = v.findViewById<RadioGroup>(R.id.lang)
        val current = AppCompatDelegate.getApplicationLocales().toLanguageTags()
        lang.check(when {
            current.startsWith("ar") -> R.id.lang_ar
            current.startsWith("en") -> R.id.lang_en
            else -> R.id.lang_system
        })
        lang.setOnCheckedChangeListener { _, id ->
            val tags = when (id) {
                R.id.lang_ar -> "ar"
                R.id.lang_en -> "en"
                else -> ""
            }
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tags))
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.settings)
            .setView(v)
            .setPositiveButton(R.string.close, null)
            .show()
        v.findViewById<MaterialButton>(R.id.check_now).setOnClickListener {
            dialog.dismiss()
            checkNow()
        }
    }

    /** "البحث عن تحديثات للتطبيقات": fresh list + a live look at every installed app. */
    private fun checkNow() {
        closeKeyboard()
        if (checking) return
        checking = true
        setChecking(true)
        lifecycleScope.launch {
            offline = runCatching { CatalogRepository.refresh(this@MainActivity) }.isFailure
            val live = runCatching { CatalogRepository.checkLive(this@MainActivity) }.getOrNull()
            val c = CatalogRepository.catalog.value
            loaded = loaded || c != null
            checking = false
            setChecking(false)
            rebuild()
            if (offline && (live == null || live.failed)) {
                Toast.makeText(this@MainActivity, R.string.err_network, Toast.LENGTH_SHORT).show()
                return@launch
            }
            val self = c?.all?.firstOrNull { it.isSelf }?.let { Installed.status(this@MainActivity, it) }
            val n = c?.all?.count { Installed.status(this@MainActivity, it).status == AppStatus.UPDATE } ?: 0
            when {
                self?.status == AppStatus.UPDATE -> Toast.makeText(this@MainActivity,
                    getString(R.string.self_update_text, self.app.displayVersion), Toast.LENGTH_LONG).show()
                n == 0 -> Toast.makeText(this@MainActivity, R.string.checked_none, Toast.LENGTH_SHORT).show()
                else -> {
                    Toast.makeText(this@MainActivity, getString(R.string.updates_count, n), Toast.LENGTH_SHORT).show()
                    chips.check(R.id.chip_updates)
                }
            }
        }
    }

    private var checking = false

    private fun setChecking(on: Boolean) {
        swipe.isRefreshing = on
        findViewById<MaterialButton>(R.id.btn_check_updates).apply {
            isEnabled = !on
            setText(if (on) R.string.checking else R.string.check_now)
        }
    }

    private fun closeKeyboard() {
        val s = findViewById<EditText>(R.id.search)
        s.clearFocus()
        findViewById<View>(R.id.root).requestFocus()
        ContextCompat.getSystemService(this, android.view.inputmethod.InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(s.windowToken, 0)
    }

    /** Tapping anywhere outside the search box closes the keyboard. */
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (ev.action == android.view.MotionEvent.ACTION_DOWN) {
            val s = findViewById<EditText>(R.id.search)
            if (s != null && s.hasFocus()) {
                val r = android.graphics.Rect()
                s.getGlobalVisibleRect(r)
                if (!r.contains(ev.rawX.toInt(), ev.rawY.toInt())) closeKeyboard()
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun showAbout() {
        val v = LayoutInflater.from(this).inflate(R.layout.dialog_about, null) as LinearLayout
        v.findViewById<TextView>(R.id.about_version).text = getString(R.string.about_version, BuildConfig.VERSION_NAME)
        v.findViewById<MaterialButton>(R.id.about_site).setOnClickListener { openUrl("https://ibraprogram.netlify.app/") }
        v.findViewById<MaterialButton>(R.id.about_telegram).setOnClickListener { openUrl("https://t.me/ibraprogram") }
        v.findViewById<MaterialButton>(R.id.about_tiktok).setOnClickListener { openUrl("https://www.tiktok.com/@ibraprogram") }
        MaterialAlertDialogBuilder(this)
            .setView(v)
            .setPositiveButton(R.string.close, null)
            .show()
    }

    companion object {
        const val EXTRA_TAB = "tab"
        const val TAB_ALL = "all"
        const val TAB_UPDATES = "updates"
        const val TAB_INSTALLED = "installed"
        const val TAB_GAMES = "games"
        const val TAB_OTHER = "other"
        const val TAB_TV = "tv"
    }
}
