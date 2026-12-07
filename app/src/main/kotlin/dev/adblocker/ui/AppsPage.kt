package dev.adblocker.ui

import android.content.Context
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Switch
import dev.adblocker.AdBlockVpnService
import dev.adblocker.Prefs
import dev.adblocker.QueryLog
import dev.adblocker.R
import kotlin.concurrent.thread

private class InstalledApp(val pkg: String, val label: String) {
    val sortLabel = label.lowercase()
}

class AppsPage(private val ctx: Context, private val actions: AppActions) : Page {
    private val prefs = Prefs(ctx)
    private var apps: List<InstalledApp>? = null
    private var shown: List<InstalledApp> = emptyList()
    private var excluded: Set<String> = prefs.excludedApps
    private var query = ""
    private val icons = HashMap<String, Drawable?>()
    private val main = Handler(Looper.getMainLooper())

    private val loadingCard = ctx.card().apply { addView(ctx.secondary("Loading apps…")) }
    private val adapter = AppAdapter()
    private val list = ListView(ctx).apply {
        divider = ColorDrawable(0)
        dividerHeight = ctx.dp(10)
        selector = ColorDrawable(0)
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        clipToPadding = false
        adapter = this@AppsPage.adapter
    }
    private val head = ctx.column()

    override val view: View = ctx.column().apply {
        with(ctx) {
            head.addView(header("Apps", "Ads are blocked in every app. Turn filtering off for an app that breaks or refuses to work."))
            head.addView(field("Search apps", leadingIcon = R.drawable.ic_search).apply {
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        query = s.toString().trim().lowercase()
                        filter()
                    }
                })
            }, lp(top = dp(6)))
            head.addView(loadingCard, lp(top = dp(10)))
            addView(head)
            addView(list, lp(MATCH, 0, 1f, top = dp(10)))
        }
    }

    override fun setInsets(top: Int, bottom: Int) {
        head.setPadding(ctx.dp(20), top + ctx.dp(12), ctx.dp(20), 0)
        list.setPadding(ctx.dp(20), 0, ctx.dp(20), bottom)
    }

    override fun onShown() {
        if (apps != null) return
        val app = ctx.applicationContext
        thread(name = "load-apps") {
            val loaded = loadApps(app)
            main.post {
                apps = loaded
                loadingCard.visibility = View.GONE
                filter()
            }
        }
    }

    override fun refresh(snap: Snapshot) {}

    private fun filter() {
        val q = query
        val blocked = QueryLog.blockedByApp
        // Sorted once per search, not on every toggle, so rows don't jump under the user's finger.
        shown = apps.orEmpty()
            .filter { q.isEmpty() || it.sortLabel.contains(q) || it.pkg.contains(q) }
            .sortedWith(
                compareByDescending<InstalledApp> { it.pkg in excluded }
                    .thenByDescending { blocked[it.pkg]?.get() ?: 0L }
                    .thenBy { it.sortLabel },
            )
        adapter.notifyDataSetChanged()
    }

    private fun setFiltered(app: InstalledApp, on: Boolean) {
        excluded = if (on) excluded - app.pkg else excluded + app.pkg
        prefs.excludedApps = excluded
        AdBlockVpnService.reload(ctx)
        actions.toast(if (on) "Filtering ${app.label}" else "${app.label} is no longer filtered")
        adapter.notifyDataSetChanged()
    }

    /** Icons load on first display only, so opening the tab never decodes 100+ bitmaps. */
    private fun iconFor(pkg: String): Drawable? = icons.getOrPut(pkg) {
        try {
            ctx.packageManager.getApplicationIcon(pkg)
        } catch (e: Exception) {
            null
        }
    }

    private inner class AppAdapter : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(position: Int) = shown[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val holder = (convertView?.tag as? Holder) ?: Holder()
            holder.bind(shown[position])
            return holder.root
        }
    }

    private inner class Holder {
        private val image = ImageView(ctx)
        private val label = ctx.text("", 15f, weight = Weight.MEDIUM, maxLines = 1)
        private val status = ctx.caption()
        private val toggle = Switch(ctx).apply { showText = false }
        val root: LinearLayout = ctx.row().apply {
            background = ctx.glass(radiusDp = 22, strength = 0.8f)
            setPadding(ctx.dp(14), ctx.dp(12), ctx.dp(14), ctx.dp(12))
            layoutParams = AbsListView.LayoutParams(MATCH, WRAP)
            addView(image, LinearLayout.LayoutParams(ctx.dp(44), ctx.dp(44)))
            addView(ctx.column().apply {
                addView(label)
                addView(status)
            }, lp(0, WRAP, 1f, start = ctx.dp(12), end = ctx.dp(12)))
            addView(toggle)
            tag = this@Holder
        }

        fun bind(app: InstalledApp) {
            val filtered = app.pkg !in excluded
            val blocked = QueryLog.blockedByApp[app.pkg]?.get() ?: 0L
            image.setImageDrawable(iconFor(app.pkg))
            label.text = app.label
            status.text = when {
                !filtered -> "Not filtered"
                blocked > 0 -> "%,d ads blocked".format(blocked)
                else -> "Filtered"
            }
            status.setTextColor(if (filtered) Palette.TEXT2 else Palette.AMBER)
            toggle.setOnCheckedChangeListener(null)
            toggle.isChecked = filtered
            toggle.setOnCheckedChangeListener { _, on -> setFiltered(app, on) }
        }
    }
}

/** Apps with a launcher icon: the ones people recognise. Labels only; icons load lazily. */
private fun loadApps(ctx: Context): List<InstalledApp> {
    val pm = ctx.packageManager
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(launcher, 0)
        .map { it.activityInfo.applicationInfo }
        .distinctBy { it.packageName }
        .filter { it.packageName != ctx.packageName }
        .map { InstalledApp(it.packageName, pm.getApplicationLabel(it).toString()) }
}
