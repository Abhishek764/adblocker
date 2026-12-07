package dev.adblocker.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.adblocker.AdBlockVpnService
import dev.adblocker.BlockEngine
import dev.adblocker.FilterLists
import dev.adblocker.FilterUpdater
import dev.adblocker.Prefs
import dev.adblocker.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

@Composable
fun SettingsScreen(snap: Snapshot, actions: AppActions) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val scope = rememberCoroutineScope()

    var autoStart by remember { mutableStateOf(prefs.autoStart) }
    var blockBypass by remember { mutableStateOf(prefs.blockDnsBypass) }
    var lists by remember { mutableStateOf(prefs.enabledLists) }
    var customBlock by remember { mutableStateOf(prefs.customBlock) }
    var customAllow by remember { mutableStateOf(prefs.customAllow) }
    var upstream by remember { mutableStateOf(prefs.upstreamDns) }
    var updateStatus by remember { mutableStateOf<String?>(null) }

    fun updateLists() {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                FilterUpdater.updateAll(ctx.applicationContext) { msg -> updateStatus = msg }
            }
            updateStatus = result
        }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = screenPadding(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item { ScreenHeader("Settings") }

        item { SectionLabel("Protection") }
        item {
            GlassCard(padding = 16) {
                GlassRow("Start automatically", "Turn protection back on after a restart or update") {
                    GlassSwitch(autoStart) {
                        autoStart = it
                        prefs.autoStart = it
                    }
                }
                Hairline()
                GlassRow(
                    "Run in background",
                    if (snap.batteryUnrestricted) "Allowed: Android won't stop the blocker" else "Restricted: Android may stop the blocker",
                    onClick = if (snap.batteryUnrestricted) null else actions.requestBatteryExemption,
                ) {
                    if (!snap.batteryUnrestricted) GlassButton("Allow", accent = Palette.Teal, onClick = actions.requestBatteryExemption)
                }
                Hairline()
                GlassRow(
                    "Always-on VPN",
                    "Best protection: in Android's VPN settings, turn on Always-on and Block connections without VPN for AdBlocker",
                    onClick = actions.openVpnSettings,
                )
                Hairline()
                GlassRow("Stop DNS bypass", "Catch apps that use their own DNS server (Google, Cloudflare, Quad9…)") {
                    GlassSwitch(blockBypass) {
                        blockBypass = it
                        prefs.blockDnsBypass = it
                        AdBlockVpnService.reload(ctx)
                    }
                }
            }
        }

        item { SectionLabel("Filter lists") }
        item {
            GlassCard(padding = 16) {
                FilterLists.ALL.forEachIndexed { i, list ->
                    if (i > 0) Hairline()
                    GlassRow(list.name, list.description) {
                        GlassSwitch(list.id in lists) { on ->
                            lists = if (on) lists + list.id else lists - list.id
                            prefs.enabledLists = lists
                            if (on && !FilterLists.file(ctx, list.id).exists()) updateLists() else BlockEngine.reloadAsync(ctx)
                        }
                    }
                }
                Text(
                    updateStatus ?: if (snap.lastUpdate == 0L) "Lists not downloaded yet"
                    else "Updated ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(snap.lastUpdate))} · ${"%,d".format(snap.rules)} domains",
                    style = Type.caption,
                    modifier = Modifier.padding(top = 12.dp, bottom = 10.dp),
                )
                GlassButton(
                    if (snap.updating) "Updating…" else "Update lists now",
                    Modifier.fillMaxWidth(),
                    icon = R.drawable.ic_refresh,
                    enabled = !snap.updating,
                    onClick = ::updateLists,
                )
            }
        }

        item { SectionLabel("Your rules") }
        item {
            GlassCard(padding = 16) {
                Text("Always block (one domain per line, subdomains included)", style = Type.secondary)
                GlassTextField(customBlock, { customBlock = it }, "ads.example.com", Modifier.padding(top = 8.dp), singleLine = false, minLines = 3, monospace = true)
                Text("Never block", style = Type.secondary, modifier = Modifier.padding(top = 14.dp))
                GlassTextField(customAllow, { customAllow = it }, "cdn.example.com", Modifier.padding(top = 8.dp), singleLine = false, minLines = 3, monospace = true)
                GlassButton("Save rules", Modifier.fillMaxWidth().padding(top = 14.dp), accent = Palette.Teal) {
                    prefs.customBlock = customBlock.trim()
                    prefs.customAllow = customAllow.trim()
                    BlockEngine.reloadAsync(ctx)
                    actions.toast("Rules saved")
                }
            }
        }

        item { SectionLabel("DNS server") }
        item {
            GlassCard(padding = 16) {
                Text("Allowed requests are answered by this server", style = Type.secondary)
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassTextField(upstream, { upstream = it.trim() }, "1.1.1.1", Modifier.weight(1f))
                    GlassButton("Save", accent = Palette.Teal) {
                        if (isIpLiteral(upstream)) {
                            prefs.upstreamDns = upstream
                            AdBlockVpnService.reload(ctx)
                            actions.toast("DNS server saved")
                        } else {
                            actions.toast("Enter an IP address, e.g. 1.1.1.1")
                        }
                    }
                }
            }
        }

        item { SectionLabel("About") }
        item {
            GlassCard(padding = 16) {
                Column {
                    Text("AdBlocker 1.0", style = Type.headline)
                    Text(
                        "Blocks ad and tracker domains for every app on this phone with a local VPN. Your traffic never leaves the device through us: only DNS lookups are checked, on the phone itself.",
                        style = Type.secondary,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    Text(
                        "Filter lists: HaGeZi, AdGuard, OISD, StevenBlack. Their authors keep them up to date.",
                        style = Type.caption,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        }
    }
}

private fun isIpLiteral(s: String): Boolean {
    val v4 = Regex("^((25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)$")
    val v6 = Regex("^[0-9a-fA-F:]+$")
    return v4.matches(s) || (s.contains(':') && v6.matches(s))
}
