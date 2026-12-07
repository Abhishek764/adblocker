package dev.adblocker.ui

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.adblocker.QueryLog
import dev.adblocker.R

/** Sets text only when it changed: an identical setText still costs a layout pass. */
fun TextView.update(s: CharSequence) {
    if (text.toString() != s.toString()) text = s
}

class HomePage(private val ctx: Context, private val actions: AppActions) : Page {
    private val content = ctx.column()
    override val view = ScrollView(ctx).apply {
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        addView(content)
    }

    private val subtitle = ctx.secondary()
    private val orb = PowerOrb(ctx, actions.toggleProtection)
    private val headline = ctx.text("", 20f, weight = Weight.MEDIUM).apply { gravity = Gravity.CENTER }
    private val detail = ctx.secondary().apply { gravity = Gravity.CENTER }
    private val statNow = stat("Blocked now", Palette.TEAL)
    private val statAll = stat("All time", Palette.BLUE)
    private val statReq = stat("Requests", Palette.CYAN)
    private val privateDns = notice("Private DNS is skipping the blocker", "Open settings", Palette.AMBER, actions.openNetworkSettings)
    private val battery = notice(
        "Keep protection running",
        "Allow",
        Palette.TEAL,
        actions.requestBatteryExemption,
        "Allow AdBlocker to run in the background so Android doesn't stop it to save battery. It uses almost no power.",
    )
    private val topList = ctx.column()
    private val topEmpty = ctx.secondary()
    private var topKey = ""

    init {
        with(ctx) {
            content.addView(header("AdBlocker").also { it.addView(subtitle, lp(top = dp(4))) })

            val orbBox = column().apply {
                gravity = Gravity.CENTER_HORIZONTAL
                addView(orb.view, LinearLayout.LayoutParams(dp(240), dp(240)))
                addView(headline, lp(top = dp(10)))
                addView(detail, lp(top = dp(4)))
            }
            content.addView(orbBox, lp(top = dp(6)))

            val stats = row().apply {
                addView(statNow.first, lp(0, WRAP, 1f))
                addView(statAll.first, lp(0, WRAP, 1f, start = dp(12)))
                addView(statReq.first, lp(0, WRAP, 1f, start = dp(12)))
            }
            content.addView(stats, lp(top = dp(18)))
            content.addView(privateDns.first, lp(top = dp(14)))
            content.addView(battery.first, lp(top = dp(14)))
            content.addView(youTubeCard(), lp(top = dp(14)))
            content.addView(topAppsCard(), lp(top = dp(14)))
        }
    }

    override fun setInsets(top: Int, bottom: Int) {
        content.setPadding(ctx.dp(20), top + ctx.dp(12), ctx.dp(20), bottom)
    }

    override fun onShown() = orb.resume()
    override fun onHidden() = orb.pause()

    override fun refresh(snap: Snapshot) {
        subtitle.update(if (snap.running) "Protection is on" else "Protection is off")
        orb.setOn(snap.running)
        headline.update(if (snap.running) "Blocking ads in every app" else "Tap to protect this phone")
        detail.update(
            when {
                snap.updating -> "Updating filter lists…"
                snap.loading && snap.rules < 1000 -> "Loading filter lists…"
                else -> "${compactNumber(snap.rules.toLong())} ad & tracker domains in your blocklist"
            },
        )
        statNow.second.update(compactNumber(snap.sessionBlocked))
        statAll.second.update(compactNumber(snap.lifetimeBlocked))
        statReq.second.update(compactNumber(snap.sessionTotal))

        val host = snap.privateDnsHost
        privateDns.first.visibility = if (host != null) View.VISIBLE else View.GONE
        if (host != null) {
            privateDns.second.update("Your phone sends DNS to \"$host\" directly. Open Network settings → Private DNS and choose Off or Automatic.")
        }
        battery.first.visibility = if (snap.running && !snap.batteryUnrestricted) View.VISIBLE else View.GONE
        refreshTopApps(snap)
    }

