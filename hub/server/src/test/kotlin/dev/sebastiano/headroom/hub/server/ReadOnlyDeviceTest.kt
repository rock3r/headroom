package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.HubDevice
import dev.sebastiano.headroom.hub.protocol.HubJson
import dev.sebastiano.headroom.hub.protocol.HubLivePaths
import dev.sebastiano.headroom.hub.protocol.HubMovePaths
import dev.sebastiano.headroom.hub.protocol.HubNoticePaths
import dev.sebastiano.headroom.hub.protocol.HubProtocol
import dev.sebastiano.headroom.hub.protocol.HubResetPaths
import dev.sebastiano.headroom.hub.protocol.HubSignInPaths
import dev.sebastiano.headroom.hub.protocol.SettingsChange
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

/** A device such as a small display, which must not be able to change anything. */
class ReadOnlyDeviceTest {
    @TempDir lateinit var temp: Path

    @Test
    fun `a read-only device sees everything and changes nothing`() = withOwner { owner ->
        val token = owner.connect(readOnly = true)
        assertEquals(HubDevice("Studio", paired = true, readOnly = true), owner.app.device(token))
        owner.addKey(API_KEY)
        owner.stream(token).use { stream ->
            val state = stream.next { it.accounts.singleOrNull()?.quota != null }
            assertEquals(emptySet(), state.can)
            assertEquals(emptySet(), state.accounts.single().can)

            val account = state.accounts.single().id
            val usage = HubLivePaths.history(account) + "?${HubLivePaths.WINDOW}=x"
            assertEquals(200, owner.call(token, "GET", usage))
            assertEquals(200, owner.call(token, "GET", HubNoticePaths.NOTICES + "?after=0"))
            assertEquals(200, owner.call(token, "GET", HubProtocol.UPDATE_PATH))
            changes(account).forEach { (method, path) ->
                assertEquals(403, owner.call(token, method, path), "$method $path")
            }
        }
        assertTrue("Remove" in owner.get("/").body())
        // It can always leave.
        assertEquals(204, owner.app.leave(token))
    }

    @Test
    fun `the user changes at any time what a device may do`() = withOwner { owner ->
        val token = owner.connect()
        val id = owner.deviceIds().single()
        owner.addKey(API_KEY)
        owner.stream(token).use { stream ->
            val before = stream.next { it.accounts.singleOrNull()?.quota != null }
            assertContains(before.can, "changeSettings")
            assertFalse("Read-only" in owner.get("/").body())
            val list = owner.get("/home/state").body()

            assertContains(owner.get("/device-access?id=$id").body(), "Make Studio read-only?")
            assertEquals(303, owner.setReadOnly(id, readOnly = true).statusCode())
            // The open stream says so at once.
            val after = stream.next { it.can.isEmpty() }
            assertEquals(emptySet(), after.accounts.single().can)
            assertEquals(403, owner.call(token, "PATCH", HubLivePaths.SETTINGS, SETTINGS))
            assertContains(owner.get("/").body(), "Read-only")
            assertTrue(list != owner.get("/home/state").body())

            assertContains(owner.get("/device-access?id=$id").body(), "Let Studio make changes?")
            owner.setReadOnly(id, readOnly = false)
            stream.next { it.can == before.can }
            assertEquals(204, owner.call(token, "PATCH", HubLivePaths.SETTINGS, SETTINGS))
        }
    }

    @Test
    fun `the page with the number says that a device can only read`() = withOwner { owner ->
        owner.app.pair(owner.newLink(), "Dial", readOnly = true)
        assertContains(owner.get(owner.waitingPath()).body(), "It can see your limits")
        owner.post("/refuse-device", "id" to owner.waitingPath().substringAfter('='))
        owner.app.pair(owner.newLink(), "Studio")
        assertFalse("It can see your limits" in owner.get(owner.waitingPath()).body())
    }

    @Test
    fun `only the user in the dashboard gives a device more`() = withOwner { owner ->
        val token = owner.connect(readOnly = true)
        val form = mapOf("id" to owner.deviceIds().single(), "read-only" to "false")
        val stranger = HubClient(owner.hub.port)
        val bearer = mapOf("Authorization" to "Bearer $token")
        val cookie = mapOf("Cookie" to owner.cookie)
        assertEquals(303, stranger.get("/device-access?id=x").statusCode())
        stranger.post("/device-access", form)
        stranger.post("/device-access", form, bearer)
        val foreign = stranger.post("/device-access", form, cookie, "https://evil.example")
        assertEquals(403, foreign.statusCode())
        // A form that does not say which one it wants changes nothing.
        owner.post("/device-access", "id" to form.getValue("id"))
        assertEquals(true, owner.app.device(token)?.readOnly)
    }

    private fun changes(account: String) =
        listOf(
            "POST" to HubLivePaths.REFRESH,
            "PUT" to HubLivePaths.ORDER,
            "PATCH" to HubLivePaths.SETTINGS,
            "PATCH" to HubLivePaths.account(account),
            "DELETE" to HubLivePaths.account(account),
            "PUT" to HubResetPaths.attempt(account, KEY),
            "POST" to HubResetPaths.check(account, KEY),
            "POST" to HubResetPaths.retry(account, KEY),
            "POST" to HubResetPaths.close(account, KEY),
            "PUT" to HubResetPaths.ask(account, KEY),
            "POST" to HubResetPaths.confirm(account),
            "POST" to HubSignInPaths.SIGN_INS,
            "GET" to HubSignInPaths.signIn("x"),
            "DELETE" to HubSignInPaths.signIn("x"),
            "POST" to HubSignInPaths.proof("x"),
            "POST" to HubSignInPaths.choice("x"),
            "PUT" to HubMovePaths.move("x"),
            "GET" to HubMovePaths.move("x"),
            "POST" to HubMovePaths.commit("x"),
            "POST" to HubMovePaths.abort("x"),
            "POST" to HubProtocol.UPDATE_PATH,
        )

    private fun Owner.call(token: String, method: String, path: String, json: String = "{}"): Int =
        HubClient(hub.port)
            .sendJson(method, path, json, "Authorization" to "Bearer $token")
            .statusCode()

    private fun withOwner(test: (Owner) -> Unit) =
        withHub(temp, providers = FakeProviders().access) { hub ->
            test(Owner(hub, HubClient(hub.port).setUp(hub)))
        }

    private companion object {
        const val KEY = "0123456789abcdef0123456789abcdef"
        val SETTINGS = HubJson.encodeToString(SettingsChange(syncMinutes = 30))
    }
}
