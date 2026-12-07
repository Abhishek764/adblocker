package dev.adblocker.ui

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.os.PowerManager
import android.view.View
import dev.adblocker.AdBlockVpnService
import dev.adblocker.BlockEngine
import dev.adblocker.FilterUpdater
import dev.adblocker.Prefs
import dev.adblocker.QueryLog

/** Everything the UI shows. Cheap fields are re-read every tick; system lookups less often. */
data class Snapshot(
    val running: Boolean,
    val sessionBlocked: Long,
    val sessionTotal: Long,
    val lifetimeBlocked: Long,
    val rules: Int,
    val loading: Boolean,
    val updating: Boolean,
    val privateDnsHost: String?,
    val batteryUnrestricted: Boolean,
    val logVersion: Long,
    val lastUpdate: Long,
) {
    companion object {
        /** [system] null re-queries Private DNS and battery state (binder calls); otherwise reuses them. */
        fun read(ctx: Context, system: Snapshot?): Snapshot {
            val prefs = Prefs(ctx)
            return Snapshot(
                running = AdBlockVpnService.isRunning,
                sessionBlocked = QueryLog.blocked.get(),
                sessionTotal = QueryLog.total.get(),
                lifetimeBlocked = prefs.lifetimeBlocked + QueryLog.unsavedBlocked.get(),
                rules = BlockEngine.matcher.blockedCount,
                loading = BlockEngine.loading,
                updating = FilterUpdater.isRunning,
                privateDnsHost = if (system != null) system.privateDnsHost else privateDnsHost(ctx),
                batteryUnrestricted = system?.batteryUnrestricted ?: batteryUnrestricted(ctx),
                logVersion = QueryLog.version,
                lastUpdate = prefs.lastUpdate,
            )
        }

        private fun batteryUnrestricted(ctx: Context): Boolean {
            if (Build.VERSION.SDK_INT < 23) return true // no Doze before Android 6
            val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
            return pm.isIgnoringBatteryOptimizations(ctx.packageName)
        }

        /** Non-null when Private DNS is in strict mode, which sends DNS around the VPN. */
        private fun privateDnsHost(ctx: Context): String? {
            if (Build.VERSION.SDK_INT < 28) return null
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
            return try {
                @Suppress("DEPRECATION")
                cm.allNetworks.firstNotNullOfOrNull { cm.getLinkProperties(it)?.privateDnsServerName }
            } catch (e: SecurityException) {
                null
            }
        }
    }
}

/** Platform actions the activity performs for the pages. */
class AppActions(
    val toggleProtection: () -> Unit,
    val openYouTube: () -> Unit,
    val requestBatteryExemption: () -> Unit,
    val openVpnSettings: () -> Unit,
    val openNetworkSettings: () -> Unit,
    val openTab: (Int) -> Unit,
    val toast: (String) -> Unit,
)

/** One tab. Built once, then refreshed in place: no view churn while the app is open. */
interface Page {
    val view: View
    fun refresh(snap: Snapshot)
    fun setInsets(top: Int, bottom: Int)
    fun onShown() {}
    fun onHidden() {}
}

fun compactNumber(n: Long): String = when {
    n >= 1_000_000 -> "%.1fM".format(n / 1_000_000.0)
    n >= 10_000 -> "${n / 1000}K"
    else -> "%,d".format(n)
}

fun appLabel(ctx: Context, pkg: String): String = try {
    val pm = ctx.packageManager
    pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
} catch (e: Exception) {
    pkg
}
