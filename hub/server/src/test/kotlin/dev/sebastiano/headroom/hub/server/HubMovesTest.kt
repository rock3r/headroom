package dev.sebastiano.headroom.hub.server

import androidx.room3.withWriteTransaction
import dev.sebastiano.headroom.auth.ZCodeCredential
import dev.sebastiano.headroom.data.db.AccountEntity
import dev.sebastiano.headroom.hub.protocol.LiveAttemptAction
import dev.sebastiano.headroom.hub.protocol.LiveAttemptState
import dev.sebastiano.headroom.hub.protocol.LiveSettings
import dev.sebastiano.headroom.hub.protocol.MoveAnswer
import dev.sebastiano.headroom.hub.protocol.MoveProblem
import dev.sebastiano.headroom.hub.protocol.MoveReceipt
import dev.sebastiano.headroom.hub.protocol.MoveRefusal
import dev.sebastiano.headroom.hub.protocol.MoveRequest
import dev.sebastiano.headroom.hub.protocol.MoveState
import dev.sebastiano.headroom.hub.protocol.MovedAccount
import dev.sebastiano.headroom.hub.protocol.MovedAttempt
import dev.sebastiano.headroom.hub.protocol.MovedEvent
import dev.sebastiano.headroom.hub.protocol.MovedPoint
import dev.sebastiano.headroom.hub.protocol.MovedSignIn
import dev.sebastiano.headroom.hub.protocol.ResetRefusalReason
import dev.sebastiano.headroom.hub.protocol.SignInRequest
import dev.sebastiano.headroom.hub.protocol.UseReset
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.ResetEventKind
import dev.sebastiano.headroom.model.ResetUseSource
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir

@OptIn(ExperimentalCoroutinesApi::class)
class HubMovesTest {
    @TempDir lateinit var folder: Path

    @Test
    fun `a prepared move is encrypted and does nothing`() = hub {
        val moved = account().copy(points = listOf(point(1)), attempts = listOf(attempt()))
        val receipt = MoveReceipt("mac-1", points = 1, attempts = 1)
        assertEquals(MoveAnswer(MoveState.Prepared, listOf(receipt)), prepare(moved))
        assertEquals(MoveState.Prepared, find()?.state)
        assertTrue(accounts.list().isEmpty())
        assertTrue(claude.fetches.isEmpty())
        val sealed = assertNotNull(sealed())
        assertFalse("move-access" in sealed.decodeToString())
    }

    @Test
    fun `a committed move brings the sign-in and the history`() = hub {
        val moved =
            account()
                .copy(
                    nickname = "Work",
                    points = listOf(point(1), point(2)),
                    events = listOf(event(key = "attempt-key-0000001")),
                )
        prepare(moved)
        val answer = commit()
        assertEquals(MoveState.Committed, answer.state)
        val receipt = answer.receipts.single()
        val id = assertNotNull(receipt.hubId)
        assertNotEquals("mac-1", id)
        assertEquals(MoveReceipt("mac-1", points = 2, events = 1, hubId = id), receipt)

        val credential = assertNotNull(accounts.tokens.load(id))
        assertEquals("move-access", credential.accessToken)
        assertEquals("move-refresh", credential.refreshToken)
        assertEquals(id, credential.accountId)
        val account = accounts.list().single().state.account
        assertEquals("Work", account.nickname)
        assertEquals("mac@example.com", account.label)
        assertEquals(setOf("move-access"), claude.fetches.map { it.second }.toSet())
        assertEquals(2, accounts.repository.history(id, "weekly").first().size)
        assertEquals(ResetUseSource.Headroom, database.events(::now).single().source)
        assertNull(sealed())
    }

    @Test
    fun `every call can be repeated`() = hub {
        val first = prepare(account())
        assertEquals(first, prepare(account()))
        val committed = commit()
        assertEquals(committed, commit())
        assertEquals(committed, find())
        assertEquals(committed, abort())
        assertEquals(committed, prepare(account()))
        assertEquals(1, accounts.list().size)
    }

