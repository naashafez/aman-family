package com.amanfamily.app.guard

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.amanfamily.app.AmanApp
import com.amanfamily.app.MainActivity
import com.amanfamily.app.R
import com.amanfamily.app.data.WebPolicy
import com.amanfamily.app.engine.DnsPacket
import com.amanfamily.app.engine.DomainFilter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

/**
 * Local website filter. Only traffic to a private DNS address is routed into this VPN, so the
 * rest of the device's traffic is untouched and nothing leaves the phone except normal DNS
 * lookups to the chosen resolver. Blocked names get NXDOMAIN; search engines are pinned to
 * their SafeSearch addresses when safe browsing is on.
 */
class DnsVpnService : VpnService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val filter = AtomicReference(DomainFilter(WebPolicy()))
    private var tun: ParcelFileDescriptor? = null
    private var reader: Thread? = null
    private val pool = Executors.newFixedThreadPool(4)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            shutdown()
            stopSelf()
            return START_NOT_STICKY
        }
        goForeground()
        if (tun == null) establish()
        return START_STICKY
    }

    private fun goForeground() {
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n: Notification = NotificationCompat.Builder(this, AmanApp.CH_STATUS)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(getString(R.string.vpn_notification_title))
            .setContentText(getString(R.string.vpn_notification_text))
            .setContentIntent(open)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        runCatching {
            val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
            ServiceCompat.startForeground(this, NOTIFICATION_ID, n, type)
        }
    }

    private fun establish() {
        val app = AmanApp.get(this)
        val builder = Builder()
            .setSession(getString(R.string.vpn_session))
            .addAddress(TUN_ADDRESS, 32)
            .addDnsServer(DNS_ADDRESS)
            .addRoute(DNS_ADDRESS, 32)
            .setBlocking(true)
        runCatching { builder.addDisallowedApplication(packageName) }
        if (Build.VERSION.SDK_INT >= 29) builder.setMetered(false)
        tun = runCatching { builder.establish() }.getOrNull()
        val fd = tun ?: run { stopSelf(); return }
        running = true
        scope.launch {
            app.prefs.state.collectLatest { s -> filter.set(DomainFilter(s?.policy?.web ?: WebPolicy(enabled = false))) }
        }
        reader = Thread({ loop(fd) }, "aman-dns").also { it.start() }
    }

    private fun loop(fd: ParcelFileDescriptor) {
        val input = FileInputStream(fd.fileDescriptor)
        val output = FileOutputStream(fd.fileDescriptor)
        val buf = ByteArray(32767)
        while (!Thread.currentThread().isInterrupted) {
            val n = try { input.read(buf) } catch (e: Exception) { break }
            if (n <= 0) continue
            val q = DnsPacket.parse(buf, n) ?: continue
            val f = filter.get()
            when (val v = f.check(q.name)) {
                is DomainFilter.Verdict.Block -> write(output, DnsPacket.wrap(q, DnsPacket.answer(q, null)))
                is DomainFilter.Verdict.Rewrite -> write(output, DnsPacket.wrap(q, DnsPacket.answer(q, v.ipv4)))
                DomainFilter.Verdict.Allow -> pool.execute { forward(q, f.upstream, output) }
            }
        }
    }

    private fun forward(q: DnsPacket.Query, upstream: List<String>, output: FileOutputStream) {
        for (server in upstream) {
            try {
                DatagramSocket().use { s ->
                    protect(s)
                    s.soTimeout = 4_000
                    s.send(DatagramPacket(q.dns, q.dns.size, InetAddress.getByName(server), 53))
                    val resp = ByteArray(4096)
                    val p = DatagramPacket(resp, resp.size)
                    s.receive(p)
                    write(output, DnsPacket.wrap(q, resp.copyOf(p.length)))
                }
                return
            } catch (_: Exception) {
                // try the next resolver
            }
        }
    }

    @Synchronized private fun write(out: FileOutputStream, packet: ByteArray) {
        runCatching { out.write(packet) }
    }

    private fun shutdown() {
        running = false
        reader?.interrupt()
        reader = null
        runCatching { tun?.close() }
        tun = null
        scope.coroutineContext.cancelChildren()
    }

    override fun onRevoke() {
        // The user turned the VPN off (or another VPN took over): report it and stop cleanly.
        val app = AmanApp.get(this)
        app.scope.launch { DeviceSync.get(app).report("protection_off", detail = "vpn_revoked", throttleMs = 60_000) }
        shutdown()
        stopSelf()
    }

    override fun onDestroy() {
        shutdown()
        scope.cancel()
        pool.shutdownNow()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.amanfamily.app.STOP_VPN"
        private const val TUN_ADDRESS = "10.111.222.1"
        private const val DNS_ADDRESS = "10.111.222.2"
        private const val NOTIFICATION_ID = 7
        @Volatile var running = false
            private set

        fun start(c: Context) {
            if (prepare(c) != null) return
            runCatching { ContextCompat.startForegroundService(c, Intent(c, DnsVpnService::class.java)) }
        }

        fun stop(c: Context) {
            runCatching { c.startService(Intent(c, DnsVpnService::class.java).setAction(ACTION_STOP)) }
        }
    }
}

private fun kotlin.coroutines.CoroutineContext.cancelChildren() =
    this[kotlinx.coroutines.Job]?.children?.forEach { it.cancel() }
