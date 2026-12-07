package dev.adblocker.ui

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.os.PowerManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.adblocker.AdBlockVpnService
import dev.adblocker.BlockEngine
import dev.adblocker.FilterUpdater
import dev.adblocker.Prefs
import dev.adblocker.QueryLog
import dev.adblocker.R
import kotlinx.coroutines.delay

/** Everything the UI shows, re-read a few times per second. */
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
        fun read(ctx: Context): Snapshot {
            val prefs = Prefs(ctx)
            return Snapshot(
                running = AdBlockVpnService.isRunning,
                sessionBlocked = QueryLog.blocked.get(),
                sessionTotal = QueryLog.total.get(),
                lifetimeBlocked = prefs.lifetimeBlocked + QueryLog.unsavedBlocked.get(),
                rules = BlockEngine.matcher.blockedCount,
                loading = BlockEngine.loading,
                updating = FilterUpdater.isRunning,
                privateDnsHost = privateDnsHost(ctx),
                batteryUnrestricted = ctx.getSystemService(PowerManager::class.java)
                    ?.isIgnoringBatteryOptimizations(ctx.packageName) ?: true,
                logVersion = QueryLog.version,
                lastUpdate = prefs.lastUpdate,
            )
        }

        /** Non-null when Private DNS is in strict mode, which sends DNS around the VPN. */
        private fun privateDnsHost(ctx: Context): String? {
            if (Build.VERSION.SDK_INT < 28) return null
            val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return null
            return try {
                @Suppress("DEPRECATION")
                cm.allNetworks.firstNotNullOfOrNull { cm.getLinkProperties(it)?.privateDnsServerName }
            } catch (e: SecurityException) {
                null
            }
        }
    }
}

/** Platform actions the activity performs for the UI. */
class AppActions(
    val toggleProtection: () -> Unit,
    val openYouTube: () -> Unit,
    val requestBatteryExemption: () -> Unit,
    val openVpnSettings: () -> Unit,
    val openNetworkSettings: () -> Unit,
    val toast: (String) -> Unit,
)

private class TabItem(val label: String, val icon: Int)

private val TABS = listOf(
    TabItem("Home", R.drawable.ic_shield),
    TabItem("Activity", R.drawable.ic_list),
    TabItem("Apps", R.drawable.ic_apps),
    TabItem("Settings", R.drawable.ic_settings),
)

/** Content padding that clears the status bar on top and the floating tab bar at the bottom. */
@Composable
fun screenPadding(): PaddingValues {
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    return PaddingValues(start = 20.dp, end = 20.dp, top = top + 12.dp, bottom = 140.dp)
}

@Composable
fun AdBlockerApp(actions: AppActions) {
    val ctx = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var snap by remember { mutableStateOf(Snapshot.read(ctx)) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(700)
            snap = Snapshot.read(ctx)
        }
    }
    BackHandler(enabled = tab != 0) { tab = 0 }

    MaterialTheme(colorScheme = darkColorScheme(primary = Palette.Teal, background = Palette.Night)) {
        Box(Modifier.fillMaxSize().background(Palette.Night)) {
            LiquidBackground(active = snap.running)
            AnimatedContent(
                targetState = tab,
                transitionSpec = {
                    (fadeIn(tween(260)) + scaleIn(tween(260), initialScale = 0.98f)) togetherWith fadeOut(tween(160))
                },
                label = "tabs",
            ) { t ->
                when (t) {
                    0 -> HomeScreen(snap, actions, onOpenTab = { tab = it })
                    1 -> ActivityScreen(snap, actions)
                    2 -> AppsScreen(actions)
                    else -> SettingsScreen(snap, actions)
                }
            }
            // Fade content out under the floating tab bar so its labels never sit on top of text.
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(210.dp)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Palette.Night.copy(alpha = 0.94f)))),
            )
            GlassTabBar(
                selected = tab,
                onSelect = { tab = it },
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 14.dp),
            )
        }
    }
}

@Composable
private fun GlassTabBar(selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    BoxWithConstraints(
        modifier
            .padding(horizontal = 22.dp)
            .fillMaxWidth()
            .height(70.dp)
            .background(
                Brush.verticalGradient(listOf(Palette.Deep.copy(alpha = 0.97f), Palette.Night.copy(alpha = 0.97f))),
                RoundedCornerShape(35.dp),
            )
            .glass(RoundedCornerShape(35.dp), strength = 1.3f),
    ) {
        val itemWidth = maxWidth / TABS.size
        val x by animateDpAsState(itemWidth * selected, spring(dampingRatio = 0.62f, stiffness = 380f), label = "pill")
        // The selection "drop" that slides between tabs.
        Box(
            Modifier
                .offset(x = x)
                .width(itemWidth)
                .fillMaxHeight()
                .padding(6.dp)
                .glass(RoundedCornerShape(29.dp), tint = Palette.Teal, strength = 1.8f),
        )
        Row(Modifier.fillMaxSize()) {
            TABS.forEachIndexed { i, item ->
                val isSelected = i == selected
                Column(
                    Modifier.weight(1f).fillMaxHeight().liquidClick { onSelect(i) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        painterResource(item.icon),
                        contentDescription = item.label,
                        tint = if (isSelected) Color.White else Palette.TextTertiary,
                        modifier = Modifier.size(22.dp),
                    )
                    Text(
                        item.label,
                        fontSize = 11.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isSelected) Color.White else Palette.TextTertiary,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
            }
        }
    }
}

fun compactNumber(n: Long): String = when {
    n >= 1_000_000 -> "%.1fM".format(n / 1_000_000.0)
    n >= 10_000 -> "${n / 1000}K"
    else -> "%,d".format(n)
}
