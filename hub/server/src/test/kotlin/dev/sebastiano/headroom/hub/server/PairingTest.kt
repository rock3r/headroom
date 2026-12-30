package dev.sebastiano.headroom.hub.server

import com.google.zxing.BinaryBitmap
import com.google.zxing.LuminanceSource
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import dev.sebastiano.headroom.hub.protocol.HubDevice
import dev.sebastiano.headroom.hub.protocol.HubDevicePaths
import dev.sebastiano.headroom.hub.protocol.HubJson
import dev.sebastiano.headroom.hub.protocol.NumberAnswer
import dev.sebastiano.headroom.hub.protocol.NumberRequest
import dev.sebastiano.headroom.hub.protocol.PairAnswer
import dev.sebastiano.headroom.hub.protocol.PairRefusal
import dev.sebastiano.headroom.hub.protocol.PairRefused
import dev.sebastiano.headroom.hub.protocol.PairRequest
import dev.sebastiano.headroom.hub.protocol.PairingLink
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Callable
import java.util.concurrent.Executors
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
    fun `the number from the dashboard connects a device`() = withOwner { owner ->
        val link = owner.newLink()
        assertEquals(owner.hub.identity.hubId, link.hubId)
        assertEquals("127.0.0.1:${owner.hub.port}", link.addresses.first().toString())
        val token = owner.app.pair(link).token

        assertEquals(HubDevice("Studio", paired = false), owner.app.device(token))
        val path = owner.waitingPath()
        val number = owner.number()
        assertContains(owner.get("/").body(), "Waiting for its number")

        assertEquals(NumberAnswer(correct = true, triesLeft = 3), owner.app.confirm(token, number))
        assertEquals(HubDevice("Studio", paired = true), owner.app.device(token))
        assertEquals("paired", owner.state(path))
        val home = owner.get(owner.get(path).headers().firstValue("Location").get()).body()
        assertContains(home, "Studio is connected.")
        assertContains(home.withoutTags(), "Last seen just now")
        assertFalse(number in home.withoutTags())
        // The app asks again when it did not get the answer.
        assertEquals(true, owner.app.confirm(token, number)?.correct)
    }

    @Test
    fun `the hub tells nobody the number and makes a new one each time`() = withOwner { owner ->
        val numbers =
            List(3) {
                val answer = owner.app.send(owner.newLink(), "Studio").body()
                val token = HubJson.decodeFromString<PairAnswer>(answer).token
                val number = owner.number()
                assertFalse(number in answer.replace(token, ""))
                owner.app.leave(token)
                number
            }
        assertEquals(3, numbers.distinct().size)
    }

    @Test
    fun `the third wrong number removes the device`() = withOwner { owner ->
        val token = owner.app.pair(owner.newLink()).token
        val path = owner.waitingPath()
        val number = owner.number()
        val wrong = if (number == "000000") "000001" else "000000"
        assertEquals("waiting 0", owner.state(path))
        assertEquals(NumberAnswer(correct = false, triesLeft = 2), owner.app.confirm(token, wrong))
        assertEquals("waiting 1", owner.state(path))
        assertContains(owner.get(path).body(), "Headroom sent a wrong number.")
        assertEquals(NumberAnswer(correct = false, triesLeft = 1), owner.app.confirm(token, ""))
        assertContains(owner.get(path).body(), "You can try one more time.")
        assertEquals(number, owner.number())
        assertEquals(NumberAnswer(correct = false, triesLeft = 0), owner.app.confirm(token, wrong))
        assertEquals("gone", owner.state(path))
        assertNull(owner.app.confirm(token, number))
        assertNull(owner.app.device(token))
    }

    @Test
    fun `many tries at once do not give more tries`() = withOwner { owner ->
        val token = owner.app.pair(owner.newLink()).token
        val number = owner.number()
        val wrong = if (number == "000000") "000001" else "000000"
        val answers =
            Executors.newFixedThreadPool(8).use { pool ->
                pool.invokeAll(List(8) { Callable { owner.app.confirm(token, wrong) } }).map {
                    it.get()
                }
            }
        assertEquals(listOf(0, 1, 2), answers.mapNotNull { it?.triesLeft }.sorted())
        assertNull(owner.app.confirm(token, number))
    }

    @Test
    fun `the device that waits for the user is the first in the list`() = withOwner { owner ->
        owner.connect()
        clock.pass(1.minutes)
        owner.app.pair(owner.newLink())
        val home = owner.get("/").body()
        assertTrue(home.indexOf("Waiting for its number") in 0..<home.indexOf("Last seen"))
    }

    @Test
    fun `the first page leads back to a link that nobody has used`() = withOwner { owner ->
        val before = owner.state("/home?")
        owner.newLink()
        val home = owner.get("/").body()
        assertContains(home, "Waiting for a device")
        assertContains(home, "href=\"/add-device\"")
        assertNotEquals(before, owner.state("/home?"))
        clock.pass(10.minutes)
        assertFalse("Waiting for a device" in owner.get("/").body())
        assertEquals(before, owner.state("/home?"))
    }

    @Test
    fun `two devices never have the same name`() = withOwner { owner ->
        assertEquals("Studio", owner.app.device(owner.connect())?.name)
        assertEquals("Studio 2", owner.app.device(owner.connect())?.name)
        val third = owner.app.pair(owner.newLink())
        assertEquals("Studio 3", third.deviceName)
        assertEquals("Studio 3", owner.app.device(third.token)?.name)
    }

    @Test
    fun `the first page knows when a device was last seen and when the list changes`() =
        withOwner { owner ->
            val empty = owner.state("/home?")
            val token = owner.connect()
            val connected = owner.state("/home?")
            assertNotEquals(empty, connected.lines().first())
            assertTrue(connected.lines().last().endsWith(" 0"))
            clock.pass(125.seconds)
            assertContains(owner.get("/").body().withoutTags(), "Last seen 2 minutes ago")
            val later = owner.state("/home?")
            assertEquals(connected.lines().first(), later.lines().first())
            assertTrue(later.lines().last().endsWith(" 125"))
            owner.app.device(token)
            assertContains(owner.get("/").body().withoutTags(), "Last seen just now")
            owner.app.leave(token)
            assertEquals(empty, owner.state("/home?"))
        }

    @Test
    fun `a time is short and exact`() {
        val times = listOf(0, 59, 60, 3_599, 3_600, 7_200, 86_400, 200_000L)
        assertEquals(
            listOf(
                "just now",
                "just now",
                "1 minute ago",
                "59 minutes ago",
                "1 hour ago",
                "2 hours ago",
                "1 day ago",
                "2 days ago",
            ),
            times.map { agoText(it.toLong()) },
        )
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
    fun `a device without its number is forgotten`() = withOwner { owner ->
        val token = owner.app.pair(owner.newLink()).token
        val id = owner.waitingPath()
        val number = owner.number()
        assertEquals("waiting 0", owner.get(id.replace("?", "/state?")).body())
        clock.pass(10.minutes)
        assertNull(owner.app.device(token))
        assertEquals("gone", owner.get(id.replace("?", "/state?")).body())
        assertContains(owner.get(id).body(), "The device was not added")
        assertContains(
            owner.get("/").body(),
            "Connect a Mac or an Android phone, and Headroom there can use this hub.",
        )
        assertNull(owner.app.confirm(token, number))
    }

    @Test
    fun `the user can refuse a device and cancel a link`() = withOwner { owner ->
        val token = owner.app.pair(owner.newLink()).token
        val id = owner.waitingPath()
        val refused = owner.post("/refuse-device", "id" to id.substringAfter('='))
        val home = owner.get(refused.headers().firstValue("Location").get()).body()
        assertContains(home, "The device was refused.")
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
            assertEquals(true, owner.app.device(token)?.paired)
            val path = Regex("""/remove-device\?id=[^"]+""").find(owner.get("/").body())!!.value
            assertContains(owner.get(path).body(), "Remove Studio 2?")
            assertNotNull(owner.app.device(token))
            owner.post("/remove-device", "id" to path.substringAfter('='))
            assertNull(owner.app.device(token))
        }
    }

    @Test
    fun `the pages for devices need a session and a form of the hub`() = withOwner { owner ->
        val token = owner.app.pair(owner.newLink()).token
        val id = owner.waitingPath()
        val stranger = HubClient(owner.hub.port)
        val pages = listOf("/add-device", "/add-device/state", id, id.replace("?", "/state?"))
        (pages + "/remove-device?id=x" + "/home/state").forEach {
            assertEquals(303, stranger.get(it).statusCode(), it)
            assertEquals(303, stranger.get(it, "Authorization" to "Bearer $token").statusCode(), it)
        }
        val form = mapOf("id" to id.substringAfter('='))
        listOf("/add-device", "/add-device/cancel", "/refuse-device").forEach {
            assertEquals(303, stranger.post(it, form).statusCode(), it)
            val cookie = mapOf("Cookie" to owner.cookie)
            assertEquals(403, stranger.post(it, form, cookie, "https://evil.example").statusCode())
        }
        assertEquals(false, owner.app.device(token)?.paired)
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
        val long = HubJson.encodeToString(PairRequest(link.code, "x".repeat(9_000)))
        listOf("", "{}", "[1", long).forEach {
            assertEquals(400, client.postJson(HubDevicePaths.PAIR, it).statusCode(), it.take(20))
        }
        val token = "Authorization" to "Bearer ${owner.app.pair(link).token}"
        listOf("", "{}", long).forEach {
            assertEquals(400, client.postJson(HubDevicePaths.NUMBER, it, token).statusCode())
        }
        val number = HubJson.encodeToString(NumberRequest("000000"))
        assertEquals(401, client.postJson(HubDevicePaths.NUMBER, number).statusCode())
        assertEquals("waiting 0", owner.state(owner.waitingPath()))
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
    fun `a phone can scan the same link`() = withOwner { owner ->
        val link = owner.newLink()
        val page = owner.get("/add-device").body()
        val size = Regex("""viewBox="0 0 (\d+) """).find(page)!!.groupValues[1].toInt()
        val dark = BitMatrix(size * SCALE)
        val row = Regex("""M(\d+) (\d+)h(\d+)v1h-\d+z""")
        row.findAll(page).forEach {
            val (x, y, width) = it.groupValues.drop(1).map(String::toInt)
            dark.setRegion(x * SCALE, y * SCALE, width * SCALE, SCALE)
        }
        val picture = BinaryBitmap(HybridBinarizer(BitMatrixPicture(dark)))
        assertEquals(link.text, QRCodeReader().decode(picture).text)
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

/** What a camera sees: black and white, one byte for each point. */
private class BitMatrixPicture(private val dark: BitMatrix) :
    LuminanceSource(dark.width, dark.height) {
    override fun getRow(y: Int, row: ByteArray?): ByteArray =
        ByteArray(width) { x -> if (dark[x, y]) 0 else WHITE }

    override fun getMatrix(): ByteArray =
        ByteArray(width * height) { if (dark[it % width, it / width]) 0 else WHITE }
}

private const val SCALE = 4
private const val WHITE: Byte = -1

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

    /** The page with the number of the device that has just used the link. */
    fun waitingPath(): String = get("/add-device").headers().firstValue("Location").get()

    fun number(): String {
        val page = get(waitingPath()).body().withoutTags()
        return Regex("""\b\d{6}\b""").find(page)!!.value
    }

    /** What the page at [path] asks for again and again. */
    fun state(path: String): String = get(path.replace("?", "/state?")).body()

    /** Pairs a device with the number from the dashboard. Returns its token. */
    fun connect(readOnly: Boolean = false): String {
        val token = app.pair(newLink(), readOnly = readOnly).token
        assertEquals(true, app.confirm(token, number())?.correct)
        return token
    }

    /** The IDs of the paired devices, in the order of the dashboard. */
    fun deviceIds(): List<String> =
        Regex("""/remove-device\?id=([^"]+)""").findAll(get("/").body()).toList().map {
            it.groupValues[1]
        }

    fun setReadOnly(id: String, readOnly: Boolean) =
        post("/device-access", "id" to id, "read-only" to "$readOnly")
}

/** What Headroom sends. */
internal class App(private val http: HubClient) {
    fun pair(
        link: PairingLink,
        name: String = "Studio",
        readOnly: Boolean = false,
    ): PairAnswer {
        val answer = send(link, name, readOnly)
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

    fun confirm(token: String, number: String): NumberAnswer? {
        val json = HubJson.encodeToString(NumberRequest(number))
        val answer = http.postJson(HubDevicePaths.NUMBER, json, "Authorization" to "Bearer $token")
        if (answer.statusCode() == 401) return null
        return HubJson.decodeFromString(answer.body())
    }

    fun leave(token: String): Int =
        http.delete(HubDevicePaths.DEVICE, "Authorization" to "Bearer $token").statusCode()

    fun send(link: PairingLink, name: String, readOnly: Boolean = false) =
        http.postJson(
            HubDevicePaths.PAIR,
            HubJson.encodeToString(PairRequest(link.code, name, readOnly)),
        )
}

private fun String.link(): PairingLink {
    val text = Regex("""id="link"[^>]*value="([^"]*)""").find(this)!!.groupValues[1]
    return assertNotNull(PairingLink.parse(text.replace("&amp;", "&")))
}