    @Test
    fun `the content of a move cannot change`() = hub {
        prepare(account())
        assertRefused(MoveProblem.OtherContent, null, account().copy(label = "other"))
        commit()
        assertRefused(MoveProblem.OtherContent, null, account().copy(label = "other"))
    }

    @Test
    fun `an aborted move never comes back`() = hub {
        prepare(account())
        assertEquals(MoveAnswer(MoveState.Aborted), abort())
        assertNull(sealed())
        assertEquals(MoveAnswer(MoveState.Aborted), commit())
        assertEquals(MoveAnswer(MoveState.Aborted), prepare(account()))
        assertTrue(accounts.list().isEmpty())
    }

    @Test
    fun `a move that is aborted before it arrives cannot start`() = hub {
        assertEquals(MoveReply.Unknown, accounts.moves.commit(MAC, MOVE))
        assertEquals(MoveAnswer(MoveState.Aborted), abort())
        assertEquals(MoveAnswer(MoveState.Aborted), prepare(account()))
        assertNull(sealed())
    }

    @Test
    fun `only the device that prepared a move can see or end it`() = hub {
        prepare(account())
        val moves = accounts.moves
        assertEquals(MoveReply.Unknown, moves.find(PHONE, MOVE))
        assertEquals(MoveReply.Unknown, moves.commit(PHONE, MOVE))
        assertEquals(MoveReply.Unknown, moves.abort(PHONE, MOVE))
        val request = MoveRequest(listOf(account()))
        assertEquals(MoveReply.Unknown, moves.prepare(PHONE, MOVE, request))
        assertEquals(MoveState.Prepared, find()?.state)
    }

    @Test
    fun `a prepared move ends after 24 hours`() = hub {
        prepare(account())
        pass(24.hours - 1.seconds)
        assertEquals(MoveState.Prepared, find()?.state)
        pass(2.minutes)
        assertNull(sealed())
        assertEquals(MoveAnswer(MoveState.Aborted), commit())
    }

    @Test
    fun `a prepared move ends when its device is removed`() = hub {
        prepare(account())
        database.deviceDao().delete(MAC)
        assertEquals(MoveAnswer(MoveState.Aborted), commit())
        assertTrue(accounts.list().isEmpty())
        pass(2.minutes)
        assertNull(sealed())
    }

    @Test
    fun `a device cannot be removed in the middle of a commit`() = hub {
        prepare(account())
        val held = CompletableDeferred<Unit>()
        // Both the commit and the removal wait for the database, in this order.
        val before = scope.async { database.withWriteTransaction { held.await() } }
        val commit = scope.async { accounts.moves.commit(MAC, MOVE) }
        val removal = scope.async {
            database.withWriteTransaction {
                database.deviceDao().delete(MAC)
                database.moveDao().byId(MOVE)?.state
            }
        }
        pass(1.seconds)
        held.complete(Unit)
        before.await()
        assertEquals(MoveState.Committed, assertIs<MoveReply.Answer>(commit.await()).answer.state)
        assertEquals(MoveState.Committed, removal.await())
    }

    @Test
    fun `a restart changes nothing`() = hub {
        prepare(account())
        restart()
        assertEquals(MoveState.Prepared, find()?.state)
        val committed = commit()
        restart()
        assertEquals(committed, commit())
        assertEquals(1, accounts.list().size)
    }

    @Test
    fun `the hub takes over all accounts or none`() = hub {
        addHubAccount()
        val running = CompletableDeferred<Unit>()
        resets.beforeSend = { running.await() }
        val twin = account(owner = HUB_OWNER).copy(id = "mac-2")
        prepare(account(), twin)
        val use = scope.async { useReset() }
        pass(1.seconds)
        assertEquals(
            MoveReply.Refused(MoveRefusal(MoveProblem.Busy, "mac-2")),
            accounts.moves.commit(MAC, MOVE),
        )
        assertEquals(1, accounts.list().size)
        assertEquals(MoveState.Prepared, find()?.state)
        running.complete(Unit)
        use.await()
        assertEquals(MoveState.Committed, commit().state)
        assertEquals(2, accounts.list().size)
    }