    private fun refreshTopApps(snap: Snapshot) {
        val top = QueryLog.blockedByApp.entries
            .map { it.key to it.value.get() }
            .sortedByDescending { it.second }
            .take(4)
        val key = top.joinToString { "${it.first}=${it.second}" } + snap.running
        if (key == topKey) return
        topKey = key
        topList.removeAllViews()
        topEmpty.visibility = if (top.isEmpty()) View.VISIBLE else View.GONE
        topEmpty.text = if (snap.running) "Use your apps; blocked ads will show up here." else "Turn on protection to start blocking."
        val max = (top.firstOrNull()?.second ?: 1L).coerceAtLeast(1L)
        with(ctx) {
            for ((pkg, count) in top) {
                val item = column()
                item.addView(row().apply {
                    addView(text(appLabel(ctx, pkg), 15f, maxLines = 1), lp(0, WRAP, 1f))
                    addView(secondary("%,d".format(count)))
                })
                val track = FrameLayout(ctx).apply {
                    background = GradientDrawable().apply {
                        cornerRadius = dp(3).toFloat()
                        setColor(withAlpha(Palette.WHITE, 0.08f))
                    }
                }
                val bar = View(ctx).apply {
                    background = GradientDrawable(
                        GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Palette.TEAL, Palette.BLUE),
                    ).apply { cornerRadius = dp(3).toFloat() }
                }
                track.addView(bar, FrameLayout.LayoutParams(0, dp(6)))
                track.addOnLayoutChangeListener { v, l, _, r, _, _, _, _, _ ->
                    val w = ((r - l) * count / max).toInt()
                    if (bar.layoutParams.width != w) v.post { bar.layoutParams = FrameLayout.LayoutParams(w, dp(6)) }
                }
                item.addView(track, lp(MATCH, dp(6), top = dp(6)))
                topList.addView(item, lp(top = dp(12)))
            }
        }
    }

    // ---- builders ----

    private fun stat(label: String, accent: Int): Pair<LinearLayout, TextView> = with(ctx) {
        val value = text("0", 22f, weight = Weight.BOLD, maxLines = 1)
        val tile = column().apply {
            background = glass(accent, 24, 0.9f)
            setPadding(dp(14), dp(16), dp(14), dp(16))
            addView(value)
            addView(caption(label), lp(top = dp(2)))
        }
        tile to value
    }

    private fun notice(
        title: String,
        action: String,
        accent: Int,
        onAction: () -> Unit,
        body: String = "",
    ): Pair<LinearLayout, TextView> = with(ctx) {
        val bodyView = secondary(body)
        val card = card(accent).apply {
            addView(row().apply {
                addView(icon(R.drawable.ic_warning, accent, 20))
                addView(text(title, 17f, weight = Weight.MEDIUM), lp(WRAP, WRAP, start = dp(8)))
            })
            addView(bodyView, lp(top = dp(6)))
            addView(button(action, accent, onClick = onAction), lp(WRAP, WRAP, top = dp(12)))
            visibility = View.GONE
        }
        card to bodyView
    }

    private fun youTubeCard(): View = with(ctx) {
        row().apply {
            background = glass(Palette.RED, 28, 1.1f)
            setPadding(dp(18), dp(18), dp(18), dp(18))
            val badge = FrameLayout(ctx).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR, intArrayOf(0xFFFF4D5E.toInt(), 0xFFB3123C.toInt()),
                ).apply { cornerRadius = dp(16).toFloat() }
                addView(icon(R.drawable.ic_play, Palette.WHITE, 28), FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER))
            }
            addView(badge, LinearLayout.LayoutParams(dp(52), dp(52)))
            addView(column().apply {
                addView(text("YouTube without ads", 17f, weight = Weight.MEDIUM))
                addView(secondary("Watch here, or tap Share → Watch ad-free in the YouTube app").apply { textSize = 13f })
            }, lp(0, WRAP, 1f, start = dp(14), end = dp(14)))
            addView(icon(R.drawable.ic_chevron, Palette.TEXT3, 24))
            onTap(actions.openYouTube)
        }
    }

    private fun topAppsCard(): View = with(ctx) {
        card().apply {
            addView(row().apply {
                addView(text("Most blocked apps", 17f, weight = Weight.MEDIUM), lp(0, WRAP, 1f))
                addView(text("See activity", 14f, Palette.TEAL).apply {
                    setPadding(dp(8), dp(8), 0, dp(8))
                    onTap { actions.openTab(1) }
                })
            })
            addView(topEmpty, lp(top = dp(6)))
            addView(topList)
        }
    }
}

