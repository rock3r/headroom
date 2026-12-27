package dev.sebastiano.headroom.hub.server

import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.io.TempDir

class DashboardTest {
    @TempDir lateinit var temp: Path

    @Test
    fun `the first setup needs the code from the log and opens the dashboard`() = withHub { hub ->
        val browser = HubClient(hub.port)
        assertContains(browser.get("/").body(), "Setup code")

        val wrong = browser.post("/setup", setupForm(code = "0".repeat(32)))
        assertEquals(403, wrong.statusCode())
        assertNull(wrong.sessionCookie())

        val right = browser.post("/setup", setupForm(hub.code()))
        assertEquals(303, right.statusCode())
        val page = browser.get("/", "Cookie" to assertNotNull(right.sessionCookie())).body()
        assertContains(page.withoutTags(), hub.identity.fingerprint)
        assertContains(page, "Sign out")
        assertNull(hub.setupCode)
    }

    @Test
    fun `setup works once`() = withHub { hub ->
        val browser = HubClient(hub.port)
        val code = hub.code()
        browser.post("/setup", setupForm(code))
        val again = browser.post("/setup", setupForm(code, password = "another password"))
        assertEquals(403, again.statusCode())
        assertEquals(303, browser.signIn(PASSWORD).statusCode())
    }

    @Test
    fun `setup refuses a short password and two different ones`() = withHub { hub ->
        val browser = HubClient(hub.port)
        val form = setupForm(hub.code())
        assertEquals(400, browser.post("/setup", setupForm(hub.code(), "short")).statusCode())
        assertEquals(400, browser.post("/setup", form + ("repeat" to "different")).statusCode())
        assertEquals(303, browser.post("/setup", form).statusCode())
    }

    @Test
    fun `setup refuses a public address and a proxy`() = withHub { hub ->
        val form = setupForm(hub.code())
        listOf("8.8.8.8:8750", "hub.example.com").forEach { host ->
            val browser = HubClient(hub.port, host)
            assertEquals(403, browser.get("/").statusCode())
            assertEquals(403, browser.post("/setup", form).statusCode())
        }
        val browser = HubClient(hub.port)
        listOf("X-Forwarded-For", "Forwarded", "X-Real-IP", "Via", "CF-Connecting-IP").forEach {
            assertEquals(403, browser.get("/", it to "192.168.1.9").statusCode(), it)
            assertEquals(403, browser.post("/setup", form, mapOf(it to "x")).statusCode(), it)
        }
        assertNotNull(hub.setupCode)
    }

    @Test
    fun `a request from another page changes nothing`() = withHub { hub ->
        val browser = HubClient(hub.port)
        val form = setupForm(hub.code())
        listOf(null, "null", "https://evil.example", "http://127.0.0.1:${hub.port}").forEach {
            assertEquals(403, browser.post("/setup", form, origin = it).statusCode(), it)
        }
        val cookie = browser.setUp(hub)
        val signOut =
            browser.post("/sign-out", emptyMap(), mapOf("Cookie" to cookie), "https://evil.example")
        assertEquals(403, signOut.statusCode())
        assertContains(browser.get("/", "Cookie" to cookie).body(), "Sign out")
    }

    @Test
    fun `after setup it answers only to its own addresses`() = withHub { hub ->
        // In a container the hub cannot see this address. The setup shows that it is the right one.
        HubClient(hub.port, "192.168.77.5:8750").setUp(hub)
        listOf("192.168.77.5:8750", "192.168.77.5", "127.0.0.1", "localhost", "added.example")
            .forEach { assertEquals(200, HubClient(hub.port, it).get("/").statusCode(), it) }
        listOf("192.168.77.6", "evil.example", "evil.local").forEach {
            assertEquals(403, HubClient(hub.port, it).get("/").statusCode(), it)
        }
    }

    @Test
    fun `the password works after a restart and the code is not offered again`() {
        withHub { hub -> HubClient(hub.port).setUp(hub) }
        withHub { hub ->
            assertNull(hub.setupCode)
            val browser = HubClient(hub.port)
            assertFalse("Setup code" in browser.get("/").body())
            assertEquals(403, browser.signIn("wrong password").statusCode())
            val cookie = assertNotNull(browser.signIn(PASSWORD).sessionCookie())
            assertContains(browser.get("/", "Cookie" to cookie).body(), "Sign out")
        }
    }

    @Test
    fun `wrong passwords make the next one wait even when it is right`() = withHub { hub ->
        val browser = HubClient(hub.port)
        browser.setUp(hub)
        repeat(5) { assertEquals(403, browser.signIn("wrong password").statusCode()) }
        val next = browser.signIn(PASSWORD)
        assertEquals(429, next.statusCode())
        assertNull(next.sessionCookie())
        val seconds = next.headers().firstValue("Retry-After").get()
        assertContains(next.body(), "data-wait=\"$seconds\"")
    }

    @Test
    fun `sign-out ends the session on the server`() = withHub { hub ->
        val browser = HubClient(hub.port)
        val cookie = browser.setUp(hub)
        assertEquals(
            303,
            browser.post("/sign-out", emptyMap(), mapOf("Cookie" to cookie)).statusCode(),
        )
        assertFalse("Sign out" in browser.get("/", "Cookie" to cookie).body())
    }

