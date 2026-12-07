package dev.adblocker.ui

import android.app.AlertDialog
import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import dev.adblocker.BlockEngine
import dev.adblocker.LogEntry
import dev.adblocker.Prefs
import dev.adblocker.QueryLog
import dev.adblocker.R
import dev.adblocker.dnsTypeName
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ActivityPage(private val ctx: Context, private val actions: AppActions) : Page {
    private var query = ""
    private var onlyBlocked = false
    private var entries: List<LogEntry> = emptyList()
    private var shownVersion = -1L
    private var running = false
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    private val allChip = ctx.chip("All") { setFilter(false) }
    private val blockedChip = ctx.chip("Blocked") { setFilter(true) }
    private val empty = ctx.card().apply {
        addView(ctx.text("Nothing here yet", 17f, weight = Weight.MEDIUM))
        addView(ctx.secondary(), lp(top = ctx.dp(4)))
    }
    private val adapter = LogAdapter()
    private val list = ListView(ctx).apply {
        divider = ColorDrawable(0)
        dividerHeight = ctx.dp(10)
        selector = ColorDrawable(0)
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        clipToPadding = false
        adapter = this@ActivityPage.adapter
        setOnItemClickListener { _, _, pos, _ -> showRuleDialog(entries[pos]) }
    }
    private val head = ctx.column()

    override val view: View = ctx.column().apply {
        with(ctx) {
            head.addView(header("Activity", "Every DNS request your apps make, live. Tap one to block or allow it."))
            head.addView(field("Search app or domain", leadingIcon = R.drawable.ic_search).apply {
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        query = s.toString().trim().lowercase()
                        rebuild()
                    }
                })
            }, lp(top = dp(6)))
            head.addView(row().apply {
                addView(allChip)
                addView(blockedChip, lp(WRAP, WRAP, start = dp(8)))
                addView(View(ctx), lp(0, 1, 1f))
                addView(text("Clear", 14f, Palette.TEAL, Weight.MEDIUM).apply {
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                    onTap {
                        QueryLog.clear()
                        rebuild()
                    }
                })
            }, lp(top = dp(10)))
            head.addView(empty, lp(top = dp(10)))
            addView(head)
            addView(list, lp(MATCH, 0, 1f, top = dp(10)))
        }
        allChip.setChipSelected(true)
        blockedChip.setChipSelected(false)
    }

    override fun setInsets(top: Int, bottom: Int) {
        head.setPadding(ctx.dp(20), top + ctx.dp(12), ctx.dp(20), 0)
        list.setPadding(ctx.dp(20), 0, ctx.dp(20), bottom)
    }

    override fun refresh(snap: Snapshot) {
        running = snap.running
        if (snap.logVersion != shownVersion) rebuild()
    }

    private fun setFilter(blocked: Boolean) {
        onlyBlocked = blocked
        allChip.setChipSelected(!blocked)
        blockedChip.setChipSelected(blocked)
        rebuild()
    }

    private fun rebuild() {
        shownVersion = QueryLog.version
        val q = query
        entries = QueryLog.snapshot().filter { e ->
            (!onlyBlocked || e.isBlocked) &&
                (q.isEmpty() || e.domain.contains(q) || e.app.label.lowercase().contains(q) || (e.app.pkg?.contains(q) == true))
        }
        adapter.notifyDataSetChanged()
        empty.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE
        (empty.getChildAt(1) as TextView).update(
            if (running) "Open any app; its requests appear here." else "Turn on protection on the Home tab to see requests.",
        )
    }

    private fun showRuleDialog(e: LogEntry) {
        val msg = buildString {
            append("Requested by ").append(e.app.label)
            append("\nResult: ").append(e.verdict.label)
            e.detail?.let { append("\nHidden alias of ").append(it) }
            append("\n\nAndroid caches DNS answers, so changes can take up to a minute to show.")
        }
        AlertDialog.Builder(ctx, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(e.domain)
            .setMessage(msg)
            .setPositiveButton("Allow") { _, _ -> addRule(false, e.domain) }
            .setNegativeButton("Block") { _, _ -> addRule(true, e.domain) }
            .setNeutralButton("Cancel", null)
            .show()
    }

    private fun addRule(block: Boolean, domain: String) {
        Prefs(ctx).addRule(block, domain)
        BlockEngine.reloadAsync(ctx)
        actions.toast(if (block) "Blocking $domain" else "Allowing $domain")
    }

    private inner class LogAdapter : BaseAdapter() {
        override fun getCount() = entries.size
        override fun getItem(position: Int) = entries[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val holder = (convertView?.tag as? Holder) ?: Holder()
            holder.bind(entries[position])
            return holder.root
        }
    }

    /** One recycled log row. Its two backgrounds are made once, then swapped. */
    private inner class Holder {
        private val dot = View(ctx)
        private val domain = ctx.text("", 15f, weight = Weight.MEDIUM, maxLines = 1)
        private val meta = ctx.text("", 12f, Palette.TEXT2, maxLines = 1)
        private val verdict = ctx.text("", 12f, weight = Weight.MEDIUM)
        private val bgBlocked: Drawable = ctx.glass(Palette.RED, 20, 0.9f)
        private val bgAllowed: Drawable = ctx.glass(Palette.WHITE, 20, 0.7f)
        private val dotBlocked = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Palette.RED) }
        private val dotAllowed = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Palette.GREEN) }
        val root: LinearLayout = ctx.row().apply {
            setPadding(ctx.dp(16), ctx.dp(12), ctx.dp(16), ctx.dp(12))
            layoutParams = AbsListView.LayoutParams(MATCH, WRAP)
            addView(dot, LinearLayout.LayoutParams(ctx.dp(10), ctx.dp(10)))
            addView(ctx.column().apply {
                addView(domain)
                addView(meta, lp(top = ctx.dp(2)))
            }, lp(0, WRAP, 1f, start = ctx.dp(12), end = ctx.dp(8)))
            addView(verdict)
            tag = this@Holder
        }

        fun bind(e: LogEntry) {
            val blocked = e.isBlocked
            root.background = if (blocked) bgBlocked else bgAllowed
            dot.background = if (blocked) dotBlocked else dotAllowed
            domain.text = e.domain
            meta.text = "${e.app.label} · ${dnsTypeName(e.type)} · ${timeFormat.format(Date(e.time))}"
            verdict.text = e.verdict.label
            verdict.setTextColor(if (blocked) Palette.RED else Palette.TEXT3)
        }
    }
}