    @Test
    fun `an account that the hub has keeps its own sign-in`() = hub {
        addHubAccount()
        prepare(account(owner = HUB_OWNER).copy(points = listOf(point(1), point(2))))
        val receipt = commit().receipts.single()
        assertEquals(ACCOUNT, receipt.hubId)
        assertTrue(receipt.hadSignIn)
        assertEquals("access-1", accounts.tokens.load(ACCOUNT)?.accessToken)
        assertEquals(1, accounts.list().size)
        assertEquals(2, accounts.repository.history(ACCOUNT, "weekly").first().size)
    }

    @Test
    fun `the same subscription twice cannot move`() = hub {
        assertRefused(MoveProblem.SameTwice, "mac-2", account(), account().copy(id = "mac-2"))
        assertRefused(MoveProblem.SameTwice, "mac-1", account(), account(owner = "other"))
    }

    @Test
    fun `what the hub cannot read cannot move`() = hub {
        val signIn = account().signIn
        val link = mapOf(SignInRequest.ZCODE to signIn)
        listOf(
                account().copy(provider = "new"),
                account().copy(signIn = signIn.copy(kind = "new")),
                account().copy(links = link),
                account().copy(attempts = listOf(attempt().copy(state = "new"))),
                account().copy(attempts = listOf(attempt().copy(key = "a/b"))),
                account().copy(events = listOf(event().copy(kind = "new"))),
            )
            .forEach { assertRefused(MoveProblem.Unreadable, "mac-1", it) }
        assertNull(find())
    }

    @Test
    fun `the hub uses no resets of an account that it may have already`() = hub {
        addHubAccount()
        prepare(account(owner = null))
        assertTrue(commit().receipts.single().isUnsure)
        assertEquals(1, accounts.list().count { it.isUnsure })
    }

    @Test
    fun `an open attempt stays open and stops all others`() = hub {
        prepare(account().copy(attempts = listOf(attempt())))
        val id = assertNotNull(commit().receipts.single().hubId)
        pass(1.seconds)
        val moved = shown(id)
        assertNull(moved.resets.tickets[POOL])
        val open = moved.resets.attempts.single()
        assertEquals(LiveAttemptState.Unconfirmed, open.state)
        assertEquals(EXPIRY, open.expiry)
        accounts.resets.settle(id, open.attemptKey, LiveAttemptAction.CLOSE)
        assertNotNull(shown(id).resets.tickets[POOL])
    }

    @Test
    fun `an old attempt without its reset can only be closed`() = hub {
        val old = attempt().copy(targetId = null, expiresAt = null, availableBefore = null)
        prepare(account().copy(attempts = listOf(old)))
        val id = assertNotNull(commit().receipts.single().hubId)
        val open = shown(id).resets.attempts.single()
        assertEquals(setOf(LiveAttemptAction.CLOSE), open.actions)
        val closed = accounts.resets.settle(id, open.attemptKey, LiveAttemptAction.CLOSE)
        assertEquals(LiveAttemptState.Closed, assertIs<ResetReply.Attempt>(closed).attempt.state)
    }

    @Test
    fun `a reset that the app has handled is not used again`() = hub {
        val handled = attempt().copy(state = MovedAttempt.USED, isAutomatic = true)
        resets.resets = mapOf("a" to EXPIRY, "b" to EXPIRY)
        prepare(account().copy(attempts = listOf(handled), needsCheck = false))
        commit()
        pass(1.days)
        assertTrue(resets.sent.isEmpty())
        // The app has told the user already.
        assertTrue(accounts.notices.after(0).notices.isEmpty())
    }

    @Test
    fun `a moved account gets automatic use`() = hub {
        prepare(account().copy(needsCheck = false))
        commit()
        pass(1.days)
        assertEquals(1, resets.sent.size)
    }

    @Test
    fun `an account that needs a check gets no automatic use before it`() = hub {
        prepare(account().copy(attempts = listOf(attempt().copy(isAutomatic = true))))
        val id = assertNotNull(commit().receipts.single().hubId)
        assertTrue(shown(id).needsCheck)
        pass(1.days - 10.minutes)
        assertTrue(resets.sent.isEmpty())
        accounts.confirmResets(id)
        assertFalse(shown(id).needsCheck)
        pass(5.minutes)
        assertEquals(1, resets.sent.size)
    }

