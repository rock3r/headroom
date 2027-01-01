package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.HubJson
import dev.sebastiano.headroom.hub.protocol.HubProtocol
import dev.sebastiano.headroom.hub.protocol.HubUpdate
import dev.sebastiano.headroom.hub.protocol.HubUpdateState
import java.io.IOException
import java.io.InputStream
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.io.TempDir

class HubUpdatesTest {
    @TempDir lateinit var temp: Path

    private val releases = FakeReleases()
    private val told = AtomicInteger()
    private val updater = Updater(releases) { told.incrementAndGet() }
    private val offered
        get() = temp.resolve("offered")

    @Test
    fun `offers only a release with a higher build`() = withUpdates { updates ->
        releases.release("1.7.1", build = 9)
        updates.look()
        assertNull(updates.status.value.newer)
        releases.release("1.8.0", build = 10)
        updates.look()
        assertEquals(HubVersion("1.8.0", 10), updates.status.value.newer)
        assertEquals(HubUpdateState.Idle, updates.status.value.step)
        assertFalse(offered.exists(), "It must not download without the owner")
    }

    @Test
    fun `does not believe every text`() = withUpdates { updates ->
        val good = releases.files.getValue("release.txt")
        val wrong =
            listOf(
                "",
                good.replace("release 1", "release 2"),
                good.replace("1.8.0", "<b>1.8.0</b>"),
                good.replace("build=10", "build=ten"),
                good + "x".repeat(16 * 1024),
            )
        wrong.forEach {
            releases.files["release.txt"] = it
            updates.look()
            assertNull(updates.status.value.newer, it.take(60))
            assertTrue(updates.status.value.couldNotLook)
        }
    }

    @Test
    fun `gives the launcher all files at once`() = withUpdates { updates ->
        releases.gate = CountDownLatch(1)
        assertTrue(updates.begin())
        assertFalse(updates.begin(), "Only one update can run")
        assertEquals(HubUpdateState.Downloading, updates.status.value.step)
        assertFalse(offered.exists())
        releases.gate.countDown()
        updates.await(HubUpdateState.Waiting)
        awaitTold()
        assertEquals(releases.files.keys, offered.listDirectoryEntries().map { it.name }.toSet())
        releases.files.forEach { (name, text) ->
            assertEquals(text, offered.resolve(name).readText())
        }
        assertFalse(updates.begin())
    }

    @Test
    fun `a failed download tells the launcher nothing and can be repeated`() =
        withUpdates { updates ->
            val archive = releases.files.getValue("server.zip")
            for (broken in listOf(null, "$archive and more")) {
                if (broken == null) releases.files -= "server.zip"
                else releases.files["server.zip"] = broken
                updates.begin()
                updates.await(HubUpdateState.Failed)
                assertContains(updates.status.value.message!!, "could not download")
                assertEquals(emptyList(), temp.listDirectoryEntries(), "Nothing may stay")
            }
            assertEquals(0, told.get())
            releases.files["server.zip"] = archive
            updates.begin()
            updates.await(HubUpdateState.Waiting)
            assertNull(updates.status.value.message)
        }

    @Test
    fun `says that the disk is too small before it downloads the archive`() =
        withUpdates { updates ->
            releases.release("1.8.0", build = 10, size = Long.MAX_VALUE / 8)
            updates.begin()
            updates.await(HubUpdateState.Failed)
            assertContains(updates.status.value.message!!, "free space")
            assertFalse("server.zip" in releases.opened)
        }

    @Test
    fun `an update without a newer release ends quietly`() = withUpdates { updates ->
        releases.release("1.7.0", build = 9)
        updates.begin()
        updates.await(HubUpdateState.Idle)
        assertEquals(0, told.get())
    }

    @Test
    fun `shows why the launcher refuses a release`() = withUpdates { updates ->
        updates.begin()
        updates.await(HubUpdateState.Waiting)
        updates.refused("The signature is wrong.")
        assertEquals(HubUpdateState.Failed, updates.status.value.step)
        assertContains(updates.status.value.message!!, "The signature is wrong.")
        assertFalse(offered.exists())
    }

    @Test
    fun `knows after a restart if the last update worked`() {
        fun leaveOffer() =
            offered
                .createDirectories()
                .resolve("release.txt")
                .writeText(
                    releases.files.getValue("release.txt"),
                )
        leaveOffer()
        withUpdates(build = 9) { updates ->
            updates.start()
            val status = updates.status.value
            assertEquals(HubUpdateState.Failed, status.step)
            assertContains(status.message!!, "Version 1.8.0 did not work here")
            assertFalse(offered.exists())
        }
        leaveOffer()
        withUpdates(build = 10) { updates ->
            updates.start()
            assertEquals(UpdateStatus(), updates.status.value)
            assertFalse(offered.exists())
        }
    }

    @Test
    fun `another release takes the place of one that failed`() = withUpdates { updates ->
        updates.begin()
        updates.await(HubUpdateState.Waiting)
        updates.refused("It is broken.")
        updates.look()
        assertEquals(HubUpdateState.Failed, updates.status.value.step)
        releases.release("1.8.1", build = 11)
        updates.look()
        assertEquals(HubUpdate(HubUpdateState.Idle, "1.8.1"), updates.status.value.forApps)
    }

