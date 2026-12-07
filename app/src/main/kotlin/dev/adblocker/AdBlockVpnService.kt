package dev.adblocker

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import android.util.Log
import dev.adblocker.core.Dns
import dev.adblocker.core.DnsQuestion
import dev.adblocker.core.IpPacket
import dev.adblocker.core.UdpPacket
import java.io.FileDescriptor
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Local "DNS-only" VPN. Only the fake DNS server address (and, optionally, a few
 * well-known public DNS IPs) is routed into the tunnel, so normal traffic never
 * passes through this app: no speed or battery cost.
 *
 * Every DNS query is checked against [BlockEngine]. Blocked names get 0.0.0.0,
 * everything else is forwarded to the upstream resolver over a protected socket.
 */
class AdBlockVpnService : VpnService() {

    /** One established tunnel: its fd, reader thread and worker pool. Replaced on reload. */
    private class Tunnel(val pfd: ParcelFileDescriptor, val pool: ExecutorService) {
        val active = AtomicBoolean(true)
        var reader: Thread? = null

        /** Self-pipe: writing one byte wakes the reader so it can exit without idle polling. */
        val wake: Array<FileDescriptor> = Os.pipe()

        fun signalStop() {
            active.set(false)
            try {
                Os.write(wake[1], byteArrayOf(1), 0, 1)
            } catch (_: Exception) {
            }
        }

        fun closeFds() {
            for (fd in wake) {
                try {
                    Os.close(fd)
                } catch (_: Exception) {
                }
            }
            try {
                pfd.close()
            } catch (_: Exception) {
            }
        }
    }

    @Volatile
    private var tunnel: Tunnel? = null
    private val writeLock = Any()
    private var ticker: ScheduledExecutorService? = null

