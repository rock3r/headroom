package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.HubJson
import dev.sebastiano.headroom.hub.protocol.HubSignInPaths
import dev.sebastiano.headroom.hub.protocol.SignInChoice
import dev.sebastiano.headroom.hub.protocol.SignInProblem
import dev.sebastiano.headroom.hub.protocol.SignInProgress
import dev.sebastiano.headroom.hub.protocol.SignInProof
import dev.sebastiano.headroom.hub.protocol.SignInRequest
import dev.sebastiano.headroom.hub.protocol.SignInStage
import java.net.URI
import java.net.http.HttpResponse
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CompletableDeferred
import org.junit.jupiter.api.io.TempDir

class SignInApiTest {
    @TempDir lateinit var temp: Path

    private val providers = FakeProviders()
    private val clock = FakeClock()

    @Test
    fun `only a paired device can sign in for the hub`() = withOwner { owner ->
        val waiting = owner.app.pair(owner.newLink()).token
        val calls =
            listOf(
                "POST" to HubSignInPaths.SIGN_INS,
                "GET" to HubSignInPaths.signIn("a"),
                "DELETE" to HubSignInPaths.signIn("a"),
                "POST" to HubSignInPaths.proof("a"),
                "POST" to HubSignInPaths.choice("a"),
            )
        calls.forEach { (method, path) ->
            assertEquals(401, Device(owner, "wrong").send(method, path).statusCode(), path)
            assertEquals(403, Device(owner, waiting).send(method, path).statusCode(), path)
        }
    }

    @Test
    fun `the browser comes back to the device and the hub gets the account`() = withOwner { owner ->
        val device = owner.device()
        val started = device.start(SignInRequest("claude", port = 54_321))
        assertEquals(SignInStage.Browser, started.stage)
        val query =
            URI(started.url!!).query.split("&").associate {
                it.substringBefore("=") to it.substringAfter("=")
            }
        assertEquals("http://localhost:54321/callback", query["redirect_uri"])
        assertEquals(started.state, query["state"])

        val back = "http://localhost:54321/callback?code=c&state=${started.state}"
        val answer = device.prove(started, back)
        val done = answer.progress()
        assertEquals(SignInStage.Done, done.stage)
        assertTrue(done.isNew)
        assertEquals("claude-1@example.com", done.accountName)
        assertEquals(done, device.look(started))
        val sent = providers.requests.first().body.orEmpty()
        assertTrue("54321" in sent, "The exchange needs the same address as the page")
        assertFalse(ACCESS_TOKEN in answer.body() || REFRESH_TOKEN in answer.body())
        assertTrue("claude-1@example.com" in owner.get("/").body())
    }

    @Test
    fun `an answer for another sign-in is refused and the user can try again`() =
        withOwner { owner ->
            val device = owner.device()
            val started = device.start(SignInRequest("claude", port = 54_321))
            val wrong =
                device.prove(started, "http://localhost:54321/callback?code=c&state=x").progress()
            assertEquals(SignInStage.Browser, wrong.stage)
            assertEquals(SignInProblem.WrongText, wrong.problem)
            assertTrue(providers.requests.isEmpty())
            val right = device.prove(started, "c#${started.state}").progress()
            assertEquals(SignInStage.Done, right.stage)
        }

    @Test
    fun `a request that makes no sense starts nothing`() = withOwner { owner ->
        val device = owner.device()
        fun status(request: SignInRequest) =
            device.post(HubSignInPaths.SIGN_INS, HubJson.encodeToString(request)).statusCode()
        val running = device.start(SignInRequest("zai"))
        assertEquals(400, status(SignInRequest("nobody")))
        assertEquals(400, status(SignInRequest("codex", port = 80)))
        assertEquals(404, status(SignInRequest("claude", accountId = "gone")))
        assertEquals(400, device.post(HubSignInPaths.SIGN_INS, "[]").statusCode())
        assertEquals(running.id, device.look(running).id)
    }

    @Test
    fun `a key is tested and a wrong one can be typed again`() = withOwner { owner ->
        val device = owner.device()
        val started = device.start(SignInRequest("zai"))
        assertEquals(SignInStage.Key, started.stage)
        assertEquals(SignInProblem.NotAKey, device.prove(started, "a b").progress().problem)
        val wrong = device.prove(started, "wrong-key")
        assertEquals(SignInProblem.KeyRefused, wrong.progress().problem)
        assertFalse("wrong-key" in wrong.body())
        val first = device.prove(started, API_KEY).progress()
        assertEquals(SignInStage.Done, first.stage)

        val second = device.start(SignInRequest("zai"))
        val asked = device.prove(second, "$API_KEY-2").progress()
        assertEquals(SignInStage.Compare, asked.stage)
        assertEquals(first.accountId, asked.accounts.single().id)
        assertEquals(
            SignInStage.Compare,
            device.choose(second, SignInChoice("somebody else")).stage,
        )
        val unsure = device.choose(second, SignInChoice(isSure = false))
        assertTrue(unsure.isNew)
        assertNotEquals(first.accountId, unsure.accountId)
    }

