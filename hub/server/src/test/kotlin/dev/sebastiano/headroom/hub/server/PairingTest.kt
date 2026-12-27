package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.HubDevice
import dev.sebastiano.headroom.hub.protocol.HubDevicePaths
import dev.sebastiano.headroom.hub.protocol.HubJson
import dev.sebastiano.headroom.hub.protocol.PairAnswer
import dev.sebastiano.headroom.hub.protocol.PairRefusal
import dev.sebastiano.headroom.hub.protocol.PairRefused
import dev.sebastiano.headroom.hub.protocol.PairRequest
import dev.sebastiano.headroom.hub.protocol.PairingLink
import dev.sebastiano.headroom.hub.protocol.pairingNumber
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import org.junit.jupiter.api.io.TempDir

class PairingTest {
    @TempDir lateinit var temp: Path

    private val clock = FakeClock()

    @Test
    fun `a device can use the hub only after the user approved it`() = withOwner { owner ->
        val link = owner.newLink()
        assertEquals(owner.hub.identity.hubId, link.hubId)
        assertEquals("127.0.0.1:${owner.hub.port}", link.addresses.first().toString())
        val token = owner.app.pair(link).token

        assertEquals(HubDevice("Studio", approved = false), owner.app.device(token))
        val page = owner.get(owner.get("/add-device").headers().firstValue("Location").get())
        assertContains(page.body().withoutTags(), numberOf(link))
        assertContains(owner.get("/").body(), "Waiting for you to approve it")

        val approved = owner.post("/approve-device", "id" to page.deviceId())
        val home = owner.get(approved.headers().firstValue("Location").get()).body()
        assertContains(home, "Studio is connected.")
        assertFalse(numberOf(link) in home.withoutTags())
        assertEquals(HubDevice("Studio", approved = true), owner.app.device(token))
        // A second click, or the Back button.
        val again = owner.post("/approve-device", "id" to page.deviceId())
        assertEquals(409, again.statusCode())
    }

    @Test
    fun `the device that waits for the user is the first in the list`() = withOwner { owner ->
        owner.app.pair(owner.newLink())
        val page = owner.get(owner.get("/add-device").headers().firstValue("Location").get())
        owner.post("/approve-device", "id" to page.deviceId())
        clock.pass(1.minutes)
        owner.app.pair(owner.newLink())
        val home = owner.get("/").body()
        assertTrue(home.indexOf("Waiting for you") in 0..<home.indexOf("Added on"))
    }

    @Test
    fun `a code works once`() = withOwner { owner ->
        val link = owner.newLink()
        owner.app.pair(link)
        assertEquals(PairRefusal.UsedCode, owner.app.refusal(link))
    }

    @Test
    fun `a code ends after 10 minutes and a new one takes its place`() = withOwner { owner ->
        val link = owner.newLink()
        clock.pass(10.minutes - 1.seconds)
        assertEquals(link, owner.newLink())
        clock.pass(1.seconds)
        assertEquals(PairRefusal.ExpiredCode, owner.app.refusal(link))
        assertContains(owner.get("/add-device").body(), "does not work any more")
        val next = owner.newLink()
        assertNotEquals(link.code, next.code)
        owner.app.pair(next)
    }

    @Test
    fun `a wrong code is refused and a restart ends the right one`() {
        lateinit var link: PairingLink
        withOwner { owner ->
            link = owner.newLink()
            val wrong = link.copy(code = "0".repeat(32))
            assertEquals(PairRefusal.UnknownCode, owner.app.refusal(wrong))
        }
        withHub(temp, clock) { hub ->
            assertEquals(PairRefusal.UnknownCode, App(HubClient(hub.port)).refusal(link))
        }
    }

