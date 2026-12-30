package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.model.QuotaErrorKind
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CompletableDeferred
import org.junit.jupiter.api.io.TempDir

class ProviderSignInTest {
    @TempDir lateinit var temp: Path

    private val clock = FakeClock()
    private val providers = FakeProviders()

    @Test
    fun `a pasted code adds an account and its numbers`() = withOwner { owner ->
        assertContains(owner.get("/").body(), "Add your first account")
        owner.start("claude")
        val page = owner.get(SIGN_IN).body()
        assertContains(page, "https://claude.com/cai/oauth/authorize")
        assertEquals("/?account-added", owner.submit("code#${owner.oauthState()}"))
        val home = owner.homeWith("60% left")
        assertContains(home, "claude-1@example.com")
        assertContains(home, "Updated ")
        assertContains(owner.get(SIGN_IN).body(), "This sign-in has ended")
    }

    @Test
    fun `text from another sign-in is refused and the user can try again`() = withOwner { owner ->
        owner.start("claude")
        listOf("", "code", "code#wrong", "http://localhost/callback?code=c").forEach { text ->
            val answer = owner.post(SIGN_IN, "sign-in" to owner.signInId(), "proof" to text)
            assertEquals(400, answer.statusCode(), text)
            assertContains(answer.body(), "aria-invalid")
        }
        assertTrue(providers.requests.isEmpty())
        assertEquals("/?account-added", owner.submit("code#${owner.oauthState()}"))
    }

    @Test
    fun `the same subscription is there only once`() = withOwner { owner ->
        owner.addClaude()
        owner.start("claude")
        assertEquals("/?signed-in", owner.submit("code#${owner.oauthState()}"))
        assertEquals(1, owner.accountIds().size)

        providers.claudeOrganization = "org-2"
        owner.addClaude()
        assertEquals(2, owner.accountIds().size)
    }

    @Test
    fun `signing in again needs the same account and makes no new one`() = withOwner { owner ->
        owner.addClaude()
        val id = owner.accountIds().single()
        providers.claudeAccount = "claude-2"
        owner.post(ADD, "id" to id)
        owner.submit("code#${owner.oauthState()}")
        assertContains(owner.get(SIGN_IN).body(), "This is another Claude account.")
        assertContains(owner.get("/").body(), "claude-1@example.com")

        providers.claudeAccount = "claude-1"
        owner.post(ADD, "id" to id)
        assertEquals("/?signed-in", owner.submit("code#${owner.oauthState()}"))
        assertEquals(listOf(id), owner.accountIds())
    }

    @Test
    fun `an account that somebody removes meanwhile does not come back`() = withOwner { owner ->
        owner.addClaude()
        val id = owner.accountIds().single()
        owner.post(ADD, "id" to id)
        val state = owner.oauthState()
        assertContains(owner.get("/remove-account?id=$id").body(), "Remove Claude?")
        owner.post("/remove-account", "id" to id)
        owner.submit("code#$state")
        assertContains(owner.get(SIGN_IN).body(), "the account was removed")
        assertTrue(owner.accountIds().isEmpty())
    }

    @Test
    fun `nothing is saved when the session ends during the sign-in`() = withOwner { owner ->
        val answer = CompletableDeferred<Unit>()
        val asked = CompletableDeferred<Unit>()
        providers.beforeAnswer = {
            asked.complete(Unit)
            answer.await()
        }
        owner.start("claude")
        val text = "code#${owner.oauthState()}"
        val id = owner.signInId()
        val submitted = CompletableFuture.supplyAsync {
            owner.post(SIGN_IN, "sign-in" to id, "proof" to text)
        }
        waitUntil { asked.isCompleted }
        owner.post("/sign-out")
        answer.complete(Unit)
        submitted.get()
        val later =
            Owner(
                owner.hub,
                assertNotNull(HubClient(owner.hub.port).signIn(PASSWORD).sessionCookie()),
            )
        assertTrue(later.accountIds().isEmpty())
    }

    @Test
    fun `a code that the provider refuses cannot be used again`() = withOwner { owner ->
        providers.claudeStatus = 400
        owner.start("claude")
        val text = "code#${owner.oauthState()}"
        val id = owner.signInId()
        owner.submit(text)
        assertContains(owner.get(SIGN_IN).body(), "Claude did not accept the sign-in.")
        providers.claudeStatus = 200
        owner.post(SIGN_IN, "sign-in" to id, "proof" to text)
        assertEquals(1, providers.requests.size)
        assertTrue(owner.accountIds().isEmpty())
    }

    @Test
    fun `a sign-in ends after ten minutes and with the next one`() = withOwner { owner ->
        owner.start("claude")
        val first = owner.signInId()
        val text = "code#${owner.oauthState()}"
        owner.start("claude")
        owner.post(SIGN_IN, "sign-in" to first, "proof" to text)
        assertTrue(providers.requests.isEmpty())
        clock.pass(10.minutes)
        assertContains(owner.get(SIGN_IN).body(), "This sign-in has ended")
        assertEquals("over", owner.state("$SIGN_IN?"))
    }

    @Test
    fun `a device code adds the account when the user has approved it`() = withOwner { owner ->
        owner.start("copilot")
        val page = owner.get(SIGN_IN).body()
        assertContains(page, "ABCD-1234")
        assertContains(page, "https://github.com/login/device")
        providers.isCopilotApproved = true
        waitUntil { owner.state("$SIGN_IN?").endsWith("Done") }
        assertEquals("/?account-added", owner.get(SIGN_IN).location())
    }