    @Test
    fun `a paired device can update the hub`() =
        withOwner(updater) { owner ->
            val token = owner.connect()
            val waiting = owner.app.pair(owner.newLink()).token
            for (method in listOf("GET", "POST")) {
                assertEquals(401, owner.call("wrong", method).statusCode())
                assertEquals(403, owner.call(waiting, method).statusCode())
            }
            assertTrue(owner.hello().contains("\"canUpdate\":true"))
            assertEquals(HubUpdateState.Idle, owner.update(token).state)
            assertEquals(202, owner.call(token, "POST").statusCode())
            runBlocking { owner.hub.updates.await(HubUpdateState.Waiting) }
            assertEquals(HubUpdate(HubUpdateState.Waiting, "1.8.0"), owner.update(token))
            assertEquals(409, owner.call(token, "POST").statusCode())
            assertEquals(1, awaitTold())
        }

    @Test
    fun `a hub without the launcher does not offer updates`() =
        withOwner(null) { owner ->
            val token = owner.connect()
            assertTrue(owner.hello().contains("\"canUpdate\":false"))
            assertEquals(HubUpdate(HubUpdateState.Idle), owner.update(token))
            assertEquals(403, owner.call(token, "POST").statusCode())
            assertEquals(404, owner.get("/version").statusCode())
            assertFalse("/version" in owner.get("/about").body())
        }

    @Test
    fun `the owner updates the hub on its page`() =
        withOwner(updater) { owner ->
            assertContains(owner.get("/about").body(), "href=\"/version\"")
            assertFalse("/version" in owner.get("/").body())
            assertContains(owner.get("/version").body(), "has not checked")
            val before = owner.get("/version/state").body()

            assertEquals(
                "/version",
                owner.post("/version/look").headers().firstValue("Location").get(),
            )
            assertContains(owner.get("/").body(), "Version 1.8.0 of the hub is ready.")
            assertContains(owner.get("/version").body(), "Update now")
            assertTrue(before != owner.get("/version/state").body())

            owner.post("/version")
            runBlocking { owner.hub.updates.await(HubUpdateState.Waiting) }
            val page = owner.get("/version").body()
            assertContains(page, "The hub checks version 1.8.0.")
            assertFalse("Update now" in page)

            owner.hub.updates.refused("<i>No</i>")
            assertContains(owner.get("/version").body(), "&lt;i&gt;No&lt;/i&gt;")
            assertContains(owner.get("/").body(), "The last update of the hub did not work.")
        }

    @Test
    fun `an open page notices each look, also without a newer release`() =
        withOwner(updater) { owner ->
            releases.release("1.7.0", build = 9)
            val states = mutableListOf(owner.get("/version/state").body())
            repeat(2) {
                runBlocking { owner.hub.updates.look() }
                states += owner.get("/version/state").body()
                assertContains(owner.get("/version").body(), "data-state=\"${states.last()}\"")
            }
            assertEquals(3, states.distinct().size, "$states")
        }

    @Test
    fun `nobody without a session can use the page`() =
        withOwner(updater) { owner ->
            val stranger = HubClient(owner.hub.port)
            listOf("/version", "/version/state").forEach {
                assertEquals("/", stranger.get(it).headers().firstValue("Location").get())
            }
            listOf("/version", "/version/look").forEach { stranger.post(it, emptyMap()) }
            assertEquals(emptyList(), releases.opened)
        }

    private fun Owner.call(token: String, method: String) =
        HubClient(hub.port)
            .sendJson(method, HubProtocol.UPDATE_PATH, "", "Authorization" to "Bearer $token")

    private fun Owner.update(token: String) =
        HubJson.decodeFromString<HubUpdate>(call(token, "GET").body())

    private fun Owner.hello() = get(HubProtocol.HELLO_PATH).body()

    /** This hub has the build number of the project, so the release on offer must be above it. */
    private fun withOwner(updater: Updater?, test: (Owner) -> Unit) {
        releases.release("1.8.0", build = readHubVersion().build + 1)
        withHub(temp, updater = updater) { hub -> test(Owner(hub, HubClient(hub.port).setUp(hub))) }
    }

    private fun withUpdates(build: Int = 9, test: suspend (HubUpdates) -> Unit) = runBlocking {
        val updates = HubUpdates(HubVersion("1.7.0", build), temp, updater, Clock.System)
        try {
            test(updates)
        } finally {
            releases.gate.countDown()
            updates.stop()
        }
    }

    private suspend fun HubUpdates.await(step: HubUpdateState) =
        withTimeout(10.seconds) { status.first { it.step == step } }

    /** The launcher hears of the release just after the status changes. */
    private fun awaitTold(): Int {
        val end = System.nanoTime() + 5_000_000_000
        while (told.get() == 0 && System.nanoTime() < end) Thread.sleep(5)
        return told.get()
    }
}

/** The files of one release, without real keys. */
internal class FakeReleases(build: Int = 10) : ReleaseSource {
    val files = mutableMapOf<String, String>()
    val opened = mutableListOf<String>()
    @Volatile var gate = CountDownLatch(0)

    init {
        listOf("release.txt.sig", "keys.txt", "keys.txt.sig").forEach {
            files[it] = "content of $it"
        }
        release("1.8.0", build)
    }

    fun release(version: String, build: Int, size: Long = ARCHIVE.length.toLong()) {
        files["server.zip"] = ARCHIVE
        files["release.txt"] =
            listOf(
                    "headroom-hub-release 1",
                    "version=$version",
                    "build=$build",
                    "launcher=1",
                    "size=$size",
                    "sha256=${"ab".repeat(32)}",
                )
                .joinToString("\n", postfix = "\n")
    }

    override fun open(name: String): InputStream {
        gate.await()
        opened += name
        return files[name]?.byteInputStream() ?: throw IOException("There is no $name.")
    }

    private companion object {
        const val ARCHIVE = "a server"
    }
}
