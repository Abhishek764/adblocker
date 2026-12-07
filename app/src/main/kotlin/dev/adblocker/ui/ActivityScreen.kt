package dev.adblocker.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import dev.adblocker.BlockEngine
import dev.adblocker.LogEntry
import dev.adblocker.Prefs
import dev.adblocker.QueryLog
import dev.adblocker.R
import dev.adblocker.dnsTypeName
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ActivityScreen(snap: Snapshot, actions: AppActions) {
    var query by rememberSaveable { mutableStateOf("") }
    var onlyBlocked by rememberSaveable { mutableStateOf(false) }
    var selected by remember { mutableStateOf<LogEntry?>(null) }
    val timeFormat = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
    val entries = remember(snap.logVersion, query, onlyBlocked) {
        val q = query.trim().lowercase()
        QueryLog.snapshot().filter { e ->
            (!onlyBlocked || e.isBlocked) &&
                (q.isEmpty() || e.domain.contains(q) || e.app.label.lowercase().contains(q) || (e.app.pkg?.contains(q) == true))
        }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = screenPadding(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { ScreenHeader("Activity", "Every DNS request your apps make, live. Tap one to block or allow it.") }
        item {
            GlassTextField(query, { query = it }, "Search app or domain", leadingIcon = R.drawable.ic_search)
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassChip("All", !onlyBlocked) { onlyBlocked = false }
                GlassChip("Blocked", onlyBlocked) { onlyBlocked = true }
                Spacer(Modifier.weight(1f))
                Text(
                    "Clear",
                    style = Type.secondary.copy(color = Palette.Teal, fontWeight = FontWeight.Medium),
                    modifier = Modifier.liquidClick { QueryLog.clear() }.padding(8.dp),
                )
            }
        }
        if (entries.isEmpty()) {
            item {
                GlassCard {
                    Text("Nothing here yet", style = Type.headline)
                    Text(
                        if (snap.running) "Open any app; its requests appear here." else "Turn on protection on the Home tab to see requests.",
                        style = Type.secondary,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
        items(entries.size) { i ->
            val e = entries[i]
            LogRow(e, timeFormat.format(Date(e.time))) { selected = e }
        }
    }

    selected?.let { e ->
        RuleDialog(e, onDismiss = { selected = null }, onDone = { msg ->
            selected = null
            actions.toast(msg)
        })
    }
}

@Composable
private fun LogRow(e: LogEntry, time: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().glass(RoundedCornerShape(20.dp), tint = if (e.isBlocked) Palette.Red else Color.White, strength = if (e.isBlocked) 0.9f else 0.7f)
            .liquidClick(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(10.dp).background(if (e.isBlocked) Palette.Red else Palette.Green, CircleShape),
        )
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(e.domain, style = Type.body.copy(fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${e.app.label} · ${dnsTypeName(e.type)} · $time",
                style = Type.caption.copy(fontSize = 12.sp, color = Palette.TextSecondary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Text(
            e.verdict.label,
            style = Type.caption.copy(color = if (e.isBlocked) Palette.Red else Palette.TextTertiary, fontWeight = FontWeight.SemiBold),
        )
    }
}

@Composable
private fun RuleDialog(e: LogEntry, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    val ctx = LocalContext.current
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth()
                .background(Palette.Deep.copy(alpha = 0.92f), RoundedCornerShape(30.dp))
                .glass(RoundedCornerShape(30.dp), strength = 1.2f)
                .padding(22.dp),
        ) {
            Text(e.domain, style = Type.title, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text("Requested by ${e.app.label}", style = Type.secondary, modifier = Modifier.padding(top = 6.dp))
            Text("Result: ${e.verdict.label}", style = Type.secondary)
            e.detail?.let { Text("Hidden alias of $it", style = Type.secondary) }
            Text(
                "Android caches DNS answers, so changes can take up to a minute to show.",
                style = Type.caption,
                modifier = Modifier.padding(top = 10.dp, bottom = 16.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassButton("Block", Modifier.weight(1f), accent = Palette.Red) {
                    Prefs(ctx).addRule(block = true, e.domain)
                    BlockEngine.reloadAsync(ctx)
                    onDone("Blocking ${e.domain}")
                }
                GlassButton("Allow", Modifier.weight(1f), accent = Palette.Green) {
                    Prefs(ctx).addRule(block = false, e.domain)
                    BlockEngine.reloadAsync(ctx)
                    onDone("Allowing ${e.domain}")
                }
            }
            GlassButton("Cancel", Modifier.fillMaxWidth().padding(top = 10.dp), onClick = onDismiss)
        }
    }
}
