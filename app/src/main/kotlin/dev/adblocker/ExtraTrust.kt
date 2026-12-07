package dev.adblocker

import android.content.Context
import android.os.Build
import java.net.HttpURLConnection
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Android 5-6 don't ship Let's Encrypt's roots (ISRG Root X1/X2), which every filter-list host uses.
 * There, HTTPS connections trust the system CAs *plus* those two bundled roots. Chain and hostname
 * checks are unchanged, so this is exactly what a newer phone does. Android 7+ get the same
 * through res/xml/network_security_config.xml instead.
 */
object ExtraTrust {
    @Volatile
    private var factory: SSLSocketFactory? = null

    fun apply(ctx: Context, conn: HttpURLConnection) {
        if (Build.VERSION.SDK_INT >= 24 || conn !is HttpsURLConnection) return
        conn.sslSocketFactory = factory ?: synchronized(this) { factory ?: build(ctx).also { factory = it } }
    }

    private fun build(ctx: Context): SSLSocketFactory {
        val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }

        val systemTmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        systemTmf.init(null as KeyStore?)
        val system = systemTmf.trustManagers.filterIsInstance<X509TrustManager>().first()
        system.acceptedIssuers.forEachIndexed { i, cert -> store.setCertificateEntry("system-$i", cert) }

        val cf = CertificateFactory.getInstance("X.509")
        for ((name, res) in listOf("isrg-x1" to R.raw.isrg_root_x1, "isrg-x2" to R.raw.isrg_root_x2)) {
            ctx.resources.openRawResource(res).use { store.setCertificateEntry(name, cf.generateCertificate(it) as X509Certificate) }
        }

        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        tmf.init(store)
        return SSLContext.getInstance("TLS").apply { init(null, tmf.trustManagers, null) }.socketFactory
    }
}
