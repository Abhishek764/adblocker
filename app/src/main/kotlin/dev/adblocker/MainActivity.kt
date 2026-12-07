package dev.adblocker

import android.Manifest
import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import dev.adblocker.ui.ActivityPage
import dev.adblocker.ui.AppActions
import dev.adblocker.ui.AppsPage
import dev.adblocker.ui.Device
import dev.adblocker.ui.HomePage
import dev.adblocker.ui.LiquidBackground
import dev.adblocker.ui.MATCH
import dev.adblocker.ui.Page
import dev.adblocker.ui.Palette
import dev.adblocker.ui.SettingsPage
import dev.adblocker.ui.Snapshot
import dev.adblocker.ui.Weight
import dev.adblocker.ui.bottomScrim
import dev.adblocker.ui.column
import dev.adblocker.ui.dp
import dev.adblocker.ui.glass
import dev.adblocker.ui.lp
import dev.adblocker.ui.onTap
import dev.adblocker.ui.text
import dev.adblocker.ui.tinted
import dev.adblocker.ui.withAlpha
import kotlin.concurrent.thread

/**
 * The whole UI in one plain Activity built from framework Views: no Compose, no AppCompat.
 * Pages are created on first visit and then only refreshed, once a second, while visible.
 */
class MainActivity : Activity() {

    private lateinit var actions: AppActions
    private lateinit var background: LiquidBackground
    private lateinit var container: FrameLayout
    private lateinit var tabBar: TabBar
    private val pages = arrayOfNulls<Page>(4)
    private var tab = 0
    private var snap: Snapshot? = null
    private var ticks = 0
    private var insetTop = 0
    private var insetBottom = 0
    private var resumed = false
    private var backCallback: Any? = null
    private val handler = Handler(Looper.getMainLooper())