    @Test
    fun `only a session cookie opens the dashboard`() = withHub { hub ->
        val browser = HubClient(hub.port)
        val session = browser.setUp(hub).substringAfter('=')
        val page = browser.get("/", "Authorization" to "Bearer $session").body()
        assertFalse(hub.identity.fingerprint in page.withoutTags())
    }

    @Test
    fun `the cookie and the pages are safe`() = withHub { hub ->
        val browser = HubClient(hub.port)
        val setCookie =
            browser.post("/setup", setupForm(hub.code())).headers().firstValue("Set-Cookie").get()
        listOf("__Host-", "HttpOnly", "Secure", "SameSite=Strict", "Path=/", "Max-Age=43200")
            .forEach { assertContains(setCookie, it) }
        val headers = browser.get("/").headers()
        val policy = headers.firstValue("Content-Security-Policy").get()
        assertContains(policy, "default-src 'none'")
        assertContains(policy, "frame-ancestors 'none'")
        assertFalse("unsafe" in policy)
        assertEquals("no-store", headers.firstValue("Cache-Control").get())
        assertEquals("nosniff", headers.firstValue("X-Content-Type-Options").get())
    }

    @Test
    fun `a mistake in the password keeps the setup code and shows no password`() = withHub { hub ->
        val browser = HubClient(hub.port)
        val typed = "my-code"
        val short = browser.post("/setup", setupForm(typed, "short-one")).body()
        assertContains(short, "value=\"$typed\"")
        assertContains(short, "aria-invalid")
        assertFalse("short-one" in short)
        val other = setupForm(typed) + ("repeat" to "something else")
        val different = browser.post("/setup", other).body()
        assertContains(different, "value=\"$typed\"")
        assertFalse("something else" in different)
        assertFalse(PASSWORD in different)
    }

    @Test
    fun `text from outside cannot become a part of the page`() = withHub { hub ->
        val code = "\"><script>alert(1)</script>"
        val page = HubClient(hub.port).post("/setup", setupForm(code)).body()
        assertFalse("<script>alert" in page)
        assertContains(page, "&lt;script&gt;")
    }

    @Test
    fun `each file that the pages use is there and the browser can keep it`() = withHub { hub ->
        val browser = HubClient(hub.port)
        val style = browser.get("/style.css").body()
        val used =
            Regex("""(?:src|href)="(/[^"]+)"|url\("(/[^"]+)"\)""")
                .findAll(browser.get("/").body() + style)
                .map { match -> match.groupValues.drop(1).first { it.isNotEmpty() } }
                .toSet()
        assertEquals(
            setOf("/style.css", "/dashboard.js", "/icon.svg", "/google_sans_flex.woff2"),
            used,
        )
        used.forEach { path ->
            val file = browser.get(path)
            assertEquals(200, file.statusCode(), path)
            val tag = file.headers().firstValue("ETag").get()
            assertEquals(304, browser.get(path, "If-None-Match" to tag).statusCode(), path)
        }
    }

    @Test
    fun `an unknown page says so and the address of a form leads to the dashboard`() =
        withHub { hub ->
            val browser = HubClient(hub.port)
            val unknown = browser.get("/nothing/here")
            assertEquals(404, unknown.statusCode())
            assertContains(unknown.body(), "This page does not exist")
            listOf("/setup", "/sign-in", "/sign-out").forEach {
                val answer = browser.get(it)
                assertEquals(303, answer.statusCode(), it)
                assertEquals("/", answer.headers().firstValue("Location").get(), it)
            }
        }

    @Test
    fun `a very large form is refused`() = withHub { hub ->
        val form = setupForm(hub.code(), password = "x".repeat(20_000))
        assertEquals(413, HubClient(hub.port).post("/setup", form).statusCode())
    }

    @Test
    fun `no file has the password or the code or the session`() {
        val secrets = mutableListOf(PASSWORD)
        withHub { hub ->
            secrets += hub.code()
            secrets += HubClient(hub.port).setUp(hub).substringAfter('=')
        }
        val files =
            Files.list(temp.resolve("data")).use { files ->
                files.map(Files::readAllBytes).toList()
            }
        files.forEach { file ->
            secrets.forEach { assertFalse(file.contains(it.encodeToByteArray().toList())) }
            assertFalse(file.contains("pbkdf2".encodeToByteArray().toList()))
        }
    }

    private fun withHub(test: (Hub) -> Unit) {
        val key = temp.resolve("key")
        Files.writeString(
            key,
            Base64.getEncoder().encodeToString(ByteArray(MASTER_KEY_BYTES) { 1 }),
        )
        val config =
            HubConfig(temp.resolve("data"), key, "127.0.0.1", 0, addresses = setOf("added.example"))
        runBlocking { Hub.start(config) }.use(test)
    }
}

private const val PASSWORD = "a good password"

private fun Hub.code(): String = assertNotNull(setupCode)

private fun setupForm(code: String, password: String = PASSWORD) =
    mapOf("code" to code, "password" to password, "repeat" to password)

private fun HubClient.setUp(hub: Hub): String =
    assertNotNull(post("/setup", setupForm(hub.code())).sessionCookie())

private fun HubClient.signIn(password: String) = post("/sign-in", mapOf("password" to password))

private fun String.withoutTags() = replace(Regex("<[^>]*>"), "")

/** The cookie as a browser sends it back, or null when there is none. */
private fun HttpResponse<String>.sessionCookie(): String? =
    headers().firstValue("Set-Cookie").orElse(null)?.substringBefore(';')
