package dev.koememo.phone

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.test.platform.app.InstrumentationRegistry
import dev.koememo.phone.sync.infrastructure.TransferConnections
import io.github.bardielz.fieldsignal.peer.WifiPeer
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class WifiPauseTest {
    @Test fun pauseOnMainThreadClosesNegotiatedTlsWithoutLosingTheProcess() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val ctx = inst.targetContext
        val connectivity = ctx.getSystemService(ConnectivityManager::class.java)
        org.junit.Assume.assumeTrue("TLS route requires an active Wi-Fi network",
            connectivity.getNetworkCapabilities(connectivity.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true)
        val pool = Executors.newFixedThreadPool(2)
        val errors = java.util.concurrent.ConcurrentLinkedQueue<Exception>()
        val attempt = TransferConnections(pool) { errors.add(it) }
        try {
            ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { control ->
                val remote = pool.submit<Int> {
                    Socket(control.inetAddress, control.localPort).use { socket ->
                        socket.soTimeout = 15000
                        requireNotNull(WifiPeer.join(ctx, DataInputStream(socket.inputStream),
                            DataOutputStream(socket.outputStream), true, true)).use { it.input().read() }
                    }
                }
                val socket = attempt.attach(control.accept())
                socket.soTimeout = 15000
                attempt.attach(requireNotNull(WifiPeer.host(ctx, DataInputStream(socket.inputStream),
                    DataOutputStream(socket.outputStream), true, true)))
                inst.runOnMainSync { attempt.cancel(); attempt.cancel() }
                assertEquals(-1, remote.get(15, TimeUnit.SECONDS))
                pool.shutdown()
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS))
                assertTrue(errors.toString(), errors.isEmpty())
                assertTrue(socket.isClosed)
            }
        } finally {
            attempt.finish()
            pool.shutdownNow()
        }
    }
}
