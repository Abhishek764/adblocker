package dev.adblocker

import android.content.Context
import android.util.Log
import dev.adblocker.core.DomainMatcher
import dev.adblocker.core.ListParser
import dev.adblocker.core.MatcherCache
import java.io.File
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

    /** Fingerprint of the inputs [matcher] was built from; a reload with the same inputs is skipped. */
    private var builtFrom = 0L

    /** Blocking. Returns the number of blocked domains. */
    fun reload(ctx: Context): Int = synchronized(lock) {
        loading = true
        try {
            val prefs = Prefs(ctx)
            val key = inputsKey(ctx, prefs)
            if (loaded && key == builtFrom) return matcher.blockedCount

            val cache = File(ctx.filesDir, CACHE_FILE)
            if (!loaded) {
                // Fast path: the matcher saved last time, read in one bulk copy.
                MatcherCache.read(cache, key)?.let { cached ->
                    publish(cached, key, "cache")
                    return cached.blockedCount
                }
                // Parsing the big lists takes seconds; meanwhile block with the
                // built-in and user rules instead of letting everything through.
                matcher = baseRules(prefs).build()
            }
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
            val built = b.build()
            publish(built, key, "lists")
            try {
                MatcherCache.write(cache, key, built)
            } catch (e: Exception) {
                Log.w(TAG, "Could not save the rule cache", e)
            }
            built.blockedCount
        } finally {
            loading = false
        }
    }

    private fun publish(m: DomainMatcher, key: Long, source: String) {
        matcher = m
        builtFrom = key
        loaded = true
        Log.i(TAG, "Loaded ${m.blockedCount} block / ${m.allowedCount} allow rules from $source")
    }

    /** Everything the matcher depends on: built-in rules, each list file's size and date, the user's rules. */
    private fun inputsKey(ctx: Context, prefs: Prefs): Long {
        val sb = StringBuilder("v1")
        BuiltinRules.AD_SDK_DOMAINS.forEach { sb.append(',').append(it) }
        for (id in prefs.enabledLists.sorted()) {
            val f = FilterLists.file(ctx, id)
            sb.append('|').append(id).append(':')
            if (f.exists()) sb.append(f.length()).append('@').append(f.lastModified()) else sb.append('-')
        }
        sb.append("|b:").append(prefs.customBlock).append("|a:").append(prefs.customAllow)
        return DomainMatcher.hash(sb.toString())
    }

    private const val CACHE_FILE = "rules.bin"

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
