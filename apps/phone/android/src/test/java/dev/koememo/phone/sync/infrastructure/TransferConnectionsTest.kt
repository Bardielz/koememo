package dev.koememo.phone.sync.infrastructure

import java.io.Closeable
import java.io.IOException
import java.util.concurrent.Executor
import org.junit.Assert.*
import org.junit.Test

class TransferConnectionsTest {
    @Test fun pauseDetachesOnlyThisAttemptAndFinishesBothRoutesEvenIfTlsCloseFails() {
        val pending = mutableListOf<Runnable>()
        val closed = mutableListOf<String>()
        val errors = mutableListOf<Exception>()
        val attempt = TransferConnections(Executor { pending.add(it) }) { errors.add(it) }
        attempt.attach(Closeable { closed.add("wear") })
        attempt.attach(Closeable { closed.add("wifi"); throw IOException("peer left") })
        attempt.cancel()
        attempt.cancel()
        attempt.finish()
        assertTrue(closed.isEmpty())
        val next = TransferConnections(Executor { it.run() }) { fail(it.toString()) }
        next.attach(Closeable { closed.add("next") })
        pending.single().run()
        assertEquals(listOf("wifi", "wear"), closed)
        assertEquals("peer left", errors.single().message)
        next.finish()
        assertEquals(listOf("wifi", "wear", "next"), closed)
    }

    @Test fun lateUpgradeIsClosedByTheOpeningThread() {
        val attempt = TransferConnections(Executor { fail("nothing was attached") }) { fail(it.toString()) }
        attempt.cancel()
        var closed = 0
        assertThrows(IOException::class.java) { attempt.attach(Closeable { closed++ }) }
        attempt.finish()
        assertEquals(1, closed)
    }
}
