package dev.adblocker

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import dev.adblocker.ui.AdBlockerApp
import dev.adblocker.ui.AppActions
import kotlin.concurrent.thread

class MainActivity : ComponentActivity() {

    private val vpnConsent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) AdBlockVpnService.start(this)
        else toast("AdBlocker needs the VPN permission to block ads")
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        BlockEngine.ensureLoaded(this)
        updateListsIfStale()

        val actions = AppActions(
            toggleProtection = ::toggleProtection,
            openYouTube = { startActivity(Intent(this, YouTubeActivity::class.java)) },
            requestBatteryExemption = ::requestBatteryExemption,
            openVpnSettings = { safeStart(Intent(Settings.ACTION_VPN_SETTINGS)) },
            openNetworkSettings = { safeStart(Intent(Settings.ACTION_WIRELESS_SETTINGS)) },
            toast = { toast(it) },
        )
        setContent { AdBlockerApp(actions) }
    }

    private fun toggleProtection() {
        if (AdBlockVpnService.isRunning) {
            AdBlockVpnService.stop(this)
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        val consent = VpnService.prepare(this)
        if (consent != null) vpnConsent.launch(consent) else AdBlockVpnService.start(this)
    }

    @SuppressLint("BatteryLife") // A VPN blocker is a permitted use case for this request.
    private fun requestBatteryExemption() {
        safeStart(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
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

    companion object {
        private const val DAY_MS = 24L * 60 * 60 * 1000
    }
}