    @Test
    fun `a code needs nothing more from the device`() = withOwner { owner ->
        val device = owner.device()
        val started = device.start(SignInRequest("copilot"))
        assertEquals(SignInStage.Code, started.stage)
        assertEquals("ABCD-1234", started.code)
        assertEquals("https://github.com/login/device", started.url)
        providers.isCopilotApproved = true
        waitUntil { device.look(started).stage == SignInStage.Done }
    }

    @Test
    fun `an account that signs in again must be the same one`() = withOwner { owner ->
        val device = owner.device()
        val id = device.addClaude().accountId
        providers.claudeAccount = "claude-2"
        val other = device.addClaude()
        assertNotEquals(id, other.accountId)

        assertEquals(
            400,
            device
                .post(
                    HubSignInPaths.SIGN_INS,
                    HubJson.encodeToString(SignInRequest("zai", accountId = id)),
                )
                .statusCode(),
        )
        val wrong = device.addClaude(id)
        assertEquals(SignInStage.Failed, wrong.stage)
        assertEquals(SignInProblem.OtherAccount, wrong.problem)
        assertEquals("claude-2@example.com", wrong.accountName)

        providers.claudeAccount = "claude-1"
        val again = device.addClaude(id)
        assertEquals(id, again.accountId)
        assertFalse(again.isNew)
    }

    @Test
    fun `a sign-in belongs to one device and ends`() = withOwner { owner ->
        val device = owner.device()
        val stranger = owner.device()
        val first = device.start(SignInRequest("claude"))
        assertEquals(404, stranger.send("GET", HubSignInPaths.signIn(first.id)).statusCode())
        assertEquals(404, stranger.prove(first, "c#${first.state}").statusCode())
        stranger.send("DELETE", HubSignInPaths.signIn(first.id))
        assertEquals(first.id, device.look(first).id)

        val second = device.start(SignInRequest("claude"))
        device.send("DELETE", HubSignInPaths.signIn(first.id))
        assertEquals(404, device.prove(first, "c#${first.state}").statusCode())
        assertEquals(second.id, device.look(second).id)
        clock.pass(10.minutes)
        assertEquals(404, device.send("GET", HubSignInPaths.signIn(second.id)).statusCode())

        val third = device.start(SignInRequest("claude"))
        assertEquals(204, device.send("DELETE", HubSignInPaths.signIn(third.id)).statusCode())
        assertEquals(404, device.send("GET", HubSignInPaths.signIn(third.id)).statusCode())
        assertTrue(providers.requests.isEmpty())
    }

    @Test
    fun `nothing is saved for a device that is removed during the sign-in`() =
        nothingIsSavedAfter { owner, device ->
            owner.app.leave(device.token)
        }

    @Test
    fun `nothing is saved for a device that becomes read-only during the sign-in`() =
        nothingIsSavedAfter { owner, _ ->
            owner.setReadOnly(owner.deviceIds().single(), readOnly = true)
        }

    private fun nothingIsSavedAfter(change: (Owner, Device) -> Unit) = withOwner { owner ->
        val answer = CompletableDeferred<Unit>()
        val asked = CompletableDeferred<Unit>()
        providers.beforeAnswer = {
            asked.complete(Unit)
            answer.await()
        }
        val device = owner.device()
        val started = device.start(SignInRequest("claude"))
        val proof = CompletableFuture.supplyAsync { device.prove(started, "c#${started.state}") }
        waitUntil { asked.isCompleted }
        change(owner, device)
        answer.complete(Unit)
        assertEquals(SignInProblem.Gone, proof.get().progress().problem)
        assertFalse("claude-1@example.com" in owner.get("/").body())
    }

    private fun withOwner(test: (Owner) -> Unit) =
        withHub(temp, clock, providers.access) { hub ->
            test(Owner(hub, HubClient(hub.port).setUp(hub)))
        }

    private fun waitUntil(isDone: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!isDone()) {
            assertTrue(System.nanoTime() < end, "It took too long")
            Thread.sleep(20)
        }
    }

    private fun Owner.device() = Device(this, connect())
}

/** One app that is paired with the hub. */
internal class Device(private val owner: Owner, val token: String) {
    fun send(method: String, path: String, json: String = "{}"): HttpResponse<String> =
        HubClient(owner.hub.port).sendJson(method, path, json, "Authorization" to "Bearer $token")

    fun post(path: String, json: String): HttpResponse<String> = send("POST", path, json)

    fun start(request: SignInRequest): SignInProgress =
        post(HubSignInPaths.SIGN_INS, HubJson.encodeToString(request)).progress()

    fun look(signIn: SignInProgress): SignInProgress =
        send("GET", HubSignInPaths.signIn(signIn.id)).progress()

    fun prove(signIn: SignInProgress, text: String): HttpResponse<String> =
        post(HubSignInPaths.proof(signIn.id), HubJson.encodeToString(SignInProof(text)))

    fun choose(signIn: SignInProgress, choice: SignInChoice): SignInProgress =
        post(HubSignInPaths.choice(signIn.id), HubJson.encodeToString(choice)).progress()

    fun addClaude(accountId: String? = null): SignInProgress {
        val started = start(SignInRequest("claude", accountId))
        return prove(started, "c#${assertNotNull(started.state)}").progress()
    }
}

private fun HttpResponse<String>.progress(): SignInProgress {
    assertEquals(200, statusCode(), body())
    return HubJson.decodeFromString(body())
}
