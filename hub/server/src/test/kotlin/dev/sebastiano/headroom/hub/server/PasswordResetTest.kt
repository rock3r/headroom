package dev.sebastiano.headroom.hub.server

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes
import org.junit.jupiter.api.io.TempDir

class PasswordResetTest {
    @TempDir lateinit var temp: Path

    private val clock = FakeClock()
    private val request
        get() = temp.resolve("data/reset-password")

    @Test
    fun `the owner of the hub's computer can choose a new password`() = withHub { hub ->
        val browser = HubClient(hub.port)
        val old = browser.setUp(hub)
        assertContains(browser.get("/").body(), "href=\"/reset-password\"")
        val help = browser.get("/reset-password").body()
        assertContains(help, "touch $request")
        assertEquals("none", browser.get("/reset-password/state").body())

        Files.createFile(request)
        assertEquals("ready", browser.get("/reset-password/state").body())
        assertFalse(Files.exists(request))
        val code = assertNotNull(hub.resetCode)
        assertFalse(code in browser.get("/reset-password").body())

        val done = browser.reset(code)
        assertEquals(303, done.statusCode())
        val cookie = "Cookie" to assertNotNull(done.sessionCookie())
        assertContains(browser.get("/", cookie).body(), "Sign out")
        assertFalse("Sign out" in browser.get("/", "Cookie" to old).body())
        assertEquals(403, browser.signIn(PASSWORD).statusCode())
        assertEquals(303, browser.signIn(NEW).statusCode())
        assertEquals(403, browser.reset(code).statusCode())
    }

    @Test
    fun `the new password survives a restart`() {
        withHub { hub ->
            val browser = HubClient(hub.port)
            browser.setUp(hub)
            Files.createFile(request)
            browser.get("/reset-password")
            browser.reset(assertNotNull(hub.resetCode))
        }
        withHub { hub ->
            assertNull(hub.resetCode)
            assertEquals(303, HubClient(hub.port).signIn(NEW).statusCode())
        }
    }

    @Test
    fun `without the command nothing in the browser helps`() = withHub { hub ->
        val browser = HubClient(hub.port)
        browser.setUp(hub)
        listOf("", "0000-0000").forEach { code ->
            assertNull(browser.reset(code).sessionCookie(), code)
        }
        assertNull(hub.resetCode)
        assertEquals(303, browser.signIn(PASSWORD).statusCode())
    }

    @Test
    fun `the code ends after 30 minutes and after a new command`() = withHub { hub ->
        val browser = HubClient(hub.port)
        browser.setUp(hub)
        Files.createFile(request)
        browser.get("/reset-password")
        val first = assertNotNull(hub.resetCode)
        Files.createFile(request)
        browser.get("/reset-password")
        val second = assertNotNull(hub.resetCode)
        assertEquals(403, browser.reset(first).statusCode())
        clock.pass(30.minutes)
        assertEquals(403, browser.reset(second).statusCode())
        assertEquals("none", browser.get("/reset-password/state").body())
    }

    @Test
    fun `the command also works before a restart`() {
        withHub { hub -> HubClient(hub.port).setUp(hub) }
        Files.createFile(request)
        withHub { hub -> assertNotNull(hub.resetCode) }
    }

    @Test
    fun `a hub without a password offers its setup and no reset`() = withHub { hub ->
        Files.createFile(request)
        val browser = HubClient(hub.port)
        assertEquals("/", browser.get("/reset-password").headers().firstValue("Location").get())
        assertNull(hub.resetCode)
    }

    @Test
    fun `the command works for a folder with any name`() {
        assertEquals("sudo touch /var/lib/hub/file", touchCommand("/var/lib/hub/file"))
        assertEquals("sudo touch '/my hub/it'\\''s'", touchCommand("/my hub/it's"))
    }

    private fun HubClient.reset(code: String) =
        post("/reset-password", mapOf("code" to code, "password" to NEW))

    private fun withHub(test: (Hub) -> Unit) = withHub(temp, clock, test = test)

    private companion object {
        const val NEW = "another good password"
    }
}
