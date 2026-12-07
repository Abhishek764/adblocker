package dev.adblocker

import android.content.Context
import android.util.Log
import dev.adblocker.core.DomainMatcher
import dev.adblocker.core.ListParser
import kotlin.concurrent.thread

/** Holds the active [DomainMatcher]; rebuilt from the downloaded lists and the user's rules. */
object BlockEngine {
    @Volatile
    var matcher: DomainMatcher = DomainMatcher.EMPTY
        private set

    @Volatile
    var loading = false
        private set

    @Volatile
    private var loaded = false
    private val lock = Any()

    fun ensureLoaded(ctx: Context) {
        if (!loaded && !loading) reloadAsync(ctx)
    }

    fun reloadAsync(ctx: Context) {
        val app = ctx.applicationContext
        thread(name = "blocklist-load") { reload(app) }
    }

    /** Blocking. Returns the number of blocked domains. */
    fun reload(ctx: Context): Int = synchronized(lock) {
        loading = true
        try {
            val prefs = Prefs(ctx)
            // Parsing the big lists takes seconds; until the first full load, block with the
            // built-in and user rules right away instead of letting everything through.
            if (!loaded) matcher = baseRules(prefs).build()
            val b = baseRules(prefs)
            for (id in prefs.enabledLists) {
                val f = FilterLists.file(ctx, id)
                if (!f.exists()) continue
                try {
                    f.bufferedReader().useLines { lines -> lines.forEach { ListParser.parseLine(it, b) } }
                } catch (e: Exception) {
                    Log.w(TAG, "Could not read list $id", e)
                }
            }
            matcher = b.build()
            loaded = true
            Log.i(TAG, "Loaded ${matcher.blockedCount} block / ${matcher.allowedCount} allow rules")
            matcher.blockedCount
        } finally {
            loading = false
        }
    }

    /** Built-in ad-SDK domains plus the user's own block and allow rules. */
    private fun baseRules(prefs: Prefs): DomainMatcher.Builder {
        val b = DomainMatcher.Builder()
        BuiltinRules.AD_SDK_DOMAINS.forEach { b.block(it) }
        prefs.customBlock.lineSequence().forEach { ListParser.parseLine(it, b) }
        prefs.customAllow.lineSequence().forEach { line ->
            val d = line.trim().removePrefix("@@").removePrefix("||").substringBefore('^')
            if (d.isNotEmpty()) b.allow(d)
        }
        return b
    }

    private const val TAG = "BlockEngine"
}
