package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.HubJson
import dev.sebastiano.headroom.hub.protocol.HubResetPaths
import dev.sebastiano.headroom.hub.protocol.LiveAttempt
import dev.sebastiano.headroom.hub.protocol.LiveAttemptState
import dev.sebastiano.headroom.hub.protocol.LiveResetPool
import dev.sebastiano.headroom.hub.protocol.LiveState
import dev.sebastiano.headroom.hub.protocol.ResetRefusal
import dev.sebastiano.headroom.hub.protocol.ResetRefusalReason
import dev.sebastiano.headroom.hub.protocol.UseReset
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.RedeemOutcome
import java.net.http.HttpResponse
import java.nio.file.Path
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import org.junit.jupiter.api.io.TempDir

class ResetApiTest {
    @TempDir lateinit var temp: Path

    private val resets =
        FakeResets(Provider.Claude).apply {
            resets = mapOf("a" to Clock.System.now() + 1.days, "b" to Clock.System.now() + 9.days)
        }
    private val providers = FakeProviders().also { it.resets = resets.clients }

    @Test
    fun `only a paired device can use a reset`() = withOwner { owner ->
        val token = owner.connect()
        val waiting = owner.app.pair(owner.newLink()).token
        val paths =
            listOf(
                "PUT" to HubResetPaths.attempt("a", KEY),
                "PUT" to HubResetPaths.ask("a", KEY),
                "POST" to HubResetPaths.check("a", KEY),
                "POST" to HubResetPaths.retry("a", KEY),
                "POST" to HubResetPaths.close("a", KEY),
            )
        paths.forEach { (method, path) ->
            assertEquals(401, owner.send("wrong", method, path).statusCode(), path)
            assertEquals(403, owner.send(waiting, method, path).statusCode(), path)
        }
        paths.drop(1).forEach { (method, path) ->
            assertEquals(404, owner.send(token, method, path).statusCode(), path)
        }
    }

    @Test
    fun `a device uses a reset with the ticket from the state`() = withOwner { owner ->
        val token = owner.connect()
        Device(owner, token).addClaude()
        owner.stream(token).use { stream ->
            val before = stream.next { it.pool()?.ticket != null }
            val account = before.accounts.single()
            val use = UseReset(POOL, assertNotNull(before.pool()?.ticket))
            val path = HubResetPaths.attempt(account.id, KEY)

            assertEquals(400, owner.send(token, "PUT", path).statusCode())
            val strangeKey = HubResetPaths.attempt(account.id, "a.b")
            assertEquals(400, owner.send(token, "PUT", strangeKey, use).statusCode())

            val answer = owner.send(token, "PUT", path, use)
            assertEquals(200, answer.statusCode())
            val attempt = HubJson.decodeFromString<LiveAttempt>(answer.body())
            assertEquals(LiveAttemptState.Used, attempt.state)
            assertEquals(1, attempt.resetsLeft)
            assertEquals(answer.body(), owner.send(token, "PUT", path, use).body())
            assertEquals(listOf(KEY to "a"), resets.sent)

            val other = HubResetPaths.attempt(account.id, UUID.randomUUID().toString())
            val refused = owner.send(token, "PUT", other, use)
            assertEquals(409, refused.statusCode())
            assertEquals(
                ResetRefusal(ResetRefusalReason.OldTicket),
                HubJson.decodeFromString<ResetRefusal>(refused.body()),
            )

            val after = stream.next { it.accounts.single().attempts.isNotEmpty() }
            assertEquals(KEY, after.accounts.single().attempts.single().key)
            assertNull(after.pool()?.ticket)
            assertEquals(1, stream.next { it.pool()?.ticket != null }.pool()?.available)
        }
    }

    @Test
    fun `a device closes an attempt that is not clear`() = withOwner { owner ->
        resets.answer = { RedeemOutcome.Unconfirmed }
        val token = owner.connect()
        Device(owner, token).addClaude()
        owner.stream(token).use { stream ->
            val before = stream.next { it.pool()?.ticket != null }
            val id = before.accounts.single().id
            val use = UseReset(POOL, assertNotNull(before.pool()?.ticket))
            val sent = owner.send(token, "PUT", HubResetPaths.attempt(id, KEY), use)
            assertEquals(
                setOf("check", "close"),
                HubJson.decodeFromString<LiveAttempt>(sent.body()).can,
            )
            assertEquals(
                409,
                owner.send(token, "POST", HubResetPaths.retry(id, KEY)).statusCode(),
            )
            owner.stream(owner.connect(readOnly = true)).use { display ->
                val seen = display.next { it.accounts.single().attempts.isNotEmpty() }
                assertEquals(emptySet(), seen.accounts.single().attempts.single().can)
            }
            val closed = owner.send(token, "POST", HubResetPaths.close(id, KEY))
            assertEquals(
                LiveAttemptState.Closed,
                HubJson.decodeFromString<LiveAttempt>(closed.body()).state,
            )
        }
    }

    private fun LiveState.pool(): LiveResetPool? =
        accounts.singleOrNull()?.quota?.resets?.pools?.singleOrNull()

    private fun Owner.send(
        token: String,
        method: String,
        path: String,
        request: UseReset? = null,
    ): HttpResponse<String> {
        val body = request?.let { HubJson.encodeToString(it) } ?: "{}"
        return HubClient(hub.port).sendJson(method, path, body, "Authorization" to "Bearer $token")
    }

    private fun withOwner(test: (Owner) -> Unit) =
        withHub(temp, providers = providers.access) { hub ->
            test(Owner(hub, HubClient(hub.port).setUp(hub)))
        }

    private companion object {
        const val KEY = "11111111-2222-3333-4444-555555555555"
    }
}
