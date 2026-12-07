package dev.adblocker.ui

import android.content.Context
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.adblocker.QueryLog
import dev.adblocker.R

@Composable
fun HomeScreen(snap: Snapshot, actions: AppActions, onOpenTab: (Int) -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = screenPadding(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { ScreenHeader("AdBlocker", if (snap.running) "Protection is on" else "Protection is off") }

        item {
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                PowerOrb(on = snap.running, onClick = actions.toggleProtection)
                Spacer(Modifier.height(10.dp))
                Text(
                    if (snap.running) "Blocking ads in every app" else "Tap to protect this phone",
                    style = Type.title,
                    textAlign = TextAlign.Center,
                )
                Text(
                    when {
                        snap.updating -> "Updating filter lists…"
                        snap.loading -> "Loading filter lists…"
                        else -> "${compactNumber(snap.rules.toLong())} ad & tracker domains in your blocklist"
                    },
                    style = Type.secondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatTile("Blocked now", compactNumber(snap.sessionBlocked), Palette.Teal, Modifier.weight(1f))
                StatTile("All time", compactNumber(snap.lifetimeBlocked), Palette.Blue, Modifier.weight(1f))
                StatTile("Requests", compactNumber(snap.sessionTotal), Palette.Cyan, Modifier.weight(1f))
            }
        }

        snap.privateDnsHost?.let { host ->
            item {
                NoticeCard(
                    title = "Private DNS is skipping the blocker",
                    body = "Your phone sends DNS to \"$host\" directly. Open Network settings → Private DNS and choose Off or Automatic.",
                    action = "Open settings",
                    onAction = actions.openNetworkSettings,
                    accent = Palette.Amber,
                )
            }
        }

        if (snap.running && !snap.batteryUnrestricted) {
            item {
                NoticeCard(
                    title = "Keep protection running",
                    body = "Allow AdBlocker to run in the background so Android doesn't stop it to save battery. It uses almost no power.",
                    action = "Allow",
                    onAction = actions.requestBatteryExemption,
                    accent = Palette.Teal,
                )
            }
        }

        item { YouTubeCard(actions.openYouTube) }
        item { TopAppsCard(snap, onSeeAll = { onOpenTab(1) }) }
    }
}

@Composable
private fun PowerOrb(on: Boolean, onClick: () -> Unit) {
    val inf = rememberInfiniteTransition(label = "orb")
    val rotation by inf.animateFloat(0f, 360f, infiniteRepeatable(tween(10_000, easing = LinearEasing)), label = "rot")
    val pulse by inf.animateFloat(
        0.94f, 1.06f,
        infiniteRepeatable(tween(2400, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "pulse",
    )
    val glow by animateFloatAsState(if (on) 1f else 0f, tween(900), label = "glow")
    val iconTint by animateColorAsState(if (on) Color.White else Palette.TextSecondary, tween(600), label = "icon")

    Box(Modifier.size(240.dp), contentAlignment = Alignment.Center) {
        // Soft halo
        Canvas(
            Modifier.fillMaxSize().graphicsLayer {
                val s = 1f + (pulse - 1f) * glow
                scaleX = s
                scaleY = s
            },
        ) {
            drawCircle(
                Brush.radialGradient(listOf(Palette.Teal.copy(alpha = 0.55f * glow), Palette.Blue.copy(alpha = 0.18f * glow), Color.Transparent)),
                radius = size.minDimension / 2,
            )
        }
        // Rotating liquid ring
        Canvas(Modifier.size(196.dp).graphicsLayer { rotationZ = rotation }) {
            val stroke = 5.dp.toPx()
            val colors = if (on) {
                listOf(Palette.Teal, Palette.Cyan, Palette.Blue, Palette.Green, Palette.Teal)
            } else {
                listOf(Color.White.copy(alpha = 0.35f), Color.White.copy(alpha = 0.06f), Color.White.copy(alpha = 0.35f))
            }
            drawCircle(Brush.sweepGradient(colors), radius = size.minDimension / 2 - stroke / 2, style = Stroke(stroke))
        }
        // Glass button
        Box(
            Modifier
                .size(168.dp)
                .glass(CircleShape, tint = if (on) Palette.Teal else Color.White, strength = if (on) 1.8f else 1.1f)
                .liquidClick(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(painterResource(R.drawable.ic_power), contentDescription = if (on) "Turn off" else "Turn on", tint = iconTint, modifier = Modifier.size(60.dp))
                Text(if (on) "ON" else "OFF", color = iconTint, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp, modifier = Modifier.padding(top = 6.dp))
            }
        }
    }
}

@Composable
private fun StatTile(label: String, value: String, accent: Color, modifier: Modifier = Modifier) {
    Column(modifier.glass(RoundedCornerShape(24.dp), tint = accent, strength = 0.9f).padding(horizontal = 14.dp, vertical = 16.dp)) {
        Text(value, style = Type.title.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold), maxLines = 1)
        Text(label, style = Type.caption, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun NoticeCard(title: String, body: String, action: String, onAction: () -> Unit, accent: Color) {
    GlassCard(tint = accent) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_warning), null, tint = accent, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(title, style = Type.headline)
        }
        Text(body, style = Type.secondary, modifier = Modifier.padding(top = 6.dp, bottom = 12.dp))
        GlassButton(action, accent = accent, onClick = onAction)
    }
}

@Composable
private fun YouTubeCard(onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().glass(tint = Palette.Red, strength = 1.1f).liquidClick(onClick = onClick).padding(18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(52.dp).clip(RoundedCornerShape(16.dp))
                .background(Brush.linearGradient(listOf(Color(0xFFFF4D5E), Color(0xFFB3123C)))),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_play), null, tint = Color.White, modifier = Modifier.size(28.dp))
        }
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text("YouTube without ads", style = Type.headline)
            Text("Watch here, or tap Share → Watch ad-free in the YouTube app", style = Type.secondary.copy(fontSize = 13.sp))
        }
        Icon(painterResource(R.drawable.ic_chevron), null, tint = Palette.TextTertiary)
    }
}

@Composable
private fun TopAppsCard(snap: Snapshot, onSeeAll: () -> Unit) {
    val ctx = LocalContext.current
    val top = remember(snap.logVersion / 20) {
        QueryLog.blockedByApp.entries
            .map { it.key to it.value.get() }
            .sortedByDescending { it.second }
            .take(4)
    }
    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Most blocked apps", style = Type.headline, modifier = Modifier.weight(1f))
            Text("See activity", style = Type.secondary.copy(color = Palette.Teal), modifier = Modifier.liquidClick(onClick = onSeeAll))
        }
        if (top.isEmpty()) {
            Text(
                if (snap.running) "Use your apps; blocked ads will show up here." else "Turn on protection to start blocking.",
                style = Type.secondary,
                modifier = Modifier.padding(top = 10.dp),
            )
        } else {
            val max = top.first().second.coerceAtLeast(1)
            top.forEach { (key, count) ->
                Column(Modifier.padding(top = 12.dp)) {
                    Row {
                        Text(appLabel(ctx, key), style = Type.body, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text("%,d".format(count), style = Type.secondary)
                    }
                    Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(6.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.08f))) {
                        Box(
                            Modifier.fillMaxWidth(count.toFloat() / max).height(6.dp).clip(CircleShape)
                                .background(Brush.horizontalGradient(listOf(Palette.Teal, Palette.Blue))),
                        )
                    }
                }
            }
        }
    }
}

fun appLabel(ctx: Context, key: String): String = try {
    val pm = ctx.packageManager
    pm.getApplicationLabel(pm.getApplicationInfo(key, 0)).toString()
} catch (e: Exception) {
    key
}