/** The big on/off button: a glass disc inside a gradient ring that slowly turns while protection is on. */
private class PowerOrb(ctx: Context, onClick: () -> Unit) {
    private val halo = HaloView(ctx)
    private val ring = RingView(ctx)
    private val label = ctx.text("OFF", 13f, Palette.TEXT2, Weight.BOLD).apply { letterSpacing = 0.15f }
    private val power = ctx.icon(R.drawable.ic_power, Palette.TEXT2, 60)
    private val disc = ctx.column().apply {
        gravity = Gravity.CENTER
        addView(power)
        addView(label, lp(WRAP, WRAP, top = ctx.dp(6)))
        contentDescription = "Turn protection on or off"
        onTap(onClick)
    }
    val view = FrameLayout(ctx).apply {
        addView(halo, FrameLayout.LayoutParams(MATCH, MATCH))
        addView(ring, FrameLayout.LayoutParams(ctx.dp(196), ctx.dp(196), Gravity.CENTER))
        addView(disc, FrameLayout.LayoutParams(ctx.dp(168), ctx.dp(168), Gravity.CENTER))
    }
    private val animate = !Device.isLowEnd(ctx)
    private val spin = ObjectAnimator.ofFloat(ring, View.ROTATION, 0f, 360f).apply {
        duration = 10_000
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
    }
    private var on: Boolean? = null
    private var visible = false

    fun setOn(value: Boolean) {
        if (on == value) return
        on = value
        ring.setOn(value)
        val tint = if (value) Palette.WHITE else Palette.TEXT2
        power.setColorFilter(tint)
        label.setTextColor(tint)
        label.text = if (value) "ON" else "OFF"
        disc.background = view.context.glass(if (value) Palette.TEAL else Palette.WHITE, 200, if (value) 1.8f else 1.1f)
        halo.animate().alpha(if (value) 1f else 0f).setDuration(if (animate) 600 else 0).start()
        updateSpin()
    }

    fun resume() {
        visible = true
        updateSpin()
    }

    fun pause() {
        visible = false
        updateSpin()
    }

    private fun updateSpin() {
        val run = animate && visible && on == true
        if (run && !spin.isStarted) spin.start() else if (!run && spin.isStarted) spin.cancel()
    }
}

private class HaloView(ctx: Context) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        alpha = 0f
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        paint.shader = RadialGradient(
            w / 2f, h / 2f, minOf(w, h) / 2f,
            intArrayOf(withAlpha(Palette.TEAL, 0.55f), withAlpha(Palette.BLUE, 0.18f), 0),
            null, Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawCircle(width / 2f, height / 2f, minOf(width, height) / 2f, paint)
    }
}

private class RingView(ctx: Context) : View(ctx) {
    private val stroke = ctx.dp(5).toFloat()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = stroke
    }
    private var on = false

    init {
        // Rotation is then a pure compositor transform: no redraw per frame.
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    fun setOn(value: Boolean) {
        on = value
        buildShader()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = buildShader()

    private fun buildShader() {
        if (width == 0) return
        val colors = if (on) {
            intArrayOf(Palette.TEAL, Palette.CYAN, Palette.BLUE, Palette.GREEN, Palette.TEAL)
        } else {
            intArrayOf(withAlpha(Palette.WHITE, 0.35f), withAlpha(Palette.WHITE, 0.06f), withAlpha(Palette.WHITE, 0.35f))
        }
        paint.shader = SweepGradient(width / 2f, height / 2f, colors, null)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawCircle(width / 2f, height / 2f, minOf(width, height) / 2f - stroke / 2, paint)
    }
}
