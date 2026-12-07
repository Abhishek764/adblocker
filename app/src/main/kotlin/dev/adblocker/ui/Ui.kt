package dev.adblocker.ui

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import kotlin.math.min

/**
 * The "liquid glass" toolkit, built on plain framework Views: no Compose, no AppCompat.
 * That keeps cold start fast and lets the app run on Android 5.0 (2014) phones.
 */
object Palette {
    const val NIGHT = 0xFF05070F.toInt()
    const val DEEP = 0xFF0B1030.toInt()
    const val TEAL = 0xFF2DD4BF.toInt()
    const val CYAN = 0xFF38BDF8.toInt()
    const val BLUE = 0xFF3B82F6.toInt()
    const val GREEN = 0xFF4ADE80.toInt()
    const val RED = 0xFFFF6B81.toInt()
    const val AMBER = 0xFFFBBF24.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()
    const val TEXT2 = 0xB3FFFFFF.toInt()
    const val TEXT3 = 0x73FFFFFF.toInt()
}

fun withAlpha(color: Int, alpha: Float): Int =
    (color and 0x00FFFFFF) or ((alpha * 255).toInt().coerceIn(0, 255) shl 24)

fun Context.dp(v: Number): Int = (v.toFloat() * resources.displayMetrics.density + 0.5f).toInt()

/** Old or low-memory phones skip decorative animations so every frame stays cheap. */
object Device {
    @Volatile
    private var lowEnd: Boolean? = null

    fun isLowEnd(ctx: Context): Boolean = lowEnd ?: run {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        (am.isLowRamDevice || am.memoryClass <= 128).also { lowEnd = it }
    }
}

/**
 * Translucent glass: tinted diagonal fill, a specular highlight across the top,
 * and a light rim. Shaders are built once per size change, so drawing is a few draw calls.
 */
class GlassDrawable(
    private val tint: Int,
    private val radius: Float,
    private val strength: Float,
    private val stroke: Float,
    private val base: Int = 0,
) : Drawable() {
    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = base }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shine = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = stroke
    }
    private val rect = RectF()

    override fun onBoundsChange(b: Rect) {
        rect.set(b)
        rect.inset(stroke / 2, stroke / 2)
        val l = b.left.toFloat()
        val t = b.top.toFloat()
        val r = b.right.toFloat()
        val btm = b.bottom.toFloat()
        fill.shader = LinearGradient(
            l, t, r, btm,
            withAlpha(tint, 0.17f * strength), withAlpha(tint, 0.05f * strength), Shader.TileMode.CLAMP,
        )
        shine.shader = LinearGradient(
            0f, t, 0f, t + (btm - t) * 0.42f,
            withAlpha(Palette.WHITE, 0.16f * min(strength, 1.5f)), 0, Shader.TileMode.CLAMP,
        )
        rim.shader = LinearGradient(
            l, t, r, btm,
            intArrayOf(withAlpha(Palette.WHITE, 0.55f), withAlpha(Palette.WHITE, 0.06f), withAlpha(Palette.WHITE, 0.24f)),
            null, Shader.TileMode.CLAMP,
        )
    }

    override fun draw(canvas: Canvas) {
        val r = min(radius, rect.height() / 2)
        if (base != 0) canvas.drawRoundRect(rect, r, r, basePaint)
        canvas.drawRoundRect(rect, r, r, fill)
        canvas.drawRoundRect(rect, r, r, shine)
        canvas.drawRoundRect(rect, r, r, rim)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

fun Context.glass(tint: Int = Palette.WHITE, radiusDp: Int = 28, strength: Float = 1f, base: Int = 0): Drawable =
    GlassDrawable(tint, dp(radiusDp).toFloat(), strength, dp(1).toFloat().coerceAtLeast(1f), base)

/**
 * Static colour fields behind everything. Drawn once into a hardware layer, so each
 * frame costs one textured quad no matter how slow the GPU is.
 */
class LiquidBackground(ctx: Context) : View(ctx) {
    private val basePaint = Paint()
    private val blobs = Array(4) { Paint(Paint.ANTI_ALIAS_FLAG) }
    private val centers = FloatArray(8)
    private val radii = FloatArray(4)

    var active = false
        set(value) {
            if (field == value) return
            field = value
            rebuild(width, height)
            invalidate()
        }

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = rebuild(w, h)

    private fun rebuild(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        basePaint.shader = LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            intArrayOf(Palette.NIGHT, Palette.DEEP, Palette.NIGHT), null, Shader.TileMode.CLAMP,
        )
        val energy = if (active) 1f else 0.6f
        val spec = arrayOf(
            floatArrayOf(0.15f, 0.16f, 0.85f, 0.55f),
            floatArrayOf(0.95f, 0.42f, 0.75f, 0.40f),
            floatArrayOf(0.20f, 0.84f, 0.65f, 0.22f),
            floatArrayOf(0.78f, 0.99f, 0.60f, 0.35f),
        )
        val colors = intArrayOf(if (active) Palette.TEAL else Palette.BLUE, Palette.BLUE, Palette.GREEN, Palette.CYAN)
        for (i in 0 until 4) {
            val s = spec[i]
            centers[i * 2] = w * s[0]
            centers[i * 2 + 1] = h * s[1]
            radii[i] = w * s[2]
            blobs[i].shader = RadialGradient(
                centers[i * 2], centers[i * 2 + 1], radii[i],
                withAlpha(colors[i], s[3] * energy), 0, Shader.TileMode.CLAMP,
            )
        }
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), basePaint)
        for (i in 0 until 4) canvas.drawCircle(centers[i * 2], centers[i * 2 + 1], radii[i], blobs[i])
    }
}