    @Volatile
    private var upstream: InetAddress? = null
    private val fallback: InetAddress by lazy { InetAddress.getByName(Prefs.FALLBACK_UPSTREAM) }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                Prefs(this).wasRunning = false
                shutdown()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_RELOAD -> {
                if (tunnel != null) {
                    closeTunnel()
                    if (!openTunnel()) shutdown()
                } else if (!isRunning) {
                    stopSelf()
                }
                return START_STICKY
            }
            else -> {
                // ACTION_START, an always-on VPN start (action "android.net.VpnService"), or a sticky restart.
                startForegroundCompat()
                if (tunnel == null && !openTunnel()) {
                    shutdown()
                    stopSelf()
                    return START_NOT_STICKY
                }
                Prefs(this).wasRunning = true
                startTicker()
                return START_STICKY
            }
        }
    }

    override fun onRevoke() {
        // Another VPN took over, or the user revoked permission in Settings.
        Prefs(this).wasRunning = false
        shutdown()
        stopSelf()
        super.onRevoke()
    }

    override fun onDestroy() {
        shutdown()
        super.onDestroy()
    }

    // ---- tunnel lifecycle ----

    private fun openTunnel(): Boolean {
        BlockEngine.ensureLoaded(this)
        val prefs = Prefs(this)
        val builder = Builder()
            .setSession(getString(R.string.app_name))
            .addAddress(VPN_ADDRESS, 32)
            .addDnsServer(VPN_DNS)
            .addRoute(VPN_DNS, 32)
            .setMtu(MTU)
            .setConfigureIntent(
                PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), IMMUTABLE),
            )
        if (prefs.blockDnsBypass) BYPASS_DNS_IPS.forEach { builder.addRoute(it, 32) }
        // Our own traffic (list downloads, upstream DNS) and apps the user excluded never enter the tunnel.
        (prefs.excludedApps + packageName).forEach { pkg ->
            try {
                builder.addDisallowedApplication(pkg)
            } catch (_: PackageManager.NameNotFoundException) {
                // app was uninstalled
            }
        }
        if (Build.VERSION.SDK_INT >= 29) builder.setMetered(false)

        val pfd = try {
            builder.establish()
        } catch (e: Exception) {
            Log.e(TAG, "establish() failed", e)
            null
        } ?: return false

        val t = Tunnel(pfd, Executors.newFixedThreadPool(16))
        val upstreamText = prefs.upstreamDns
        t.reader = Thread({
            upstream = try {
                InetAddress.getByName(upstreamText)
            } catch (e: Exception) {
                Log.w(TAG, "Bad upstream $upstreamText, using fallback", e)
                null
            }
            runLoop(t)
        }, "dns-tun").also { it.start() }
        tunnel = t
        isRunning = true
        Log.i(TAG, "Tunnel up (${prefs.excludedApps.size} apps excluded)")
        return true
    }

    private fun closeTunnel() {
        val t = tunnel ?: return
        tunnel = null
        t.signalStop()
        t.pool.shutdownNow()
        // The reader exits as soon as the wake pipe fires; close fds only after that,
        // so a new tunnel can't receive a reused fd number while the old loop still runs.
        try {
            t.reader?.join(1000)
        } catch (_: InterruptedException) {
        }
        t.closeFds()
    }

    private fun shutdown() {
        closeTunnel()
        isRunning = false
        ticker?.shutdownNow()
        ticker = null
        saveStats()
        if (Build.VERSION.SDK_INT >= 24) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    // ---- packet loop ----

    private fun runLoop(t: Tunnel) {
        val fd = t.pfd.fileDescriptor
        val buf = ByteArray(MTU)
        val pollFd = StructPollfd().apply {
            this.fd = fd
            events = OsConstants.POLLIN.toShort()
        }
        val wakeFd = StructPollfd().apply {
            this.fd = t.wake[0]
            events = OsConstants.POLLIN.toShort()
        }
        val fds = arrayOf(pollFd, wakeFd)
        while (t.active.get()) {
            try {
                // Blocks until a packet arrives or closeTunnel() writes to the wake pipe.
                if (Os.poll(fds, -1) <= 0) continue
                if (!t.active.get() || wakeFd.revents.toInt() != 0) break
                val revents = pollFd.revents.toInt()
                if ((revents and (OsConstants.POLLERR or OsConstants.POLLHUP or OsConstants.POLLNVAL)) != 0) break
                if ((revents and OsConstants.POLLIN) == 0) continue
                val n = Os.read(fd, buf, 0, buf.size)
                if (n > 0) handlePacket(t, buf.copyOf(n))
            } catch (e: ErrnoException) {
                if (e.errno == OsConstants.EAGAIN || e.errno == OsConstants.EINTR) continue
                if (t.active.get()) Log.e(TAG, "TUN read failed", e)
                break
            } catch (e: Exception) {
                if (t.active.get()) Log.e(TAG, "TUN loop error", e)
            }
        }
    }

    private fun handlePacket(t: Tunnel, pkt: ByteArray) {
        // Non-UDP packets are TCP to a DNS IP (DoH/DoT/DNS-over-TCP bypass attempts): dropped.
        val udp = IpPacket.parseUdp(pkt, pkt.size) ?: return
        if (udp.dstPort != 53) return
        val q = Dns.parseQuestion(udp.payload) ?: return
        try {
            t.pool.execute { resolve(t, udp, q) }
        } catch (_: RejectedExecutionException) {
            // tunnel is closing
        }
    }

    private fun resolve(t: Tunnel, udp: UdpPacket, q: DnsQuestion) {
        val app = AppNames.lookup(this, ownerUid(udp))
        val engine = BlockEngine.matcher

        if (engine.isBlocked(q.name)) {
            reply(t, udp, Dns.blockedResponse(udp.payload, q))
            QueryLog.add(LogEntry(System.currentTimeMillis(), q.name, q.type, app, Verdict.BLOCKED))
            return
        }

        val target = if (udp.dstIp.contentEquals(VPN_DNS_BYTES)) upstream ?: fallback
        else InetAddress.getByAddress(udp.dstIp) // app hard-coded a public DNS server: still filtered
        val response = forward(udp.payload, q.id, target)
            ?: if (target != fallback) forward(udp.payload, q.id, fallback) else null
        if (response == null) {
            QueryLog.add(LogEntry(System.currentTimeMillis(), q.name, q.type, app, Verdict.FAILED))
            return // no reply: the client times out and retries
        }

        // CNAME cloaking: an allowed name that is an alias of a blocked one.
        val cname = Dns.answerNames(response).firstOrNull { it != q.name && engine.isBlocked(it) }
        if (cname != null) {
            reply(t, udp, Dns.blockedResponse(udp.payload, q))
            QueryLog.add(LogEntry(System.currentTimeMillis(), q.name, q.type, app, Verdict.CNAME_BLOCKED, cname))
        } else {
            reply(t, udp, response)
            QueryLog.add(LogEntry(System.currentTimeMillis(), q.name, q.type, app, Verdict.ALLOWED))
        }
    }

    private fun forward(query: ByteArray, id: Int, server: InetAddress): ByteArray? = try {
        DatagramSocket().use { socket ->
            protect(socket)
            socket.soTimeout = UPSTREAM_TIMEOUT_MS
            socket.send(DatagramPacket(query, query.size, server, 53))
            val buf = ByteArray(MTU)
            val deadline = System.currentTimeMillis() + UPSTREAM_TIMEOUT_MS
            var result: ByteArray? = null
            while (result == null && System.currentTimeMillis() < deadline) {
                val p = DatagramPacket(buf, buf.size)
                socket.receive(p)
                val replyId = ((buf[0].toInt() and 0xFF) shl 8) or (buf[1].toInt() and 0xFF)
                // Ignore stray packets that aren't the answer to this query.
                if (p.length >= 12 && p.address == server && replyId == id) result = buf.copyOf(p.length)
            }
            result
        }
    } catch (e: Exception) {
        null
    }

    private fun reply(t: Tunnel, query: UdpPacket, dnsPayload: ByteArray) {
        if (!t.active.get() || 28 + dnsPayload.size > MTU) return
        val packet = IpPacket.buildUdp(query.dstIp, query.srcIp, query.dstPort, query.srcPort, dnsPayload)
        synchronized(writeLock) {
            try {
                Os.write(t.pfd.fileDescriptor, packet, 0, packet.size)
            } catch (e: Exception) {
                if (t.active.get()) Log.w(TAG, "TUN write failed", e)
            }
        }
    }

    /** Which app sent this query (Android 10+; only works for the active VPN app). */
    private fun ownerUid(udp: UdpPacket): Int {
        if (Build.VERSION.SDK_INT < 29) return -1
        return try {
            (getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).getConnectionOwnerUid(
                OsConstants.IPPROTO_UDP,
                InetSocketAddress(InetAddress.getByAddress(udp.srcIp), udp.srcPort),
                InetSocketAddress(InetAddress.getByAddress(udp.dstIp), udp.dstPort),
            )
        } catch (e: Exception) {
            -1
        }
    }

    // ---- stats & notification ----

    private fun startTicker() {
        if (ticker != null) return
        ticker = Executors.newSingleThreadScheduledExecutor().also {
            it.scheduleWithFixedDelay({
                saveStats()
                updateNotification()
            }, 30, 30, TimeUnit.SECONDS)
        }
    }

    private fun saveStats() {
        val delta = QueryLog.unsavedBlocked.getAndSet(0)
        if (delta > 0) {
            val prefs = Prefs(this)
            prefs.lifetimeBlocked = prefs.lifetimeBlocked + delta
        }
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), IMMUTABLE)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, AdBlockVpnService::class.java).setAction(ACTION_STOP), IMMUTABLE,
        )
        val blocked = QueryLog.blocked.get()
        val text = if (blocked > 0) getString(R.string.notif_text_count, blocked) else getString(R.string.notif_text)
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this).setPriority(Notification.PRIORITY_LOW)
        }
        val stopAction = if (Build.VERSION.SDK_INT >= 23) {
            Notification.Action.Builder(null as Icon?, getString(R.string.stop), stop).build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Action.Builder(0, getString(R.string.stop), stop).build()
        }
        return builder
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(stopAction)
            .build()
    }

    private fun notifications() = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun updateNotification() {
        if (!isRunning) return
        notifications().notify(NOTIF_ID, buildNotification())
    }

    private fun startForegroundCompat() {
        if (Build.VERSION.SDK_INT >= 26) {
            notifications().createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW),
            )
        }
        val n = buildNotification()
        if (Build.VERSION.SDK_INT >= 34) {
            // systemExempted is the type meant for VPN apps; fall back if this device refuses it.
            try {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
            } catch (e: Exception) {
                Log.w(TAG, "systemExempted refused, using specialUse", e)
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            }
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    companion object {
        private const val TAG = "AdBlockVpn"
        const val ACTION_START = "dev.adblocker.START"
        const val ACTION_STOP = "dev.adblocker.STOP"
        const val ACTION_RELOAD = "dev.adblocker.RELOAD"

        private const val CHANNEL = "vpn"
        private const val NOTIF_ID = 1
        private const val MTU = 4096
        private const val UPSTREAM_TIMEOUT_MS = 4000

        private const val VPN_ADDRESS = "10.111.222.1"
        private const val VPN_DNS = "10.111.222.2"
        private val VPN_DNS_BYTES = byteArrayOf(10, 111, 222.toByte(), 2)

        /**
         * Public resolvers apps sometimes hard-code. Plain DNS (UDP 53) to these is
         * filtered like any other query; DoH/DoT (TCP) to them is dropped so the app
         * falls back to the system resolver.
         */
        private val BYPASS_DNS_IPS = listOf(
            "8.8.8.8", "8.8.4.4", // Google
            "1.1.1.1", "1.0.0.1", // Cloudflare
            "9.9.9.9", "149.112.112.112", // Quad9
            "208.67.222.222", "208.67.220.220", // OpenDNS
            "94.140.14.14", "94.140.15.15", // AdGuard
            "185.228.168.9", "185.228.169.9", // CleanBrowsing
        )

        @Volatile
        var isRunning = false
            private set

        /** FLAG_IMMUTABLE exists from Android 6; older versions ignore unknown flags but lint doesn't. */
        private val IMMUTABLE = if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0

        fun start(ctx: Context) {
            val intent = Intent(ctx, AdBlockVpnService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(intent) else ctx.startService(intent)
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, AdBlockVpnService::class.java).setAction(ACTION_STOP))
        }

        /** Re-creates the tunnel so changed settings (excluded apps, DNS bypass, upstream) apply. */
        fun reload(ctx: Context) {
            if (isRunning) ctx.startService(Intent(ctx, AdBlockVpnService::class.java).setAction(ACTION_RELOAD))
        }
    }
}