    private val tick = object : Runnable {
        override fun run() {
            refresh(system = ticks++ % 5 == 0) // Private DNS / battery state: every 5 s only
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        goEdgeToEdge()
        BlockEngine.ensureLoaded(this)
        updateListsIfStale()

        actions = AppActions(
            toggleProtection = ::toggleProtection,
            openYouTube = { startActivity(Intent(this, YouTubeActivity::class.java)) },
            requestBatteryExemption = ::requestBatteryExemption,
            openVpnSettings = ::openVpnSettings,
            openNetworkSettings = { safeStart(Intent(Settings.ACTION_WIRELESS_SETTINGS)) },
            openTab = { select(it, animate = true) },
            toast = { toast(it) },
        )

        val root = FrameLayout(this)
        background = LiquidBackground(this)
        container = FrameLayout(this)
        tabBar = TabBar(this) { select(it, animate = true) }
        root.addView(background, FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(container, FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(View(this).apply { background = bottomScrim() }, FrameLayout.LayoutParams(MATCH, dp(210), Gravity.BOTTOM))
        root.addView(tabBar.view, tabBarParams(0))

        root.setOnApplyWindowInsetsListener { _, insets ->
            val (top, bars, withIme) = barInsets(insets)
            insetTop = top
            insetBottom = withIme
            tabBar.view.layoutParams = tabBarParams(bars)
            pages.forEach { it?.setInsets(insetTop, contentBottom()) }
            insets
        }

        setContentView(root)
        // The background view paints every pixel; skip the window background's extra overdraw.
        window.setBackgroundDrawable(null)
        select(savedInstanceState?.getInt(KEY_TAB) ?: 0, animate = false)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        refresh(system = true)
        pages[tab]?.onShown()
        handler.removeCallbacks(tick)
        handler.postDelayed(tick, 1000)
    }

    override fun onPause() {
        resumed = false
        handler.removeCallbacks(tick)
        pages[tab]?.onHidden()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_TAB, tab)
    }

    // Android 13+ goes through Back33 (OnBackInvokedCallback); this path is for Android 5-12.
    @SuppressLint("GestureBackNavigation")
    @Deprecated("Used below Android 13; newer versions use the OnBackInvokedCallback below")
    override fun onBackPressed() {
        if (tab != 0) select(0, animate = true) else super.onBackPressed()
    }

    // ---- tabs ----

    private fun select(index: Int, animate: Boolean) {
        val fade = animate && !Device.isLowEnd(this)
        for (i in pages.indices) {
            val p = pages[i] ?: continue
            if (i != index && p.view.visibility == View.VISIBLE) {
                p.view.visibility = View.GONE
                p.onHidden()
            }
        }
        val page = pages[index] ?: createPage(index).also {
            pages[index] = it
            it.setInsets(insetTop, contentBottom())
            container.addView(it.view, FrameLayout.LayoutParams(MATCH, MATCH))
        }
        page.view.visibility = View.VISIBLE
        if (fade) {
            page.view.alpha = 0f
            page.view.animate().alpha(1f).setDuration(180).start()
        }
        tab = index
        snap?.let(page::refresh)
        if (resumed) page.onShown()
        tabBar.setSelected(index, animate)
        hideKeyboard()
        updateBackCallback()
    }

    private fun createPage(index: Int): Page = when (index) {
        0 -> HomePage(this, actions)
        1 -> ActivityPage(this, actions)
        2 -> AppsPage(this, actions)
        else -> SettingsPage(this, actions)
    }

    private fun refresh(system: Boolean) {
        val s = Snapshot.read(this, if (system) null else snap)
        snap = s
        background.active = s.running
        pages[tab]?.refresh(s)
    }

    private fun contentBottom() = dp(140) + insetBottom

    private fun tabBarParams(navBar: Int) = FrameLayout.LayoutParams(MATCH, dp(70), Gravity.BOTTOM).apply {
        leftMargin = dp(22)
        rightMargin = dp(22)
        bottomMargin = dp(14) + navBar
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
        currentFocus?.let { imm.hideSoftInputFromWindow(it.windowToken, 0) }
    }

    /** Android 13+: back goes to Home first, then leaves the app (keeps predictive back working). */
    private fun updateBackCallback() {
        if (Build.VERSION.SDK_INT < 33) return
        backCallback = Back33.update(this, tab != 0, backCallback) { select(0, animate = true) }
    }

    // ---- actions ----

    private fun toggleProtection() {
        if (AdBlockVpnService.isRunning) {
            AdBlockVpnService.stop(this)
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFICATIONS)
        }
        val consent = VpnService.prepare(this)
        if (consent != null) {
            try {
                startActivityForResult(consent, REQ_VPN)
            } catch (_: ActivityNotFoundException) {
                toast("This phone doesn't support VPN apps")
            }
        } else {
            AdBlockVpnService.start(this)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_VPN) return
        if (resultCode == RESULT_OK) AdBlockVpnService.start(this)
        else toast("AdBlocker needs the VPN permission to block ads")
    }

    @SuppressLint("BatteryLife") // A VPN blocker is a permitted use case for this request.
    private fun requestBatteryExemption() {
        if (Build.VERSION.SDK_INT < 23) {
            toast("Not needed on this Android version")
            return
        }
        safeStart(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
    }

    /** Settings.ACTION_VPN_SETTINGS is public from Android 7; older Settings apps use the legacy action. */
    private fun openVpnSettings() {
        val action = if (Build.VERSION.SDK_INT >= 24) Settings.ACTION_VPN_SETTINGS else "android.net.vpn.SETTINGS"
        try {
            startActivity(Intent(action))
        } catch (_: ActivityNotFoundException) {
            safeStart(Intent(Settings.ACTION_WIRELESS_SETTINGS))
        }
    }

    private fun safeStart(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            toast("This setting isn't available on this phone")
        }
    }

    private fun updateListsIfStale() {
        val prefs = Prefs(this)
        if (FilterUpdater.isRunning || System.currentTimeMillis() - prefs.lastUpdate < DAY_MS) return
        val app = applicationContext
        thread(name = "list-update") { FilterUpdater.updateAll(app) {} }
    }

    @Suppress("DEPRECATION")
    private fun goEdgeToEdge() {
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }

    /** Status bar top, navigation bar bottom, and bottom including the keyboard. */
    private fun barInsets(insets: WindowInsets): Triple<Int, Int, Int> = if (Build.VERSION.SDK_INT >= 30) {
        val bars = insets.getInsets(WindowInsets.Type.systemBars())
        val ime = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
        Triple(bars.top, bars.bottom, ime.bottom)
    } else {
        // Android 5-10 report the keyboard inside systemWindowInsetBottom and some report a 0 stable inset,
        // so the nav bar is the system inset unless it's keyboard-sized.
        @Suppress("DEPRECATION")
        val all = insets.systemWindowInsetBottom
        @Suppress("DEPRECATION")
        val navBar = if (all <= dp(64)) all else insets.stableInsetBottom
        @Suppress("DEPRECATION")
        Triple(insets.systemWindowInsetTop, navBar, all)
    }

    companion object {
        private const val DAY_MS = 24L * 60 * 60 * 1000
        private const val REQ_VPN = 1
        private const val REQ_NOTIFICATIONS = 2
        private const val KEY_TAB = "tab"
    }
}

/** Kept in its own class so Android 5-12 never has to load the Android 13 back-gesture classes. */
@TargetApi(33)
private object Back33 {
    fun update(activity: Activity, intercept: Boolean, current: Any?, onBack: () -> Unit): Any? {
        val dispatcher = activity.onBackInvokedDispatcher
        if (intercept && current == null) {
            val cb = OnBackInvokedCallback { onBack() }
            dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb)
            return cb
        }
        if (!intercept && current != null) {
            dispatcher.unregisterOnBackInvokedCallback(current as OnBackInvokedCallback)
            return null
        }
        return current
    }
}