    @Test
    fun `an account of the hub needs a check too when the app says so`() = hub {
        addHubAccount()
        prepare(account(owner = HUB_OWNER))
        commit()
        assertTrue(shown(ACCOUNT).needsCheck)
        pass(1.days)
        assertTrue(resets.sent.isEmpty())
    }

    @Test
    fun `a move that ends while the hub prepares automatic use still counts`() = hub {
        addHubAccount()
        val handled = attempt().copy(state = MovedAttempt.CLOSED, isAutomatic = true)
        val moved = account(owner = HUB_OWNER).copy(attempts = listOf(handled), needsCheck = false)
        assertNothingUsedAfterLateMove(moved)
    }

    @Test
    fun `an account that needs a check since a moment ago gets no automatic use`() = hub {
        addHubAccount()
        assertNothingUsedAfterLateMove(account(owner = HUB_OWNER))
    }

    @Test
    fun `an attempt is not sent again by itself before the check`() = hub {
        prepare(account().copy(attempts = listOf(attempt().copy(isAutomatic = true))))
        val id = assertNotNull(commit().receipts.single().hubId)
        val clock =
            object : Clock {
                override fun now(): Instant = this@hub.now()
            }
        // As the hub does it when it has looked at the account right before the move ended.
        val limit = SendLimit(EXPIRY, clock, isWanted = { true })
        val key = attempt().key
        val reply = accounts.resets.settle(id, key, LiveAttemptAction.RETRY, limit)
        assertEquals(ResetReply.Refused(ResetRefusalReason.NotPossible), reply)
        assertTrue(resets.sent.isEmpty())
        // The user can still do it.
        accounts.resets.settle(id, key, LiveAttemptAction.RETRY)
        assertEquals(1, resets.sent.size)
    }

    /** The move ends when the hub has chosen to use the reset, and syncs a last time. */
    private suspend fun Fixture.assertNothingUsedAfterLateMove(moved: MovedAccount) {
        pass(1.days - 16.minutes)
        assertTrue(resets.sent.isEmpty())
        val before = claude.fetches.size
        val synced = CompletableDeferred<Unit>()
        val answer = claude.answer
        claude.answer = {
            synced.await()
            answer()
        }
        pass(2.minutes)
        assertTrue(claude.fetches.size > before)
        prepare(moved)
        commit()
        synced.complete(Unit)
        pass(20.minutes)
        assertTrue(resets.sent.isEmpty())
    }

    @Test
    fun `a use that both sides know is one event`() = hub {
        addHubAccount()
        val key = "attempt-key-0000001"
        useReset(key)
        val own = database.events(::now).single()
        val at = own.at.toEpochMilliseconds()
        val expiresAt = own.expiresAt?.toEpochMilliseconds()
        val same = event(key = key).copy(at = at, expiresAt = expiresAt)
        // A sync of the app found the use of the hub, without its key.
        val seen = same.copy(at = at + 5_000, attemptKey = null, isFromHeadroom = false)
        val other = seen.copy(expiresAt = at + 1)
        prepare(account(owner = HUB_OWNER).copy(events = listOf(same, seen, other)))
        commit()
        assertEquals(
            listOf(ResetUseSource.Headroom, ResetUseSource.Elsewhere),
            database.events(::now).map { it.source },
        )
    }

    @Test
    fun `a use in the app takes the place of what a sync of the hub found`() = hub {
        addHubAccount()
        pass(1.minutes)
        resets.used += "soon"
        accounts.repository.refresh(ACCOUNT)
        assertEquals(ResetUseSource.Elsewhere, database.events(::now).single().source)
        val used =
            event(key = "attempt-key-0000001")
                .copy(at = START.toEpochMilliseconds() + 1, isSettled = false)
        prepare(account(owner = HUB_OWNER).copy(events = listOf(used)))
        commit()
        val event = database.events(::now).single()
        assertEquals(ResetUseSource.Headroom, event.source)
        assertEquals(ResetEventKind.Used, event.kind)
        assertEquals(START + 1.milliseconds, event.at)
        assertTrue(database.quotaDao().pendingRedeems(ACCOUNT).isEmpty())
    }

