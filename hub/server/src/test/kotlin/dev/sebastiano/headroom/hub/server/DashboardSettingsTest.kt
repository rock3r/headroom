package dev.sebastiano.headroom.hub.server

import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import org.junit.jupiter.api.io.TempDir

class DashboardSettingsTest {
    @TempDir lateinit var temp: Path

    @Test
    fun `automatic use is off until the owner turns it on`() = withHub { hub ->
        val browser = HubClient(hub.port)
        val cookie = "Cookie" to browser.setUp(hub)
        assertContains(browser.get("/", cookie).body(), "href=\"/settings\"")
        val before = browser.get("/settings", cookie).body()
        // Every page has the links, and says which one it is.
        assertContains(before, "href=\"/about\"")
        val current = Regex("""href="([^"]+)"[^>]*aria-current="page"""")
        assertEquals("/settings", current.find(before)?.groupValues?.get(1))
        assertNull(current.find(browser.get("/", cookie).body()))
        assertEquals(listOf("0", "15"), before.chosen())
        assertContains(before.withoutTags(), "If you use a Z.AI reset in ZCode")

        val saved =
            browser.post(
                "/settings",
                form(sync = "30", resets = "5", history = "on"),
                mapOf(cookie),
            )
        assertEquals(303, saved.statusCode())
        assertEquals("/?settings-saved", saved.headers().firstValue("Location").get())
        assertContains(browser.get("/?settings-saved", cookie).body(), "The settings were saved.")
        val after = browser.get("/settings", cookie).body()
        assertEquals(listOf("5", "30"), after.chosen())
        assertContains(after, "checked")
    }

    @Test
    fun `the settings survive a restart and history can be turned off`() {
        withHub { hub ->
            val browser = HubClient(hub.port)
            val cookie = "Cookie" to browser.setUp(hub)
            browser.post(
                "/settings",
                form(sync = "0", resets = "60", history = "on"),
                mapOf(cookie),
            )
            browser.post("/settings", form(sync = "0", resets = "60"), mapOf(cookie))
        }
        withHub { hub ->
            val browser = HubClient(hub.port)
            val cookie = "Cookie" to checkNotNull(browser.signIn(PASSWORD).sessionCookie())
            val page = browser.get("/settings", cookie).body()
            assertEquals(listOf("60", "0"), page.chosen())
            assertFalse("checked" in page)
        }
    }

    @Test
    fun `a time that the hub does not offer changes nothing`() = withHub { hub ->
        val browser = HubClient(hub.port)
        val cookie = "Cookie" to browser.setUp(hub)
        listOf(form("30", "7"), form("1", "5"), form("x", "5"), emptyMap()).forEach {
            val answer = browser.post("/settings", it, mapOf(cookie))
            assertEquals("/settings", answer.headers().firstValue("Location").get())
            assertEquals(listOf("0", "15"), browser.get("/settings", cookie).body().chosen())
        }
    }

    @Test
    fun `only the owner sees and changes the settings`() = withHub { hub ->
        val browser = HubClient(hub.port)
        val cookie = "Cookie" to browser.setUp(hub)
        assertFalse("Spare resets" in browser.get("/settings").body())
        browser.post("/settings", form("30", "5"))
        assertEquals(listOf("0", "15"), browser.get("/settings", cookie).body().chosen())
    }

    private fun form(sync: String, resets: String, history: String? = null) =
        listOfNotNull("sync" to sync, "resets" to resets, history?.let { "history" to it }).toMap()

    private fun String.chosen() =
        Regex("<option[^>]*>")
            .findAll(this)
            .map { it.value }
            .filter { "selected" in it }
            .map { Regex("""value="(\d+)"""").find(it)!!.groupValues[1] }
            .toList()

    private fun withHub(test: (Hub) -> Unit) = withHub(temp, test = test)
}