/** Floating glass tab bar with a teal "drop" that slides to the selected tab. */
private class TabBar(ctx: Context, onSelect: (Int) -> Unit) {
    private val labels = listOf("Home", "Activity", "Apps", "Settings")
    private val iconsRes = listOf(R.drawable.ic_shield, R.drawable.ic_list, R.drawable.ic_apps, R.drawable.ic_settings)
    private val icons = ArrayList<ImageView>()
    private val texts = ArrayList<TextView>()
    private val pill = View(ctx).apply { background = ctx.glass(Palette.TEAL, 29, 1.8f) }
    private val inset = ctx.dp(6)
    private val animate = !Device.isLowEnd(ctx)
    private var selected = 0

    val view: FrameLayout = FrameLayout(ctx).apply {
        background = ctx.glass(Palette.WHITE, 35, 1.3f, base = withAlpha(Palette.DEEP, 0.97f))
        addView(pill, FrameLayout.LayoutParams(0, MATCH).apply {
            topMargin = inset
            bottomMargin = inset
        })
        val items = LinearLayout(ctx)
        for (i in labels.indices) {
            val icon = ImageView(ctx).apply { setImageDrawable(ctx.tinted(iconsRes[i], Palette.WHITE)) }
            val label = ctx.text(labels[i], 11f, weight = Weight.MEDIUM)
            icons += icon
            texts += label
            items.addView(ctx.column().apply {
                gravity = Gravity.CENTER
                contentDescription = labels[i]
                addView(icon, LinearLayout.LayoutParams(ctx.dp(22), ctx.dp(22)))
                addView(label, lp(-2, -2, top = ctx.dp(3)))
                onTap { onSelect(i) }
            }, lp(0, MATCH, 1f))
        }
        addView(items, FrameLayout.LayoutParams(MATCH, MATCH))
        addOnLayoutChangeListener { _, l, _, r, _, ol, _, or_, _ ->
            if (r - l != or_ - ol) post { placePill(false) }
        }
    }

    fun setSelected(index: Int, animated: Boolean) {
        selected = index
        for (i in labels.indices) {
            val color = if (i == index) Palette.WHITE else Palette.TEXT3
            icons[i].setColorFilter(color)
            texts[i].setTextColor(color)
        }
        placePill(animated && animate)
    }

    private fun placePill(animated: Boolean) {
        val itemWidth = view.width / labels.size
        if (itemWidth == 0) return
        val params = pill.layoutParams
        if (params.width != itemWidth - 2 * inset) {
            params.width = itemWidth - 2 * inset
            pill.layoutParams = params
        }
        val x = (itemWidth * selected + inset).toFloat()
        if (animated) {
            pill.animate().translationX(x).setDuration(320).setInterpolator(OvershootInterpolator(1.1f)).start()
        } else {
            pill.translationX = x
        }
    }
}