    @Test
    fun `a second account without an ID needs an answer from the user`() = withOwner { owner ->
        providers.isCopilotApproved = true
        owner.addCopilot()
        val id = owner.accountIds().single()

        owner.addCopilot()
        assertContains(owner.get(SIGN_IN).body(), "Is this another account?")
        assertEquals(1, owner.accountIds().size)
        owner.answer("somebody-else")
        assertContains(owner.get(SIGN_IN).body(), "Is this another account?")
        assertEquals("/?signed-in", owner.answer(id))
        assertEquals(listOf(id), owner.accountIds())

        owner.addCopilot()
        assertEquals("/?account-added", owner.answer("unsure"))
        assertEquals(2, owner.accountIds().size)
        val unsure = "The hub may have this account twice"
        assertContains(owner.get("/").body(), unsure)
        // Both have the same name, so the page that removes one says which it is.
        val (first, second) = owner.accountIds().map { owner.get("/remove-account?id=$it").body() }
        assertContains(first, "It is not the one that you were unsure about")
        assertContains(second, "This is the one that you were unsure about")
        owner.accountIds().forEach { owner.post("/account-is-sure", "id" to it) }
        assertFalse(unsure in owner.get("/").body())
        val twin = owner.get("/remove-account?id=$id").body()
        assertContains(twin, "another account with this name")
        assertFalse("unsure" in twin)
        owner.post("/remove-account", "id" to owner.accountIds().last())
        assertFalse("another account" in owner.get("/remove-account?id=$id").body())
    }

    @Test
    fun `an API key is tested before it is saved`() = withOwner { owner ->
        owner.start("zai")
        val wrong = owner.post(SIGN_IN, "sign-in" to owner.signInId(), "proof" to "wrong-key")
        assertEquals(400, wrong.statusCode())
        assertContains(wrong.body(), "Z.AI refused this key.")
        assertFalse("wrong-key" in wrong.body())
        assertTrue(owner.accountIds().isEmpty())
        assertEquals("/?account-added", owner.submit(API_KEY))
        assertContains(owner.get("/").body(), "60% left")

        owner.start("zai")
        assertEquals("/?signed-in", owner.submit(API_KEY))
        owner.start("zai")
        owner.submit("another-key")
        assertContains(owner.get(SIGN_IN).body(), "Two Z.AI keys can belong to one subscription.")
        assertEquals("/?account-added", owner.answer("other"))
        assertEquals(2, owner.accountIds().size)
    }

    @Test
    fun `an expired sign-in is the first thing that the page says`() = withOwner { owner ->
        providers.quotaError = QuotaErrorKind.Auth
        owner.addClaude()
        val home = owner.homeWith("Claude needs a new sign-in")
        assertContains(home, "Claude does not accept this sign-in any more.")
        assertContains(home, "Sign in again")
    }

    @Test
    fun `no file and no page has a token or a key`() {
        withOwner { owner ->
            owner.addClaude()
            owner.start("zai")
            owner.submit(API_KEY)
            val home = owner.homeWith("Z.AI")
            secrets.forEach { assertFalse(it in home, it) }
        }
        val files =
            Files.walk(temp.resolve("data")).use { all ->
                all.filter(Files::isRegularFile).toList()
            }
        assertTrue(files.isNotEmpty())
        files.forEach { file ->
            val text = Files.readString(file, Charsets.ISO_8859_1)
            (secrets + "claude-1\norg-1").forEach { assertFalse(it in text, "$it in $file") }
        }
    }

    @Test
    fun `the pages of a sign-in need a session`() = withOwner { owner ->
        val stranger = Owner(owner.hub, "none")
        listOf(ADD, SIGN_IN, "$SIGN_IN/state", "/remove-account?id=1", "/home/state").forEach {
            assertEquals("/", stranger.get(it).location(), it)
        }
        listOf(ADD, SIGN_IN, "$SIGN_IN/answer", "$SIGN_IN/cancel", "/remove-account").forEach {
            assertEquals("/", stranger.post(it, "provider" to "copilot").location(), it)
        }
        assertTrue(providers.requests.isEmpty())
    }

    private fun Owner.start(provider: String) {
        assertEquals(SIGN_IN, post(ADD, "provider" to provider).location())
    }

    private fun Owner.addClaude() {
        start("claude")
        assertEquals("/?account-added", submit("code#${oauthState()}"))
    }

    private fun Owner.addCopilot() {
        start("copilot")
        val ends = listOf("Done", "Compare")
        waitUntil { ends.any(state("$SIGN_IN?")::endsWith) }
        if (state("$SIGN_IN?").endsWith("Done")) get(SIGN_IN)
    }

    /** Sends [text] and returns where the browser goes in the end. */
    private fun Owner.submit(text: String): String? {
        val answer = post(SIGN_IN, "sign-in" to signInId(), "proof" to text)
        assertEquals(SIGN_IN, answer.location(), answer.body())
        return get(SIGN_IN).location()
    }

    private fun Owner.answer(same: String): String? {
        post("$SIGN_IN/answer", "sign-in" to signInId(), "same" to same)
        return get(SIGN_IN).location()
    }

    private fun Owner.signInId(): String =
        assertNotNull(Regex("""name="sign-in" value="(.*?)"""").find(get(SIGN_IN).body()))
            .groupValues[1]

    private fun Owner.oauthState(): String =
        assertNotNull(Regex("""[&;]state=([^&"]+)""").find(get(SIGN_IN).body())).groupValues[1]

    private fun Owner.accountIds(): List<String> =
        Regex("""/remove-account\?id=([^"]+)""")
            .findAll(get("/").body())
            .map { it.groupValues[1] }
            .toList()

    /** The numbers come after the account. */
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

    private companion object {
        const val ADD = "/add-account"
        const val SIGN_IN = "/account-sign-in"
        val secrets = listOf(ACCESS_TOKEN, REFRESH_TOKEN, API_KEY)
    }
}
