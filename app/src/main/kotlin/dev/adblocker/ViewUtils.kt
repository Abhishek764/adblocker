package dev.adblocker

import android.content.Context
import android.os.Build
import android.view.View
import android.view.WindowInsets
import android.widget.Toast

/** Pads a root view so content stays clear of the status/navigation bars (edge-to-edge on Android 15+). */
fun View.applySystemBarPadding() {
    val l = paddingLeft
    val t = paddingTop
    val r = paddingRight
    val b = paddingBottom
    setOnApplyWindowInsetsListener { v, insets ->
        if (Build.VERSION.SDK_INT >= 30) {
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
            v.setPadding(l + bars.left, t + bars.top, r + bars.right, b + bars.bottom)
        } else {
            @Suppress("DEPRECATION")
            v.setPadding(
                l + insets.systemWindowInsetLeft, t + insets.systemWindowInsetTop,
                r + insets.systemWindowInsetRight, b + insets.systemWindowInsetBottom,
            )
        }
        insets
    }
    requestApplyInsets()
}

fun Context.toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

fun dnsTypeName(type: Int): String = when (type) {
    1 -> "A"
    5 -> "CNAME"
    12 -> "PTR"
    16 -> "TXT"
    28 -> "AAAA"
    33 -> "SRV"
    64 -> "SVCB"
    65 -> "HTTPS"
    else -> "TYPE$type"
}
