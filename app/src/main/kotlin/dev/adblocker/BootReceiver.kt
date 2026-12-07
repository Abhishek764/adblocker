package dev.adblocker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.util.Log

/** Turns protection back on after a reboot or an app update, if it was on before. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val prefs = Prefs(ctx)
        if (!prefs.autoStart || !prefs.wasRunning) return
        if (VpnService.prepare(ctx) != null) return // VPN permission was revoked
        try {
            AdBlockVpnService.start(ctx)
        } catch (e: Exception) {
            Log.w("BootReceiver", "Could not restart protection", e)
        }
    }
}