    @Test
    fun `a device that nobody approves is forgotten`() = withOwner { owner ->
        val token = owner.app.pair(owner.newLink()).token
        val id = owner.get("/add-device").headers().firstValue("Location").get()
        assertEquals("waiting", owner.get(id.replace("?", "/state?")).body())
        clock.pass(10.minutes)
        assertNull(owner.app.device(token))
        assertEquals("gone", owner.get(id.replace("?", "/state?")).body())
        assertContains(owner.get(id).body(), "The device was not added")
        assertContains(owner.get("/").body(), "No devices yet")
        assertEquals(
            409,
            owner.post("/approve-device", "id" to id.substringAfter('=')).statusCode(),
        )
        assertNull(owner.app.device(token))
    }

    @Test
    fun `the user can refuse a device and cancel a link`() = withOwner { owner ->
        val token = owner.app.pair(owner.newLink()).token
        val id = owner.get("/add-device").headers().firstValue("Location").get()
        owner.post("/refuse-device", "id" to id.substringAfter('='))
        assertNull(owner.app.device(token))

        val link = owner.newLink()
        owner.post("/add-device/cancel")
        assertEquals(PairRefusal.ExpiredCode, owner.app.refusal(link))
    }

    @Test
    fun `an app can leave and the dashboard can remove it also after a restart`() {
        lateinit var token: String
        withOwner { owner ->
            val first = owner.connect()
            token = owner.connect()
            assertEquals(204, owner.app.leave(first))
            assertNull(owner.app.device(first))
            assertEquals(401, owner.app.leave(first))
        }
        withHub(temp, clock) { hub ->
            val owner = Owner(hub, HubClient(hub.port).signIn(PASSWORD).sessionCookie()!!)
            assertEquals(true, owner.app.device(token)?.approved)
            val path = Regex("""/remove-device\?id=[^"]+""").find(owner.get("/").body())!!.value
            assertContains(owner.get(path).body(), "Remove Studio?")
            assertNotNull(owner.app.device(token))
            owner.post("/remove-device", "id" to path.substringAfter('='))
            assertNull(owner.app.device(token))
        }
    }

    @Test
    fun `the pages for devices need a session and a form of the hub`() = withOwner { owner ->
        val token = owner.app.pair(owner.newLink()).token
        val id = owner.get("/add-device").headers().firstValue("Location").get()
        val stranger = HubClient(owner.hub.port)
        val pages = listOf("/add-device", "/add-device/state", id, id.replace("?", "/state?"))
        (pages + "/remove-device?id=x").forEach {
            assertEquals(303, stranger.get(it).statusCode(), it)
            assertEquals(303, stranger.get(it, "Authorization" to "Bearer $token").statusCode(), it)
        }
        val form = mapOf("id" to id.substringAfter('='))
        listOf("/add-device", "/add-device/cancel", "/approve-device", "/refuse-device").forEach {
            assertEquals(303, stranger.post(it, form).statusCode(), it)
            val cookie = mapOf("Cookie" to owner.cookie)
            assertEquals(403, stranger.post(it, form, cookie, "https://evil.example").statusCode())
        }
        assertEquals(false, owner.app.device(token)?.approved)
    }

    @Test
    fun `a dashboard cookie is not a device token`() = withOwner { owner ->
        val session = owner.cookie.substringAfter('=')
        assertNull(owner.app.device(session))
        val answer = HubClient(owner.hub.port).get(HubDevicePaths.DEVICE, "Cookie" to owner.cookie)
        assertEquals(401, answer.statusCode())
    }

    @Test
    fun `a request that is not one to pair changes nothing`() = withOwner { owner ->
        val link = owner.newLink()
        val client = HubClient(owner.hub.port)
        val long = HubJson.encodeToString(PairRequest(link.code, "x".repeat(9_000), NONCE))
        val nonce = HubJson.encodeToString(PairRequest(link.code, "Studio", "1"))
        listOf("", "{}", "[1", long, nonce).forEach {
            assertEquals(400, client.postJson(HubDevicePaths.PAIR, it).statusCode(), it.take(20))
        }
        owner.app.pair(link)
    }

