package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.OutsideAccess
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readBytes
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import org.junit.jupiter.api.io.TempDir

class DashboardOutsideTest {
    @TempDir lateinit var temp: Path
    private val asked = mutableListOf<OutsideAccess>()
    private var result = OutsideResult.Works
    private val check = OutsideCheck { access, _ ->
        asked += access
        result
    }

    private fun hub(test: (Hub) -> Unit) = withHub(temp, outsideCheck = check, test = test)

    @Test
    fun `paired devices learn the way from outside, also after a restart`() {
        var token = ""
        hub { hub ->
            val owner = Owner(hub, HubClient(hub.port).setUp(hub))
            token = owner.connect()
            assertNull(owner.app.device(token)?.outside)
            val off = owner.get("/settings").body()
            assertContains(off, "href=\"/outside\"")
            assertContains(off.withoutTags(), "reach this hub only at home")

            val answer = owner.turnOn()
            assertEquals(303, answer.statusCode())
            assertEquals("/outside", answer.headers().firstValue("Location").get())
            assertEquals(listOf(way), asked)
            assertEquals(way, owner.app.device(token)?.outside)
            // One that still has to enter its number gets nothing.
            val waiting = owner.app.pair(owner.newLink(), "Other").token
            assertNull(owner.app.device(waiting)?.outside)

            val page = owner.get("/outside").body()
            assertContains(page.withoutTags(), "Your devices use hub.example.com")
            assertFalse(way.clientSecret in page)
            val on = owner.get("/settings").body()
            assertContains(on.withoutTags(), "On. Your devices use hub.example.com")
            assertFalse(way.clientId in on)
        }
        hub { hub ->
            val browser = HubClient(hub.port)
            val owner = Owner(hub, checkNotNull(browser.signIn(PASSWORD).sessionCookie()))
            assertEquals(way, owner.app.device(token)?.outside)
            assertEquals(303, owner.post("/outside/off").statusCode())
            assertNull(owner.app.device(token)?.outside)
        }
        hub { hub -> assertNull(App(HubClient(hub.port)).device(token)?.outside) }
        val files = Files.walk(temp).use { all -> all.filter(Files::isRegularFile).toList() }
        assertFalse(files.any { way.clientSecret in it.readBytes().decodeToString() })
    }

    @Test
    fun `what people paste is made right`() = hub { hub ->
        val owner = Owner(hub, HubClient(hub.port).setUp(hub))
        owner.turnOn(
            host = " https://Hub.Example.com/hello ",
            id = "CF-Access-Client-Id: ${way.clientId}",
            secret = "CF-Access-Client-Secret: ${way.clientSecret} ",
        )
        assertEquals(listOf(way), asked)
    }

    @Test
    fun `the hub saves nothing that does not work`() = hub { hub ->
        val owner = Owner(hub, HubClient(hub.port).setUp(hub))
        val token = owner.connect()
        val answers =
            mapOf(
                OutsideResult.NoAnswer to "Nothing answers here",
                OutsideResult.Open to "Everybody can reach the hub here",
                OutsideResult.TokenRefused to "Cloudflare refused this token",
                OutsideResult.TunnelDown to "Check that the tunnel runs",
                OutsideResult.NotThisHub to "leads to something else",
            )
        for ((found, text) in answers) {
            result = found
            val answer = owner.turnOn()
            assertEquals(422, answer.statusCode())
            assertContains(answer.body(), text)
            assertContains(answer.body(), way.clientId)
            assertFalse(way.clientSecret in answer.body())
        }
        assertNull(owner.app.device(token)?.outside)
    }

    @Test
    fun `the hub keeps a saved secret that the owner does not type again`() = hub { hub ->
        val owner = Owner(hub, HubClient(hub.port).setUp(hub))
        assertFalse(SAVED in owner.get("/outside").body())
        assertEquals(422, owner.turnOn(secret = "").statusCode())
        owner.turnOn()
        val page = owner.get("/outside").body()
        assertContains(page, SAVED)
        assertFalse(way.clientSecret in page)

        assertEquals(303, owner.turnOn(host = "new.example.com", secret = "").statusCode())
        assertEquals(way.copy(host = "new.example.com"), asked.last())
        // Another token has another secret.
        val calls = asked.size
        val answer = owner.turnOn(id = "other.access", secret = "")
        assertEquals(422, answer.statusCode())
        assertContains(answer.body(), "Enter the client secret")
        assertFalse(SAVED in answer.body())
        assertEquals(calls, asked.size)
    }

    @Test
    fun `the hub calls only a full public name`() = hub { hub ->
        val owner = Owner(hub, HubClient(hub.port).setUp(hub))
        listOf("", "hub", "192.0.2.7", "hub.local", "a b.example.com", "hub.example.com:8750")
            .forEach { assertEquals(422, owner.turnOn(host = it).statusCode()) }
        assertEquals(422, owner.turnOn(id = "").statusCode())
        assertEquals(422, owner.turnOn(secret = "two words").statusCode())
        assertEquals(emptyList(), asked)
    }

    @Test
    fun `only the owner can change it`() = hub { hub ->
        val browser = HubClient(hub.port)
        val owner = Owner(hub, browser.setUp(hub))
        val token = owner.connect()
        browser.post("/outside", form())
        assertEquals(emptyList(), asked)
        owner.turnOn()
        browser.post("/outside/off", emptyMap())
        assertEquals(way, owner.app.device(token)?.outside)
    }

    @Test
    fun `every answer says which hub it is from`() = hub { hub ->
        val browser = HubClient(hub.port)
        for (path in listOf("/hello", "/v1/device", "/nothing-here")) {
            val header = browser.get(path).headers().firstValue("Headroom-Hub")
            assertEquals(hub.identity.hubId, header.orElse(null), path)
        }
    }

    private fun Owner.turnOn(
        host: String = way.host,
        id: String = way.clientId,
        secret: String = way.clientSecret,
    ) = post("/outside", "host" to host, "client-id" to id, "client-secret" to secret)

    private fun form() =
        mapOf(
            "host" to way.host,
            "client-id" to way.clientId,
            "client-secret" to way.clientSecret,
        )

    private companion object {
        /** The dots in place of a secret that the hub has. */
        const val SAVED = "data-saved"
        val way = OutsideAccess("hub.example.com", "made-up.access", "made-up-secret")
    }
}
