package dev.adblocker.ui

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import dev.adblocker.AdBlockVpnService
import dev.adblocker.Prefs
import dev.adblocker.QueryLog
import dev.adblocker.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class InstalledApp(val pkg: String, val label: String, val icon: ImageBitmap?, val system: Boolean)

@Composable
fun AppsScreen(actions: AppActions) {
    val ctx = LocalContext.current
    val apps by produceState<List<InstalledApp>?>(null) { value = withContext(Dispatchers.IO) { loadApps(ctx) } }
    var excluded by remember { mutableStateOf(Prefs(ctx).excludedApps) }
    var query by rememberSaveable { mutableStateOf("") }

    val shown = remember(apps, query, excluded) {
        val q = query.trim().lowercase()
        apps.orEmpty()
            .filter { q.isEmpty() || it.label.lowercase().contains(q) || it.pkg.contains(q) }
            // Excluded apps first, then the ones with the most blocked ads.
            .sortedWith(
                compareByDescending<InstalledApp> { it.pkg in excluded }
                    .thenByDescending { QueryLog.blockedByApp[it.pkg]?.get() ?: 0L }
                    .thenBy { it.label.lowercase() },
            )
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = screenPadding(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            ScreenHeader("Apps", "Ads are blocked in every app. Turn filtering off for an app that breaks or refuses to work.")
        }
        item { GlassTextField(query, { query = it }, "Search apps", leadingIcon = R.drawable.ic_search) }
        if (apps == null) {
            item { GlassCard { Text("Loading apps…", style = Type.secondary) } }
        }
        items(shown, key = { it.pkg }) { app ->
            val filtered = app.pkg !in excluded
            AppRow(app, QueryLog.blockedByApp[app.pkg]?.get() ?: 0L, filtered) { on ->
                excluded = if (on) excluded - app.pkg else excluded + app.pkg
                Prefs(ctx).excludedApps = excluded
                AdBlockVpnService.reload(ctx)
                actions.toast(if (on) "Filtering ${app.label}" else "${app.label} is no longer filtered")
            }
        }
    }
}

@Composable
private fun AppRow(app: InstalledApp, blocked: Long, filtered: Boolean, onToggle: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().glass(RoundedCornerShape(22.dp), strength = 0.8f).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(Palette.Deep)) {
            app.icon?.let { Image(it, contentDescription = null, modifier = Modifier.fillMaxSize()) }
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(app.label, style = Type.body.copy(fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                when {
                    !filtered -> "Not filtered"
                    blocked > 0 -> "%,d ads blocked".format(blocked)
                    else -> "Filtered"
                },
                style = Type.caption.copy(color = if (filtered) Palette.TextSecondary else Palette.Amber),
            )
        }
        GlassSwitch(filtered, onToggle)
    }
}

/** Apps with a launcher icon (what users recognise), plus their icons as bitmaps. */
private fun loadApps(ctx: Context): List<InstalledApp> {
    val pm = ctx.packageManager
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val size = (44 * ctx.resources.displayMetrics.density).toInt()
    return pm.queryIntentActivities(launcher, 0)
        .map { it.activityInfo.applicationInfo }
        .distinctBy { it.packageName }
        .filter { it.packageName != ctx.packageName }
        .map { info ->
            InstalledApp(
                pkg = info.packageName,
                label = pm.getApplicationLabel(info).toString(),
                icon = try {
                    pm.getApplicationIcon(info).toBitmap(size, size).asImageBitmap()
                } catch (e: Exception) {
                    null
                },
                system = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
            )
        }
}
