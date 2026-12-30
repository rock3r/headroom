package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.HubResetPaths
import dev.sebastiano.headroom.hub.protocol.LiveCapability
import dev.sebastiano.headroom.hub.protocol.SignInProblem
import dev.sebastiano.headroom.hub.protocol.SignInRequest
import dev.sebastiano.headroom.hub.protocol.SignInStage
import dev.sebastiano.headroom.model.AskOutcome
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.ResetAvailability
import dev.sebastiano.headroom.model.ResetPool
import dev.sebastiano.headroom.model.ResetScope
import dev.sebastiano.headroom.quota.AskAnswer
import dev.sebastiano.headroom.quota.ProviderCredentials
import dev.sebastiano.headroom.quota.ResetAsker
import dev.sebastiano.headroom.quota.ResetClients
import dev.sebastiano.headroom.quota.ResetRead
import dev.sebastiano.headroom.quota.ResetReader
import dev.sebastiano.headroom.quota.ZCodeSignIn
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

/** A Z.AI account needs a second sign-in, at ZCode, for its resets. */
class LinkedSignInTest {
    @TempDir lateinit var temp: Path

    private val clock = FakeClock()
    private val providers =
        FakeProviders().apply { resets = ResetClients(listOf(Cards), emptyList(), listOf(Cards)) }

    @Test
    fun `the user signs in to ZCode in the dashboard and the hub sees the resets`() {
        withOwner { owner ->
            val id = owner.addZAi(API_KEY)
            assertContains(owner.homeWith(OFFER), "needs a ZCode sign-in to see its spare resets")
            owner.post(ADD, "id" to id, "service" to "zcode")
            val page = owner.get(SIGN_IN).body()
            assertContains(page, "https://chat.z.ai/auth?flow=f")
            assertContains(page, "Sign in to ZCode")
            assertFalse("type the code" in page)

            providers.isZCodeApproved = true
            waitUntil { owner.state("$SIGN_IN?").endsWith("Done") }
            assertEquals("/?signed-in", owner.get(SIGN_IN).location())
            waitUntil { OFFER !in owner.get("/").body() }
        }
        val files =
            Files.walk(temp.resolve("data")).use { all ->
                all.filter(Files::isRegularFile).toList()
            }
        assertTrue(files.isNotEmpty())
        files.forEach { file ->
            val text = Files.readString(file, Charsets.ISO_8859_1)
            listOf(ZCODE_TOKEN, REFRESH_TOKEN, "zcode-1").forEach { assertFalse(it in text, it) }
        }
    }

    @Test
    fun `a device asks for another reset`() = withOwner { owner ->
        val token = owner.connect()
        val device = Device(owner, token)
        val id = owner.addZAi(API_KEY)
        val path = HubResetPaths.ask(id, "11111111-2222-3333-4444-555555555555")
        owner.stream(token).use { stream ->
            val before = stream.next { it.accounts.singleOrNull()?.quota?.resets != null }
            assertFalse(LiveCapability.ASK_FOR_RESET in before.accounts.single().can)
            providers.isZCodeApproved = true
            device.link(id)
            stream.next { LiveCapability.ASK_FOR_RESET in it.accounts.single().can }
        }
        assertEquals(400, device.send("PUT", HubResetPaths.ask(id, "a.b")).statusCode())
        assertEquals("""{"answer":"granted"}""", device.send("PUT", path).body())
    }

    @Test
    fun `one ZCode account cannot serve two accounts`() = withOwner { owner ->
        val device = Device(owner, owner.connect())
        val (first, second) = owner.addZAi(API_KEY) to owner.addZAi("test-other-key")
        providers.isZCodeApproved = true
        assertEquals(SignInStage.Done, device.link(first).stage)

        val refused = device.link(second)
        assertEquals(SignInStage.Failed, refused.stage)
        assertEquals(SignInProblem.OtherAccount, refused.problem)
        assertEquals("Z.AI", refused.accountName)
        owner.post(ADD, "id" to second, "service" to "zcode")
        waitUntil { owner.state("$SIGN_IN?").endsWith("Failed") }
        assertContains(owner.get(SIGN_IN).body(), "for another account already: Z.AI.")
    }

