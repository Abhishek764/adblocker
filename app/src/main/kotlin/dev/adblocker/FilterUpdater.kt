package dev.adblocker

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

object FilterUpdater {
    private val running = AtomicBoolean(false)
    val isRunning: Boolean get() = running.get()

    private const val MAX_LIST_BYTES = 64L * 1024 * 1024

    /** Downloads every enabled list, then rebuilds the engine. Blocking: call off the main thread. */
    fun updateAll(ctx: Context, progress: (String) -> Unit): String {
        if (!running.compareAndSet(false, true)) return "An update is already running"
        try {
            val prefs = Prefs(ctx)
            val failed = mutableListOf<String>()
            var ok = 0
            for (list in FilterLists.ALL.filter { it.id in prefs.enabledLists }) {
                progress("Downloading ${list.name}…")
                try {
                    download(ctx, list.url, FilterLists.file(ctx, list.id))
                    ok++
                } catch (e: Exception) {
                    Log.w("FilterUpdater", "Failed ${list.url}", e)
                    failed += list.name
                }
            }
            if (ok > 0) prefs.lastUpdate = System.currentTimeMillis()
            progress("Compiling rules…")
            val count = BlockEngine.reload(ctx)
            return buildString {
                append("%,d domains blocked".format(count))
                if (failed.isNotEmpty()) append(" · failed: ").append(failed.joinToString())
            }
        } finally {
            running.set(false)
        }
    }

    private fun download(ctx: Context, url: String, dest: File) {
        dest.parentFile?.mkdirs()
        val tmp = File(dest.path + ".tmp")
        val conn = URL(url).openConnection() as HttpURLConnection
        ExtraTrust.apply(ctx, conn)
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "AdBlocker-Android/0.1")
        try {
            if (conn.responseCode !in 200..299) throw IOException("HTTP ${conn.responseCode}")
            conn.inputStream.use { input ->
                tmp.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_LIST_BYTES) throw IOException("List larger than 64 MB")
                        output.write(buf, 0, n)
                    }
                }
            }
        } catch (e: Exception) {
            tmp.delete()
            throw e
        } finally {
            conn.disconnect()
        }
        if (tmp.length() < 100) {
            tmp.delete()
            throw IOException("Downloaded list is empty")
        }
        if (!tmp.renameTo(dest)) {
            dest.delete()
            if (!tmp.renameTo(dest)) throw IOException("Could not save ${dest.name}")
        }
    }
}
