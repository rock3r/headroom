package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.auth.CredentialExtras
import dev.sebastiano.headroom.auth.CredentialKind
import dev.sebastiano.headroom.auth.StoredCredential
import dev.sebastiano.headroom.auth.markFor
import dev.sebastiano.headroom.hub.protocol.HubJson
import dev.sebastiano.headroom.hub.protocol.HubMovePaths
import dev.sebastiano.headroom.hub.protocol.HubResetPaths
import dev.sebastiano.headroom.hub.protocol.LiveCapability
import dev.sebastiano.headroom.hub.protocol.MoveAnswer
import dev.sebastiano.headroom.hub.protocol.MoveProblem
import dev.sebastiano.headroom.hub.protocol.MoveRefusal
import dev.sebastiano.headroom.hub.protocol.MoveRequest
import dev.sebastiano.headroom.hub.protocol.MoveState
import dev.sebastiano.headroom.hub.protocol.MovedAccount
import dev.sebastiano.headroom.hub.protocol.MovedPoint
import dev.sebastiano.headroom.hub.protocol.MovedSignIn
import dev.sebastiano.headroom.model.Provider
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import org.junit.jupiter.api.io.TempDir

class MoveApiTest {
    @TempDir lateinit var temp: Path

    @Test
    fun `only a paired device can move accounts`() = withOwner { owner ->
        val waiting = Device(owner, owner.app.pair(owner.newLink()).token)
        val calls =
            listOf(
                "PUT" to HubMovePaths.move(MOVE),
                "GET" to HubMovePaths.move(MOVE),
                "POST" to HubMovePaths.commit(MOVE),
                "POST" to HubMovePaths.abort(MOVE),
                "POST" to HubResetPaths.confirm("a"),
            )
        calls.forEach { (method, path) ->
            assertEquals(401, Device(owner, "wrong").send(method, path).statusCode(), path)
            assertEquals(403, waiting.send(method, path).statusCode(), path)
        }
    }

    @Test
    fun `a device moves its accounts and the user confirms the resets`() = withOwner { owner ->
        val device = Device(owner, owner.connect())
        val other = Device(owner, owner.connect())
        assertEquals(404, device.send("GET", HubMovePaths.move(MOVE)).statusCode())
        assertEquals(400, device.send("PUT", HubMovePaths.move("a.b"), json()).statusCode())
        assertEquals(400, device.send("PUT", HubMovePaths.move(MOVE)).statusCode())

        val prepared = device.send("PUT", HubMovePaths.move(MOVE), json()).answer()
        assertEquals(MoveState.Prepared, prepared.state)
        assertEquals(3_000, prepared.receipts.single().points)
        assertEquals(404, other.send("GET", HubMovePaths.move(MOVE)).statusCode())
        val changed = device.send("PUT", HubMovePaths.move(MOVE), json("Other"))
        assertEquals(409, changed.statusCode())
        assertEquals(
            MoveRefusal(MoveProblem.OtherContent),
            HubJson.decodeFromString<MoveRefusal>(changed.body()),
        )

        val committed = device.send("POST", HubMovePaths.commit(MOVE)).answer()
        assertEquals(MoveState.Committed, committed.state)
        assertEquals(committed, device.send("POST", HubMovePaths.abort(MOVE)).answer())
        val id = committed.receipts.single().hubId!!

        owner.stream(device.token).use { stream ->
            // The user can confirm once the hub has read the resets.
            val state = stream.next { state ->
                state.accounts.any { LiveCapability.CONFIRM_RESETS in it.can }
            }
            assertContains(state.can, LiveCapability.MOVE_ACCOUNTS)
            assertTrue(state.accounts.single().needsCheck)
            assertContains(owner.get("/").body(), NOTICE)
            assertEquals(204, device.send("POST", HubResetPaths.confirm(id)).statusCode())
            val after = stream.next { !it.accounts.single().needsCheck }.accounts.single()
            assertFalse(LiveCapability.CONFIRM_RESETS in after.can)
            assertFalse(NOTICE in owner.get("/").body())
        }
    }

