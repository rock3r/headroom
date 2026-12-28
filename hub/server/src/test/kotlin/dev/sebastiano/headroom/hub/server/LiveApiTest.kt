package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.AccountChange
import dev.sebastiano.headroom.hub.protocol.AccountOrder
import dev.sebastiano.headroom.hub.protocol.HubJson
import dev.sebastiano.headroom.hub.protocol.HubLivePaths
import dev.sebastiano.headroom.hub.protocol.HubNoticePaths
import dev.sebastiano.headroom.hub.protocol.LiveError
import dev.sebastiano.headroom.hub.protocol.LiveHistory
import dev.sebastiano.headroom.hub.protocol.LiveNotices
import dev.sebastiano.headroom.hub.protocol.LiveSettings
import dev.sebastiano.headroom.hub.protocol.LiveState
import dev.sebastiano.headroom.hub.protocol.RefreshRequest
import dev.sebastiano.headroom.hub.protocol.SettingsChange
import dev.sebastiano.headroom.model.QuotaErrorKind
import java.io.UncheckedIOException
import java.net.http.HttpResponse
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.stream.Stream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class LiveApiTest {
    @TempDir lateinit var temp: Path

    private val providers = FakeProviders()

    @Test
    fun `only a paired device can read or change something`() = withOwner { owner ->
        val waiting = owner.app.pair(owner.newLink()).token
        val calls =
            listOf(
                "GET" to HubLivePaths.EVENTS,
                "POST" to HubLivePaths.REFRESH,
                "PUT" to HubLivePaths.ORDER,
                "PATCH" to HubLivePaths.SETTINGS,
                "PATCH" to HubLivePaths.account("a"),
                "DELETE" to HubLivePaths.account("a"),
                "GET" to HubLivePaths.history("a"),
                "GET" to HubNoticePaths.NOTICES,
            )
        calls.forEach { (method, path) ->
            assertEquals(401, owner.call("wrong", method, path), path)
            assertEquals(403, owner.call(waiting, method, path), path)
        }
    }

    @Test
    fun `a device gets the state and each change of it`() = withOwner { owner ->
        val token = owner.connect()
        owner.stream(token).use { stream ->
            val empty = stream.next { true }
            assertEquals(LiveSettings(syncMinutes = 15, keepLongHistory = true), empty.settings)
            assertTrue(empty.accounts.isEmpty())

            owner.addKey(API_KEY)
            val added = stream.next { it.accounts.singleOrNull()?.quota != null }
            val account = added.accounts.single()
            assertEquals("zai", account.provider)
            assertEquals(40.0, account.quota?.windows?.single()?.usedPercent)
            assertEquals(
                setOf("refresh", "rename", "remove", "signInAgain", "useReset", "linkZCode"),
                account.can,
            )

            val path = HubLivePaths.account(account.id)
            assertEquals(204, owner.call(token, "PATCH", path, json(AccountChange(" Work "))))
            val renamed = stream.next { it.accounts.single().nickname == "Work" }
            assertTrue(empty.number < added.number && added.number < renamed.number)

            providers.quotaError = QuotaErrorKind.Network
            val refresh = json(RefreshRequest(account.id))
            assertEquals(204, owner.call(token, "POST", HubLivePaths.REFRESH, refresh))
            val failed = stream.next { it.accounts.single().error != null }.accounts.single()
            assertEquals(LiveError.Network, failed.error)
            assertNotNull(failed.quota)

            assertEquals(204, owner.call(token, "DELETE", path))
            stream.next { it.accounts.isEmpty() }
            assertEquals(204, owner.call(token, "DELETE", path))
            assertEquals(404, owner.call(token, "PATCH", path, json(AccountChange("x"))))
            assertEquals(404, owner.call(token, "POST", HubLivePaths.REFRESH, refresh))
        }
    }

    @Test
    fun `accounts have the order that a device gives them`() = withOwner { owner ->
        val token = owner.connect()
        owner.stream(token).use { stream ->
            owner.addKey(API_KEY)
            owner.addKey("$API_KEY-2")
            // The hub cannot know if a second key is for the same account.
            owner.post("/account-sign-in/answer", "sign-in" to owner.signInId(), "same" to "other")
            val ids = stream.next { it.accounts.size == 2 }.accounts.map { it.id }.reversed()
            assertEquals(
                204,
                owner.call(token, "PUT", HubLivePaths.ORDER, json(AccountOrder(ids))),
            )
            stream.next { state -> state.accounts.map { it.id } == ids }
        }
    }

    @Test
    fun `the state has no sign-in in it`() = withOwner { owner ->
        val token = owner.connect()
        owner.addKey(API_KEY)
        owner.stream(token).use { stream ->
            stream.next { it.accounts.singleOrNull()?.quota != null }
            assertFalse(stream.seen.any { API_KEY in it || token in it })
        }
    }

    @Test
    fun `a device can read how much was used`() = withOwner { owner ->
        val token = owner.connect()
        owner.addKey(API_KEY)
        val account =
            owner.stream(token).use { stream ->
                stream.next { it.accounts.singleOrNull()?.quota != null }.accounts.single()
            }
        val path = HubLivePaths.history(account.id)
        val answer =
            HubClient(owner.hub.port)
                .get("$path?${HubLivePaths.WINDOW}=five_hour", "Authorization" to "Bearer $token")
        val history = HubJson.decodeFromString<LiveHistory>(answer.body())
        assertEquals(40.0, history.points.first().usedPercent)
        assertEquals(400, owner.call(token, "GET", path))
    }

    @Test
    fun `settings and a higher number survive a restart`() {
        var token = ""
        var last = 0L
        withOwner { owner ->
            token = owner.connect()
            val wrong = json(SettingsChange(syncMinutes = 7))
            assertEquals(400, owner.call(token, "PATCH", HubLivePaths.SETTINGS, wrong))
            val odd = json(SettingsChange(useResetsMinutes = 1))
            assertEquals(400, owner.call(token, "PATCH", HubLivePaths.SETTINGS, odd))
            val hourly = json(SettingsChange(syncMinutes = 60, useResetsMinutes = 30))
            assertEquals(204, owner.call(token, "PATCH", HubLivePaths.SETTINGS, hourly))
            owner.stream(token).use { stream ->
                last = stream.next { it.settings.syncMinutes == 60 }.number
            }
        }
        withHub(temp, providers = providers.access) { hub ->
            Owner(hub, "").stream(token).use { stream ->
                val state = stream.next { true }
                assertEquals(LiveSettings(60, keepLongHistory = true, 30), state.settings)
                assertTrue(state.number > last)
            }
        }
    }

    @Test
    fun `an app reads the notices after the last one that it knows`() = withOwner { owner ->
        val token = owner.connect()
        val path = HubNoticePaths.NOTICES
        assertEquals(400, owner.call(token, "GET", path))
        val answer =
            HubClient(owner.hub.port)
                .get("$path?${HubNoticePaths.AFTER}=0", "Authorization" to "Bearer $token")
        assertEquals(200, answer.statusCode())
        assertEquals(LiveNotices(emptyList()), HubJson.decodeFromString(answer.body()))
    }

    @Test
    fun `the stream of a removed device ends at once and others go on`() = withOwner { owner ->
        val removed = owner.connect()
        val other = owner.connect()
        owner.stream(removed).use { first ->
            owner.stream(other).use { second ->
                first.next { true }
                second.next { true }
                assertEquals(204, owner.app.leave(removed))
                first.awaitEnd()
                owner.addKey(API_KEY)
                second.next { it.accounts.isNotEmpty() }
            }
        }
    }

    @Test
    fun `a hub that stops ends its streams`() {
        var stream: Events? = null
        withOwner { owner ->
            stream = owner.stream(owner.connect()).also { it.next { true } }
        }
        assertNotNull(stream).awaitEnd()
    }

    private inline fun <reified T> json(value: T) = HubJson.encodeToString(value)

    private fun Owner.call(token: String, method: String, path: String, json: String = "{}"): Int =
        HubClient(hub.port)
            .sendJson(method, path, json, "Authorization" to "Bearer $token")
            .statusCode()

    private fun withOwner(test: (Owner) -> Unit) =
        withHub(temp, providers = providers.access) { hub ->
            test(Owner(hub, HubClient(hub.port).setUp(hub)))
        }
}