    @Test
    fun `a new sign-in must be for the same ZCode account`() = withOwner { owner ->
        val device = Device(owner, owner.connect())
        val id = owner.addZAi(API_KEY)
        providers.isZCodeApproved = true
        device.link(id)
        providers.zCodeAccount = "zcode-2"
        val refused = device.link(id)
        assertEquals(SignInProblem.OtherAccount, refused.problem)
        assertNull(refused.accountName)
        providers.zCodeAccount = "zcode-1"
        assertEquals(SignInStage.Done, device.link(id).stage)

        // After the account is gone, its ZCode account is free again.
        owner.post("/remove-account", "id" to id)
        providers.zCodeAccount = "zcode-1"
        assertEquals(SignInStage.Done, device.link(owner.addZAi("test-other-key")).stage)
    }

    @Test
    fun `nothing is saved for an account that is removed meanwhile`() = withOwner { owner ->
        val device = Device(owner, owner.connect())
        val id = owner.addZAi(API_KEY)
        val started = device.start(SignInRequest("zai", id, link = SignInRequest.ZCODE))
        owner.post("/remove-account", "id" to id)
        providers.isZCodeApproved = true
        waitUntil { device.look(started).stage == SignInStage.Failed }
        assertEquals(SignInProblem.Gone, device.look(started).problem)
    }

    @Test
    fun `a link that makes no sense starts nothing`() = withOwner { owner ->
        val device = Device(owner, owner.connect())
        val id = owner.addZAi(API_KEY)
        listOf(
                """{"provider":"zai","link":"zcode"}""" to 400,
                """{"provider":"zai","accountId":"$id","link":"cursor"}""" to 400,
                """{"provider":"zai","accountId":"$id","link":"other"}""" to 400,
                """{"provider":"zai","accountId":"none","link":"zcode"}""" to 404,
            )
            .forEach { (request, status) ->
                assertEquals(status, device.post("/v1/sign-ins", request).statusCode(), request)
            }
        assertTrue(providers.requests.isEmpty())
    }

    private fun Device.link(accountId: String) =
        start(SignInRequest("zai", accountId, link = SignInRequest.ZCODE)).let { started ->
            assertEquals(SignInStage.Code, started.stage)
            assertNull(started.code)
            waitUntil { look(started).stage !in setOf(SignInStage.Code, SignInStage.Working) }
            look(started)
        }

    /** Returns the ID of the new account. */
    private fun Owner.addZAi(key: String): String {
        val before = accountIds()
        post(ADD, "provider" to "zai")
        val signInId =
            assertNotNull(Regex("""name="sign-in" value="(.*?)"""").find(get(SIGN_IN).body()))
                .groupValues[1]
        post(SIGN_IN, "sign-in" to signInId, "proof" to key)
        if (before.isNotEmpty()) post("$SIGN_IN/answer", "sign-in" to signInId, "same" to "other")
        assertEquals("/?account-added", get(SIGN_IN).location())
        return (accountIds() - before.toSet()).single()
    }

    private fun Owner.accountIds(): List<String> =
        Regex("""/remove-account\?id=([^"]+)""")
            .findAll(get("/").body())
            .map { it.groupValues[1] }
            .toList()

    private fun Owner.homeWith(text: String): String {
        waitUntil { text in get("/").body() }
        return get("/").body()
    }

    private fun java.net.http.HttpResponse<String>.location(): String? =
        headers().firstValue("Location").orElse(null)

    private fun waitUntil(isDone: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!isDone()) {
            assertTrue(System.nanoTime() < end, "It took too long")
            Thread.sleep(20)
        }
    }

    private fun withOwner(test: (Owner) -> Unit) =
        withHub(temp, clock, providers.access) { hub ->
            test(Owner(hub, HubClient(hub.port).setUp(hub)))
        }

    /** Shows its resets only with the ZCode sign-in, as Z.AI does. */
    private object Cards : ResetReader, ResetAsker {
        override val provider = Provider.ZAi

        override suspend fun read(credentials: ProviderCredentials): ResetRead {
            val isSignedIn = (credentials.zCode as? ZCodeSignIn.Ready)?.jwt == ZCODE_TOKEN
            val pools = listOf(ResetPool(POOL, "Reset", 1, ResetScope.Unknown))
            return ResetRead.Known(
                if (isSignedIn) ResetAvailability(pools, canAskForMore = true)
                else ResetAvailability(emptyList(), requiresSignIn = true),
            )
        }

        override suspend fun ask(credentials: ProviderCredentials): AskOutcome =
            error("The hub saves what the next request needs")

        override suspend fun askOnce(credentials: ProviderCredentials, key: String): AskAnswer =
            AskAnswer(AskOutcome.Granted(poolId = null))
    }

    private companion object {
        const val ADD = "/add-account"
        const val SIGN_IN = "/account-sign-in"
        const val OFFER = "Sign in to ZCode"
    }
}
