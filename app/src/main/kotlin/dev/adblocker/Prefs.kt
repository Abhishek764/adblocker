package dev.adblocker

import android.content.Context

class Prefs(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var enabledLists: Set<String>
        get() = sp.getStringSet("lists", null)?.toSet()
            ?: FilterLists.ALL.filter { it.defaultOn }.map { it.id }.toSet()
        set(v) = sp.edit().putStringSet("lists", v).apply()

    /** One rule per line: plain domain, hosts line or ||domain^. */
    var customBlock: String
        get() = sp.getString("custom_block", "") ?: ""
        set(v) = sp.edit().putString("custom_block", v).apply()

    /** One domain per line; never blocked. */
    var customAllow: String
        get() = sp.getString("custom_allow", "") ?: ""
        set(v) = sp.edit().putString("custom_allow", v).apply()

    var upstreamDns: String
        get() = sp.getString("upstream", DEFAULT_UPSTREAM) ?: DEFAULT_UPSTREAM
        set(v) = sp.edit().putString("upstream", v).apply()

    /** Route well-known public DNS IPs into the tunnel so apps can't skip the filter. */
    var blockDnsBypass: Boolean
        get() = sp.getBoolean("block_bypass", true)
        set(v) = sp.edit().putBoolean("block_bypass", v).apply()

    /** Packages whose traffic skips the tunnel entirely. */
    var excludedApps: Set<String>
        get() = sp.getStringSet("excluded_apps", emptySet())?.toSet() ?: emptySet()
        set(v) = sp.edit().putStringSet("excluded_apps", v).apply()

    /** Start again after reboot / app update if protection was on. */
    var autoStart: Boolean
        get() = sp.getBoolean("auto_start", true)
        set(v) = sp.edit().putBoolean("auto_start", v).apply()

    /** True while the user wants protection on (survives process death and reboots). */
    var wasRunning: Boolean
        get() = sp.getBoolean("was_running", false)
        set(v) = sp.edit().putBoolean("was_running", v).apply()

    var lifetimeBlocked: Long
        get() = sp.getLong("lifetime_blocked", 0L)
        set(v) = sp.edit().putLong("lifetime_blocked", v).apply()

    var lastUpdate: Long
        get() = sp.getLong("last_update", 0L)
        set(v) = sp.edit().putLong("last_update", v).apply()

    /** Adds a domain to the block or allow rules and removes it from the other one. */
    fun addRule(block: Boolean, domain: String) {
        val d = domain.trim().lowercase()
        fun without(text: String) = text.lines().filter { it.trim().lowercase() != d && it.isNotBlank() }
        if (block) {
            customAllow = without(customAllow).joinToString("\n")
            customBlock = (without(customBlock) + d).joinToString("\n")
        } else {
            customBlock = without(customBlock).joinToString("\n")
            customAllow = (without(customAllow) + d).joinToString("\n")
        }
    }

    companion object {
        const val DEFAULT_UPSTREAM = "1.1.1.1"
        const val FALLBACK_UPSTREAM = "9.9.9.9"
    }
}
