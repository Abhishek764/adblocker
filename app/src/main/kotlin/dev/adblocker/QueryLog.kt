package dev.adblocker

import android.content.Context
import android.os.Process
import android.util.Log
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

enum class Verdict(val label: String) {
    ALLOWED("Allowed"),
    BLOCKED("Blocked"),
    CNAME_BLOCKED("Blocked (alias)"),
    FAILED("No answer"),
}

class LogEntry(
    val time: Long,
    val domain: String,
    val type: Int,
    val app: AppRef,
    val verdict: Verdict,
    /** For CNAME_BLOCKED: the alias target that matched a rule. */
    val detail: String? = null,
) {
    val isBlocked get() = verdict == Verdict.BLOCKED || verdict == Verdict.CNAME_BLOCKED
}

/** In-memory ring buffer of recent DNS queries and counters, shared by the VPN service and the UI. */
object QueryLog {
    private const val MAX = 2000
    private const val LOGCAT_TAG = "AdBlockQuery"
    private val entries = ArrayDeque<LogEntry>(MAX)

    val total = AtomicLong()
    val blocked = AtomicLong()

    /** Blocked count not yet added to [Prefs.lifetimeBlocked]; drained by the service. */
    val unsavedBlocked = AtomicLong()

    /** Blocked queries per package name (or per label for system components). */
    val blockedByApp = ConcurrentHashMap<String, AtomicLong>()

    @Volatile
    var version = 0L
        private set

    fun add(e: LogEntry) {
        // Off by default. Enable for analysis with: adb shell setprop log.tag.AdBlockQuery DEBUG
        if (Log.isLoggable(LOGCAT_TAG, Log.DEBUG)) {
            Log.d(LOGCAT_TAG, "${e.verdict.name}\t${e.app.label}\t${e.type}\t${e.domain}\t${e.detail ?: ""}")
        }
        total.incrementAndGet()
        if (e.isBlocked) {
            blocked.incrementAndGet()
            unsavedBlocked.incrementAndGet()
            blockedByApp.getOrPut(e.app.key) { AtomicLong() }.incrementAndGet()
        }
        synchronized(entries) {
            if (entries.size == MAX) entries.removeFirst()
            entries.addLast(e)
            version++
        }
    }

    /** Newest first. */
    fun snapshot(): List<LogEntry> = synchronized(entries) { entries.reversed() }

    fun clear() {
        synchronized(entries) {
            entries.clear()
            version++
        }
        total.set(0)
        blocked.set(0)
        blockedByApp.clear()
    }
}

/** The app behind a query. [pkg] is null for system components without a package. */
data class AppRef(val label: String, val pkg: String?) {
    val key: String get() = pkg ?: label
}

/** Maps a Linux uid to an app for the log. */
object AppNames {
    private val cache = ConcurrentHashMap<Int, AppRef>()
    private val UNKNOWN = AppRef("Unknown app", null)

    fun lookup(ctx: Context, uid: Int): AppRef {
        if (uid < 0) return UNKNOWN
        return cache.getOrPut(uid) { resolve(ctx, uid) }
    }

    private fun resolve(ctx: Context, uid: Int): AppRef {
        if (uid == 0 || uid == Process.SYSTEM_UID) return AppRef("Android system", null)
        val pm = ctx.packageManager
        val pkgs = pm.getPackagesForUid(uid)
        if (pkgs.isNullOrEmpty()) {
            val label = if (uid % 100_000 < Process.FIRST_APPLICATION_UID) "System (uid $uid)" else "uid $uid"
            return AppRef(label, null)
        }
        val pkg = pkgs[0]
        val label = try {
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (e: Exception) {
            pkg
        }
        return AppRef(label, pkg)
    }
}