/** Signs in to Z.AI, which needs only a key. */
internal fun Owner.addKey(key: String) {
    post("/add-account", "provider" to "zai")
    val answer = post("/account-sign-in", "sign-in" to signInId(), "proof" to key)
    assertEquals(303, answer.statusCode())
}

internal fun Owner.signInId(): String {
    val page = get("/account-sign-in").body()
    return Regex("""name="sign-in" value="(.*?)"""").find(page)!!.groupValues[1]
}

internal fun Owner.stream(token: String) =
    Events(HubClient(hub.port).lines(HubLivePaths.EVENTS, "Authorization" to "Bearer $token"))

/** Reads a stream in its own thread. */
internal class Events(answer: HttpResponse<Stream<String>>) : AutoCloseable {
    private val lines = answer.body()
    private val states = LinkedBlockingQueue<LiveState>()
    val seen = CopyOnWriteArrayList<String>()

    private val end = CompletableFuture<Unit>()

    init {
        assertEquals(200, answer.statusCode())
        assertEquals("text/event-stream", answer.headers().firstValue("Content-Type").get())
        Thread.ofVirtual().start {
            try {
                lines.forEach { line ->
                    seen += line
                    if (line.startsWith("data: ")) {
                        states += HubJson.decodeFromString<LiveState>(line.removePrefix("data: "))
                    }
                }
            } catch (_: UncheckedIOException) {
                // The hub has closed the connection.
            } finally {
                end.complete(Unit)
            }
        }
    }

    /** Waits for a state that [fits]. */
    fun next(fits: (LiveState) -> Boolean): LiveState {
        while (true) {
            val state = assertNotNull(states.poll(10, TimeUnit.SECONDS), "No such state came")
            if (fits(state)) return state
        }
    }

    fun awaitEnd() {
        end.get(5, TimeUnit.SECONDS)
    }

    override fun close() = lines.close()
}
