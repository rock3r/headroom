package dev.sebastiano.headroom.auth

import dev.sebastiano.headroom.model.Provider
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest

class BrowserReceiverTest {
    private val methods = AuthMethods(http = { error("Nothing leaves this computer") })
    private val claude = (methods.remote(Provider.Claude) as AuthMethod.Browser).flow
    private var wasBroughtToFront = false
    private val browser =
        HttpClient(platformHttpEngine) {
            followRedirects = false
            expectSuccess = false
        }

    @AfterTest
    fun tearDown() {
        browser.close()
    }

    private suspend fun receive(test: suspend (BrowserReceiver) -> Unit) {
        claude.receive("headroom://signed-in") { wasBroughtToFront = true }.use { test(it) }
    }

    @Test
    fun `it takes the page that another computer made for its port`() = runTest {
        receive { receiver ->
            val made = claude.authorize(receiver.port)
            assertTrue(receiver.accepts(made.authorizeUrl, made.state))
            assertFalse(receiver.accepts(made.authorizeUrl, "another"))
            assertFalse(receiver.accepts(made.authorizeUrl, ""))
            assertFalse(receiver.accepts(checkNotNull(made.manualAuthorizeUrl), made.state))
        }
    }

    @Test
    fun `it takes no page that is not the provider's`() = runTest {
        receive { receiver ->
            val made = claude.authorize(receiver.port)
            val page = made.authorizeUrl
            val unsafe =
                listOf(
                    page.replace("https://", "http://"),
                    page.replace("claude.com", "claude.com.example.com"),
                    page.replace("claude.com", "claude.com@example.com"),
                    page.replace("claude.com", "claude.com:8443"),
                    page.replace("localhost", "example.com"),
                    page.replace("%3A${receiver.port}", "%3A1"),
                    "$page&redirect_uri=https%3A%2F%2Fexample.com",
                    "$page&state=other",
                    page.substringBefore("?"),
                    "",
                )
            unsafe.forEach { assertFalse(receiver.accepts(it, made.state), it) }
        }
    }

    @Test
    fun `the browser brings an address and goes on to the app`() = runTest {
        receive { receiver ->
            val answer = async { open(receiver, "code=a%2Bb&state=s") }
            receiver.awaitReturn("s").use {
                val expected = "http://localhost:${receiver.port}/callback?code=a%2Bb&state=s"
                assertEquals(expected, it.address)
                it.sendToApp()
            }
            assertEquals("headroom://signed-in", answer.await().headers["Location"])
            assertFalse(wasBroughtToFront)
        }
    }

    @Test
    fun `a page that only fetches brings the app forward`() = runTest {
        receive { receiver ->
            val answer = async { open(receiver, "code=c&state=s", mode = "cors") }
            receiver.awaitReturn("s").use { it.sendToApp() }
            assertEquals(200, answer.await().status.value)
            assertTrue(wasBroughtToFront)
        }
    }

    @Test
    fun `the browser says when it did not work`() = runTest {
        receive { receiver ->
            val answer = async { open(receiver, "code=c&state=s") }
            receiver.awaitReturn("s").use { it.showFailure() }
            assertContains(answer.await().bodyAsText(), "Sign-in failed")
        }
    }

    @Test
    fun `another state is refused`() = runTest {
        receive { receiver ->
            val answer = async { open(receiver, "code=c&state=other") }
            assertFailsWith<AuthException.SignInFailed> { receiver.awaitReturn("s") }
            assertEquals(400, answer.await().status.value)
        }
    }

    @Test
    fun `a device code belongs on a page of its provider`() {
        val pages =
            mapOf(
                Provider.Grok to "https://accounts.x.ai/device",
                Provider.Copilot to "https://github.com/login/device",
                Provider.Kimi to "https://www.kimi.com/code/authorize_device?user_code=A",
                Provider.Muse to "https://auth.meta.com/device",
            )
        pages.forEach { (provider, page) ->
            assertTrue(methods.isCodePage(provider, page), page)
            assertFalse(methods.isCodePage(provider, page.replace("https", "http")), page)
            assertFalse(methods.isCodePage(provider, "https://example.com/?a=$page"), page)
        }
        assertFalse(methods.isCodePage(Provider.Copilot, "https://notgithub.com/login/device"))
        assertFalse(methods.isCodePage(Provider.Claude, "https://claude.com"))
    }

    @Test
    fun `the second sign-ins have pages of their own`() {
        assertTrue(methods.isZCodePage("https://chat.z.ai/api/oauth/authorize?x=1"))
        assertFalse(methods.isZCodePage("http://chat.z.ai/api/oauth/authorize?x=1"))
        assertFalse(methods.isZCodePage("https://notz.ai/"))
        assertTrue(methods.isCursorPage("https://cursor.com/loginDeepControl?uuid=u"))
        assertFalse(methods.isCursorPage("https://chat.z.ai/api/oauth/authorize?x=1"))
        assertFalse(methods.isCursorPage("https://cursor.com.example.com/"))
    }

    private suspend fun open(
        receiver: BrowserReceiver,
        query: String,
        mode: String = "navigate",
    ): HttpResponse =
        browser.get("http://127.0.0.1:${receiver.port}/callback?$query") {
            header("Sec-Fetch-Mode", mode)
        }
}