/** Click with a small "liquid" squish instead of a ripple. */
@SuppressLint("ClickableViewAccessibility")
fun View.onTap(action: () -> Unit) {
    isClickable = true
    setOnClickListener { action() }
    setOnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN ->
                v.animate().scaleX(0.96f).scaleY(0.96f).setDuration(90).setInterpolator(null).start()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                v.animate().scaleX(1f).scaleY(1f).setDuration(240).setInterpolator(OvershootInterpolator(3f)).start()
        }
        false
    }
}

// ---- layout helpers ----

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun lp(w: Int = MATCH, h: Int = WRAP, weight: Float = 0f, top: Int = 0, start: Int = 0, end: Int = 0) =
    LinearLayout.LayoutParams(w, h, weight).apply {
        topMargin = top
        marginStart = start
        marginEnd = end
    }

fun Context.column(): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

fun Context.row(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
}

private val MEDIUM: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
private val BOLD: Typeface = Typeface.create("sans-serif", Typeface.BOLD)

enum class Weight { REGULAR, MEDIUM, BOLD }

fun Context.text(
    s: CharSequence = "",
    sizeSp: Float = 15f,
    color: Int = Palette.WHITE,
    weight: Weight = Weight.REGULAR,
    maxLines: Int = Int.MAX_VALUE,
): TextView = TextView(this).apply {
    text = s
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
    setTextColor(color)
    typeface = when (weight) {
        Weight.REGULAR -> Typeface.DEFAULT
        Weight.MEDIUM -> MEDIUM
        Weight.BOLD -> BOLD
    }
    if (maxLines != Int.MAX_VALUE) {
        this.maxLines = maxLines
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    setLineSpacing(0f, 1.1f)
}

fun Context.title(s: String) = text(s, 34f, weight = Weight.BOLD).apply { letterSpacing = -0.02f }

fun Context.secondary(s: String = "") = text(s, 14f, Palette.TEXT2)

fun Context.caption(s: String = "") = text(s, 12f, Palette.TEXT3)

/** Large title with an optional line under it. */
fun Context.header(title: String, subtitle: String? = null): LinearLayout = column().apply {
    setPadding(0, dp(8), 0, dp(8))
    addView(title(title))
    if (subtitle != null) addView(secondary(subtitle), lp(top = dp(4)))
}

fun Context.sectionLabel(s: String) = text(s.uppercase(), 13f, Palette.TEXT3, Weight.MEDIUM).apply {
    letterSpacing = 0.06f
    setPadding(dp(6), dp(18), 0, dp(8))
}

fun Context.card(tint: Int = Palette.WHITE, padDp: Int = 20, strength: Float = 1f): LinearLayout = column().apply {
    background = glass(tint, 28, strength)
    setPadding(dp(padDp), dp(padDp), dp(padDp), dp(padDp))
}

fun Context.button(label: String, accent: Int? = null, icon: Int? = null, onClick: () -> Unit): TextView =
    text(label, 15f, weight = Weight.MEDIUM).apply {
        gravity = Gravity.CENTER
        background = glass(accent ?: Palette.WHITE, 18, if (accent != null) 2.2f else 1f)
        setPadding(dp(18), dp(13), dp(18), dp(13))
        if (icon != null) {
            setCompoundDrawablesRelativeWithIntrinsicBounds(tinted(icon, Palette.WHITE, 18), null, null, null)
            compoundDrawablePadding = dp(8)
        }
        onTap(onClick)
    }

fun Context.chip(label: String, onClick: () -> Unit): TextView = text(label, 14f, weight = Weight.MEDIUM).apply {
    setPadding(dp(16), dp(9), dp(16), dp(9))
    onTap(onClick)
}

fun TextView.setChipSelected(selected: Boolean) {
    setTextColor(if (selected) Palette.WHITE else Palette.TEXT2)
    background = context.glass(if (selected) Palette.TEAL else Palette.WHITE, 40, if (selected) 2f else 0.8f)
}

fun Context.tinted(res: Int, color: Int, sizeDp: Int? = null): Drawable {
    val d = getDrawable(res)!!.mutate()
    d.setTint(color)
    if (sizeDp != null) d.setBounds(0, 0, dp(sizeDp), dp(sizeDp))
    return d
}

fun Context.icon(res: Int, color: Int, sizeDp: Int): ImageView = ImageView(this).apply {
    setImageDrawable(tinted(res, color))
    layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
}

fun Context.field(
    hint: String,
    value: String = "",
    multiLine: Boolean = false,
    monospace: Boolean = false,
    leadingIcon: Int? = null,
): EditText = EditText(this).apply {
    setText(value)
    this.hint = hint
    setTextColor(Palette.WHITE)
    setHintTextColor(Palette.TEXT3)
    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
    background = glass(radiusDp = 18)
    setPadding(dp(16), dp(14), dp(16), dp(14))
    if (monospace) typeface = Typeface.MONOSPACE
    if (multiLine) {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        minLines = 3
        gravity = Gravity.TOP or Gravity.START
    } else {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        maxLines = 1
        isSingleLine = true
    }
    if (leadingIcon != null) {
        setCompoundDrawablesRelative(tinted(leadingIcon, Palette.TEXT3, 20), null, null, null)
        compoundDrawablePadding = dp(10)
    }
}

const val SUBTITLE_TAG = "subtitle"

/** A settings row: title and subtitle on the left, an optional control on the right. */
fun Context.settingRow(title: String, subtitle: String?, trailing: View? = null, onClick: (() -> Unit)? = null): LinearLayout =
    row().apply {
        setPadding(0, dp(10), 0, dp(10))
        val texts = column()
        texts.addView(text(title, 15f, weight = Weight.MEDIUM, maxLines = 1))
        if (subtitle != null) {
            texts.addView(secondary(subtitle).apply {
                textSize = 13f
                tag = SUBTITLE_TAG
            }, lp(top = dp(2)))
        }
        addView(texts, lp(0, WRAP, 1f, end = dp(12)))
        if (trailing != null) addView(trailing, LinearLayout.LayoutParams(WRAP, WRAP))
        if (onClick != null) onTap(onClick)
    }

fun Context.toggle(checked: Boolean, onChange: (Boolean) -> Unit): Switch = Switch(this).apply {
    isChecked = checked
    showText = false
    setOnCheckedChangeListener { _, on -> onChange(on) }
}

fun Context.hairline(): View = View(this).apply {
    setBackgroundColor(withAlpha(Palette.WHITE, 0.08f))
    layoutParams = lp(MATCH, dp(1).coerceAtLeast(1), top = dp(2))
}

/** Bottom fade so content never sits under the floating tab bar's labels. */
fun bottomScrim(): Drawable = GradientDrawable(
    GradientDrawable.Orientation.TOP_BOTTOM,
    intArrayOf(0, withAlpha(Palette.NIGHT, 0.94f)),
)
