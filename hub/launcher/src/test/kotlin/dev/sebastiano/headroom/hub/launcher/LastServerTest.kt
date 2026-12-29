package dev.sebastiano.headroom.hub.launcher

import java.nio.channels.FileChannel
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import org.junit.jupiter.api.io.TempDir

class LastServerTest {
    @TempDir lateinit var data: Path

    @Test
    fun `waits until the last server lets go of the data`() {
        val server = server()
        var hasEnded = false
        val ending = thread {
            Thread.sleep(300)
            hasEnded = true
            server.close()
        }
        awaitLastServer(data, 1.minutes)
        assertTrue(hasEnded)
        ending.join()
        // The next server can have the lock.
        server().close()
    }

    @Test
    fun `does not wait for ever`() {
        server().use {
            assertFailsWith<LauncherException> { awaitLastServer(data, 200.milliseconds) }
        }
    }

    private fun server(): FileChannel =
        FileChannel.open(data.resolve("hub.lock"), CREATE, WRITE).also {
            checkNotNull(it.tryLock())
        }
}