    @Test
    fun `a second sign-in moves with its account`() =
        hub(Provider.ZAi) {
            prepare(zCodeAccount("z-1"))
            val receipt = commit().receipts.single()
            val id = assertNotNull(receipt.hubId)
            assertEquals(setOf(SignInRequest.ZCODE), receipt.links)
            assertTrue(receipt.keptLinks.isEmpty())
            val linked = accounts.tokens.load(ZCodeCredential.idFor(id))
            assertEquals("link-access", linked?.accessToken)
        }

    @Test
    fun `the hub keeps its own second sign-in`() =
        hub(Provider.ZAi) {
            addHubAccount()
            prepare(zCodeAccount("z-1", HUB_OWNER))
            assertTrue(commit().receipts.single().keptLinks.isEmpty())

            val other = zCodeAccount("z-2", HUB_OWNER)
            assertEquals(MoveState.Prepared, prepare(other, id = "second").state)
            val receipt = commit("second").receipts.single()
            assertEquals(setOf(SignInRequest.ZCODE), receipt.keptLinks)

            val open = other.copy(attempts = listOf(attempt()))
            val refused = accounts.moves.prepare(MAC, "third", MoveRequest(listOf(open)))
            assertEquals(MoveReply.Refused(MoveRefusal(MoveProblem.OtherLink, "mac-1")), refused)
        }

    @Test
    fun `another Cursor sign-in does not stop an account with an open attempt`() =
        hub(Provider.Grok) {
            addHubAccount()
            val signIn = account(HUB_OWNER).signIn
            val grok = account(HUB_OWNER).copy(provider = Provider.Grok.id)
            val cursor = SignInRequest.CURSOR
            prepare(grok.copy(links = mapOf(cursor to signIn.copy(providerAccountId = "c-1"))))
            commit()
            val other = mapOf(cursor to signIn.copy(providerAccountId = "c-2"))
            prepare(grok.copy(links = other, attempts = listOf(attempt())), id = "second")
            assertEquals(setOf(cursor), commit("second").receipts.single().keptLinks)
        }

    private fun account(owner: String? = "mac-owner") =
        MovedAccount(
            id = "mac-1",
            provider = Provider.Codex.id,
            label = "mac@example.com",
            signIn =
                MovedSignIn(
                    kind = MovedSignIn.OAUTH,
                    accessToken = "move-access",
                    refreshToken = "move-refresh",
                    providerAccountId = owner,
                ),
        )

    private fun zCodeAccount(link: String, owner: String = "mac-owner"): MovedAccount {
        val signIn = account(owner).signIn
        val linked = signIn.copy(accessToken = "link-access", providerAccountId = link)
        return account(owner)
            .copy(provider = Provider.ZAi.id, links = mapOf(SignInRequest.ZCODE to linked))
    }

    private fun point(at: Long) = MovedPoint("weekly", START.toEpochMilliseconds() - at, 10.0)

    private fun event(key: String? = null) =
        MovedEvent(
            poolId = POOL,
            poolLabel = "Reset",
            kind = MovedEvent.USED,
            at = START.toEpochMilliseconds(),
            expiresAt = EXPIRY.toEpochMilliseconds(),
            isFromHeadroom = key != null,
            attemptKey = key,
        )

    private fun attempt() =
        MovedAttempt(
            key = "attempt-key-0000001",
            poolId = POOL,
            at = START.toEpochMilliseconds(),
            state = MovedAttempt.OPEN,
            targetId = "soon",
            expiresAt = EXPIRY.toEpochMilliseconds(),
            availableBefore = 2,
        )

    private fun hub(provider: Provider = Provider.Codex, test: suspend Fixture.() -> Unit) =
        runTest {
            val database = HubDatabase.open(folder, UnconfinedTestDispatcher(testScheduler))
            val fixture = Fixture(this, database, provider)
            try {
                listOf(MAC, PHONE).forEach { database.deviceDao().insert(device(it)) }
                fixture.accounts.start()
                fixture.test()
            } finally {
                fixture.accounts.stop()
                database.close()
            }
        }