    @Test
    fun `a device can recognise its own account, and a read-only one gets no mark`() =
        withOwner { owner ->
            val device = Device(owner, owner.connect())
            device.send("PUT", HubMovePaths.move(MOVE), json()).answer()
            device.send("POST", HubMovePaths.commit(MOVE)).answer()
            owner.stream(device.token).use { stream ->
                val state = stream.next { it.accounts.isNotEmpty() }
                val own =
                    StoredCredential(
                        Provider.Claude,
                        "mac-1",
                        CredentialKind.OAuth,
                        "newer",
                        refreshToken = null,
                        expiresAt = null,
                        providerAccountId = "user-1",
                        extras = mapOf(CredentialExtras.CLAUDE_ORGANIZATION_ID to "org-1"),
                    )
                assertEquals(own.markFor(owner.hub.identity.hubId), state.accounts.single().mark)
            }
            val display = owner.connect(readOnly = true)
            owner.stream(display).use { stream ->
                assertNull(stream.next { it.accounts.isNotEmpty() }.accounts.single().mark)
            }
        }

    @Test
    fun `the user confirms the resets in the dashboard`() = withOwner { owner ->
        val device = Device(owner, owner.connect())
        device.send("PUT", HubMovePaths.move(MOVE), json()).answer()
        assertEquals(303, owner.get(DashboardAccounts.CHECK).statusCode())
        val id = device.send("POST", HubMovePaths.commit(MOVE)).answer().receipts.single().hubId!!
        // It comes once the hub has read the resets.
        val end = System.nanoTime() + 10.seconds.inWholeNanoseconds
        while (NOTICE !in owner.get("/").body() && System.nanoTime() < end) Thread.sleep(20)
        assertContains(owner.get("/").body(), "href=\"${DashboardAccounts.CHECK}\"")
        val page = owner.get(DashboardAccounts.CHECK).body()
        assertContains(page, "mac@example.com")
        assertEquals(303, owner.post(DashboardAccounts.CHECKED, "id" to "other").statusCode())
        assertContains(owner.get("/").body(), NOTICE)
        assertEquals(303, owner.post(DashboardAccounts.CHECKED, "id" to id).statusCode())
        assertFalse(NOTICE in owner.get("/").body())
    }

    @Test
    fun `no sign-in of a move is on the disk in clear text`() = withOwner { owner ->
        val device = Device(owner, owner.connect())
        device.send("PUT", HubMovePaths.move(MOVE), json()).answer()
        device.send("POST", HubMovePaths.commit(MOVE)).answer()
        val files =
            Files.walk(temp.resolve("data")).use { it.filter(Files::isRegularFile).toList() }
        assertTrue(files.isNotEmpty())
        files.forEach { file ->
            assertFalse(SECRET in String(Files.readAllBytes(file), Charsets.ISO_8859_1), "$file")
        }
    }

    private fun json(label: String = "mac@example.com"): String {
        val signIn =
            MovedSignIn(
                MovedSignIn.OAUTH,
                SECRET,
                "$SECRET-refresh",
                providerAccountId = "user-1",
                extras = mapOf(CredentialExtras.CLAUDE_ORGANIZATION_ID to "org-1"),
            )
        val points = List(3_000) { MovedPoint("weekly", it.toLong(), 1.0) }
        val account = MovedAccount("mac-1", "claude", label, signIn, points = points)
        return HubJson.encodeToString(MoveRequest(listOf(account)))
    }

    private fun HttpResponse<String>.answer(): MoveAnswer {
        assertEquals(200, statusCode(), body())
        return HubJson.decodeFromString(body())
    }

    private fun withOwner(test: (Owner) -> Unit) =
        withHub(temp, providers = FakeProviders().access) { hub ->
            test(Owner(hub, HubClient(hub.port).setUp(hub)))
        }

    private companion object {
        const val MOVE = "11111111-2222-3333-4444-555555555555"
        const val SECRET = "fake-secret-of-a-moved-account"
        const val NOTICE = "You moved an account to this hub"
    }
}
