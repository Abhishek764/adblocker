package dev.adblocker.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.ScrollView
import android.widget.TextView
import dev.adblocker.AdBlockVpnService
import dev.adblocker.BlockEngine
import dev.adblocker.BuildConfig
import dev.adblocker.FilterLists
import dev.adblocker.FilterUpdater
import dev.adblocker.Prefs
import dev.adblocker.R
import java.net.Inet6Address
import java.net.InetAddress
import java.text.DateFormat
import java.util.Date
import kotlin.concurrent.thread

class SettingsPage(private val ctx: Context, private val actions: AppActions) : Page {
    private val prefs = Prefs(ctx)
    private val main = Handler(Looper.getMainLooper())
    private val content = ctx.column()
    override val view = ScrollView(ctx).apply {
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        addView(content)
    }

    private var updateStatus: String? = null
    private val listStatus = ctx.caption()
    private val updateButton = ctx.button("Update lists now", icon = R.drawable.ic_refresh) { updateLists() }
    private val batteryButton = ctx.button("Allow", Palette.TEAL) { actions.requestBatteryExemption() }
    private val batteryRow = ctx.settingRow("Run in background", "", batteryButton)

    init {
        with(ctx) {
            content.addView(header("Settings"))

            content.addView(sectionLabel("Protection"))
            content.addView(card(padDp = 16).apply {
                addView(settingRow(
                    "Start automatically", "Turn protection back on after a restart or update",
                    toggle(prefs.autoStart) { prefs.autoStart = it },
                ))
                addView(hairline())
                addView(batteryRow)
                addView(hairline())
                addView(settingRow(
                    "Always-on VPN",
                    "Best protection: in Android's VPN settings, turn on Always-on and Block connections without VPN for AdBlocker",
                    onClick = actions.openVpnSettings,
                ))
                addView(hairline())
                addView(settingRow(
                    "Stop DNS bypass", "Catch apps that use their own DNS server (Google, Cloudflare, Quad9…)",
                    toggle(prefs.blockDnsBypass) {
                        prefs.blockDnsBypass = it
                        AdBlockVpnService.reload(ctx)
                    },
                ))
            })

            content.addView(sectionLabel("Filter lists"))
            content.addView(card(padDp = 16).apply {
                FilterLists.ALL.forEachIndexed { i, list ->
                    if (i > 0) addView(hairline())
                    addView(settingRow(list.name, list.description, toggle(list.id in prefs.enabledLists) { on ->
                        prefs.enabledLists = if (on) prefs.enabledLists + list.id else prefs.enabledLists - list.id
                        if (on && !FilterLists.file(ctx, list.id).exists()) updateLists() else BlockEngine.reloadAsync(ctx)
                    }))
                }
                addView(listStatus, lp(top = dp(12)))
                addView(updateButton, lp(top = dp(10)))
            })

            content.addView(sectionLabel("Your rules"))
            val blockField = field("ads.example.com", prefs.customBlock, multiLine = true, monospace = true)
            val allowField = field("cdn.example.com", prefs.customAllow, multiLine = true, monospace = true)
            content.addView(card(padDp = 16).apply {
                addView(secondary("Always block (one domain per line, subdomains included)"))
                addView(blockField, lp(top = dp(8)))
                addView(secondary("Never block"), lp(top = dp(14)))
                addView(allowField, lp(top = dp(8)))
                addView(button("Save rules", Palette.TEAL) {
                    prefs.customBlock = blockField.text.toString().trim()
                    prefs.customAllow = allowField.text.toString().trim()
                    BlockEngine.reloadAsync(ctx)
                    actions.toast("Rules saved")
                }, lp(top = dp(14)))
            })

            content.addView(sectionLabel("DNS server"))
            val dnsField = field("1.1.1.1", prefs.upstreamDns)
            content.addView(card(padDp = 16).apply {
                addView(secondary("Allowed requests are answered by this server"))
                addView(row().apply {
                    addView(dnsField, lp(0, WRAP, 1f))
                    addView(button("Save", Palette.TEAL) {
                        val ip = dnsField.text.toString().trim()
                        if (isIpLiteral(ip)) {
                            prefs.upstreamDns = ip
                            AdBlockVpnService.reload(ctx)
                            actions.toast("DNS server saved")
                        } else {
                            actions.toast("Enter an IP address, e.g. 1.1.1.1")
                        }
                    }, lp(WRAP, WRAP, start = dp(10)))
                }, lp(top = dp(8)))
            })

            content.addView(sectionLabel("About"))
            content.addView(card(padDp = 16).apply {
                addView(text("AdBlocker ${BuildConfig.VERSION_NAME}", 17f, weight = Weight.MEDIUM))
                addView(secondary(
                    "Blocks ad and tracker domains for every app on this phone with a local VPN. Your traffic never " +
                        "leaves the device through us: only DNS lookups are checked, on the phone itself.",
                ), lp(top = dp(4)))
                addView(caption("Filter lists: HaGeZi, AdGuard, OISD, StevenBlack. Their authors keep them up to date."), lp(top = dp(8)))
            })
        }
    }

    override fun setInsets(top: Int, bottom: Int) {
        content.setPadding(ctx.dp(20), top + ctx.dp(12), ctx.dp(20), bottom)
    }

    override fun refresh(snap: Snapshot) {
        batteryRow.findViewWithTag<TextView>(SUBTITLE_TAG)?.update(if (snap.batteryUnrestricted) "Allowed: Android won't stop the blocker" else "Restricted: Android may stop the blocker")
        batteryButton.visibility = if (snap.batteryUnrestricted) View.GONE else View.VISIBLE

        listStatus.update(
            updateStatus ?: if (snap.lastUpdate == 0L) "Lists not downloaded yet"
            else "Updated ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(snap.lastUpdate))} · ${"%,d".format(snap.rules)} domains",
        )
        updateButton.update(if (snap.updating) "Updating…" else "Update lists now")
        updateButton.isEnabled = !snap.updating
        updateButton.alpha = if (snap.updating) 0.45f else 1f
    }

    private fun updateLists() {
        if (FilterUpdater.isRunning) return
        val app = ctx.applicationContext
        thread(name = "list-update") {
            val result = FilterUpdater.updateAll(app) { msg -> main.post { updateStatus = msg; listStatus.text = msg } }
            main.post {
                updateStatus = result
                listStatus.text = result
            }
        }
    }
}

private val IPV4 = Regex("^((25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)$")
private val IPV6 = Regex("^[0-9a-fA-F:]+$")

/** The regexes guarantee a numeric literal, so InetAddress parses it without any DNS lookup. */
private fun isIpLiteral(s: String): Boolean = IPV4.matches(s) ||
    (s.contains(':') && IPV6.matches(s) && try {
        InetAddress.getByName(s) is Inet6Address
    } catch (e: Exception) {
        false
    })