    private fun device(id: String) =
        DeviceEntity(id = id, name = id, tokenHash = id, number = null, addedAt = 0, seenAt = 0)

    private class Fixture(
        val scope: TestScope,
        val database: HubDatabase,
        private val provider: Provider,
    ) {
        val resets =
            FakeResets(provider).apply {
                resets = mapOf("soon" to EXPIRY, "later" to START + 9.days)
                date = ::now
                time = scope.testScheduler.timeSource
            }
        val claude = FakeClaude(::now, provider)
        var accounts = open()
            private set

        fun now(): Instant = START + scope.currentTime.milliseconds

        private fun open() =
            HubAccounts(
                database,
                SecretBox(ByteArray(MASTER_KEY_BYTES)),
                claude.access(resets.clients),
                MutableStateFlow(
                    LiveSettings(
                        syncMinutes = 15,
                        keepLongHistory = true,
                        useResetsMinutes = 15,
                    ),
                ),
                object : Clock {
                    override fun now(): Instant = this@Fixture.now()
                },
                UnconfinedTestDispatcher(scope.testScheduler),
            )

        suspend fun restart() {
            accounts.stop()
            accounts = open()
            accounts.start()
        }

        suspend fun addHubAccount() {
            val credential = credential().copy(provider = provider, providerAccountId = HUB_OWNER)
            val box = SecretBox(ByteArray(MASTER_KEY_BYTES))
            val tokens = accounts.tokens
            database
                .accountOrderDao()
                .insertAccountLast(
                    AccountEntity(ACCOUNT, provider.id, "hub@example.com", null, null, null),
                )
            val identity = box.fingerprint("${provider.id}\naccount\n$HUB_OWNER")
            database
                .credentialDao()
                .upsert(
                    CredentialEntity(ACCOUNT, 1, tokens.seal(credential, 1), identity = identity),
                )
            accounts.repository.refresh(ACCOUNT)
            pass(1.seconds)
        }

        suspend fun useReset(key: String = "hub-attempt-000001"): ResetReply {
            val ticket = assertNotNull(shown(ACCOUNT).resets.tickets[POOL])
            val request = UseReset(POOL, ticket.id)
            return accounts.resets.use(ACCOUNT, key, request)
        }

        suspend fun prepare(vararg moved: MovedAccount, id: String = MOVE): MoveAnswer =
            assertIs<MoveReply.Answer>(
                    accounts.moves.prepare(MAC, id, MoveRequest(moved.toList())),
                )
                .answer

        suspend fun commit(id: String = MOVE): MoveAnswer =
            assertIs<MoveReply.Answer>(accounts.moves.commit(MAC, id)).answer.also {
                scope.testScheduler.runCurrent()
            }

        suspend fun abort(): MoveAnswer =
            assertIs<MoveReply.Answer>(accounts.moves.abort(MAC, MOVE)).answer

        suspend fun find(): MoveAnswer? =
            (accounts.moves.find(MAC, MOVE) as? MoveReply.Answer)?.answer

        suspend fun assertRefused(
            problem: MoveProblem,
            accountId: String?,
            vararg moved: MovedAccount,
        ) =
            assertEquals(
                MoveReply.Refused(MoveRefusal(problem, accountId)),
                accounts.moves.prepare(MAC, MOVE, MoveRequest(moved.toList())),
            )

        suspend fun sealed(): ByteArray? = database.hubDao().secret(SecretType.Move.key, MOVE)

        suspend fun shown(id: String): HubAccount {
            scope.testScheduler.runCurrent()
            return accounts.resets.all.first().single { it.state.account.id == id }
        }

        fun pass(time: Duration) {
            scope.advanceTimeBy(time)
            scope.testScheduler.runCurrent()
        }
    }

    private companion object {
        const val MAC = "mac"
        const val PHONE = "phone"
        const val MOVE = "move-1"
        const val HUB_OWNER = "hub-owner"
        val EXPIRY = START + 1.days
    }
}