    @Test
    fun `a name from outside cannot trick the user`() = withOwner { owner ->
        val name = "<b>Mac</b>\u202e\n" + "x".repeat(200)
        owner.app.pair(owner.newLink(), name)
        val page = owner.get("/").body()
        assertFalse("<b>Mac" in page)
        assertFalse('\u202e' in page)
        assertContains(page, "&lt;b&gt;Mac&lt;/b&gt;")
        assertFalse("x".repeat(64) in page)
        assertEquals("Device without a name", cleanDeviceName(" \n\u200b"))
    }

    @Test
    fun `the link has the address of the browser and says when a Mac cannot use it`() =
        withOwner { owner ->
            val far = HubClient(owner.hub.port, "added.example:9000")
            val cookie = "Cookie" to owner.cookie
            far.post("/add-device", emptyMap(), mapOf(cookie))
            val page = far.get("/add-device", cookie).body()
            assertContains(page, "cannot use the address added.example")
            assertEquals("127.0.0.1:9000", page.link().addresses.single().toString())
        }

    @Test
    fun `no file has a code or a token`() {
        val secrets = mutableListOf<String>()
        withOwner { owner ->
            val link = owner.newLink()
            secrets += link.code
            secrets += owner.app.pair(link).token
        }
        val files =
            Files.list(temp.resolve("data")).use { files ->
                files.map(Files::readAllBytes).toList()
            }
        files.forEach { file ->
            secrets.forEach { assertFalse(file.contains(it.encodeToByteArray().toList())) }
        }
    }

    private fun withOwner(test: (Owner) -> Unit) =
        withHub(temp, clock) { hub -> test(Owner(hub, HubClient(hub.port).setUp(hub))) }
}

private const val NONCE = "00112233445566778899aabbccddeeff"

/** The user in a browser, signed in to the dashboard. */
internal class Owner(val hub: Hub, val cookie: String) {
    private val browser = HubClient(hub.port)
    val app = App(browser)

    fun get(path: String) = browser.get(path, "Cookie" to cookie)

    fun post(path: String, vararg form: Pair<String, String>) =
        browser.post(path, form.toMap(), mapOf("Cookie" to cookie))

    fun newLink(): PairingLink {
        assertEquals(303, post("/add-device").statusCode())
        return get("/add-device").body().link()
    }

    /** Pairs a device and approves it. Returns its token. */
    fun connect(): String {
        val token = app.pair(newLink()).token
        val id = get("/add-device").headers().firstValue("Location").get().substringAfter('=')
        post("/approve-device", "id" to id)
        return token
    }
}

/** What Headroom sends. */
internal class App(private val http: HubClient) {
    fun pair(link: PairingLink, name: String = "Studio"): PairAnswer {
        val answer = send(link, name)
        assertEquals(200, answer.statusCode())
        return HubJson.decodeFromString(answer.body())
    }

    fun refusal(link: PairingLink): PairRefusal {
        val answer = send(link, "Studio")
        assertEquals(403, answer.statusCode())
        return HubJson.decodeFromString<PairRefused>(answer.body()).reason
    }

    fun device(token: String): HubDevice? {
        val answer = http.get(HubDevicePaths.DEVICE, "Authorization" to "Bearer $token")
        if (answer.statusCode() == 401) return null
        return HubJson.decodeFromString(answer.body())
    }

    fun leave(token: String): Int =
        http.delete(HubDevicePaths.DEVICE, "Authorization" to "Bearer $token").statusCode()

    private fun send(link: PairingLink, name: String) =
        http.postJson(
            HubDevicePaths.PAIR,
            HubJson.encodeToString(PairRequest(link.code, name, NONCE)),
        )
}

private fun numberOf(link: PairingLink) =
    pairingNumber(link.hubId, link.fingerprint, link.code, NONCE)

private fun String.link(): PairingLink {
    val text = Regex("""id="link"[^>]*value="([^"]*)""").find(this)!!.groupValues[1]
    return assertNotNull(PairingLink.parse(text.replace("&amp;", "&")))
}

private fun HttpResponse<String>.deviceId(): String =
    Regex("""name="id" value="([^"]+)"""").find(body())!!.groupValues[1]
