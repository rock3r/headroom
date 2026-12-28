package dev.sebastiano.headroom.hub.server

import androidx.room3.withWriteTransaction
import dev.sebastiano.headroom.hub.protocol.HubJson
import dev.sebastiano.headroom.hub.protocol.MoveAnswer
import dev.sebastiano.headroom.hub.protocol.MoveProblem
import dev.sebastiano.headroom.hub.protocol.MoveReceipt
import dev.sebastiano.headroom.hub.protocol.MoveRefusal
import dev.sebastiano.headroom.hub.protocol.MoveRequest
import dev.sebastiano.headroom.hub.protocol.MoveState
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal sealed interface MoveReply {
    data class Answer(val answer: MoveAnswer) : MoveReply

    /** Nothing has changed. */
    data class Refused(val refusal: MoveRefusal) : MoveReply

    /** This device has no such move. */
    data object Unknown : MoveReply
}

/**
 * Takes over accounts from a device. A move is prepared, and then committed or aborted: the first
 * of the two wins, for good. Until a commit, the hub uses nothing of it.
 *
 * @param onMoved gets the IDs of the accounts that have just come, or have changed.
 */
internal class HubMoves(
    private val database: HubDatabase,
    private val box: SecretBox,
    tokens: HubTokenStore,
    private val resets: HubResets,
    private val clock: Clock,
    private val onMoved: (List<String>) -> Unit,
) {
    private val dao = database.moveDao()
    private val reader = MoveReader(AccountIdentity(box))
    private val merge = MoveMerge(database, tokens::seal)

    /** One at a time, because a move with a long history needs much memory. */
    private val turn = Mutex()

    /** Ends old moves also when no device asks for one. */
    fun start(scope: CoroutineScope) {
        scope.launch {
            while (true) {
                turn.withLock { database.withWriteTransaction { tidy() } }
                delay(1.minutes)
            }
        }
    }

    suspend fun prepare(deviceId: String, id: String, request: MoveRequest): MoveReply = own {
        val content = HubJson.encodeToString(request)
        val fingerprint = box.fingerprint(content)
        val saved = dao.byId(id)
        when {
            saved == null -> {
                val accounts = reader.read(request)
                accounts.forEach { merge.check(it) }
                val sealed = box.seal(SecretType.Move, id, content.encodeToByteArray())
                database
                    .hubDao()
                    .upsertSecrets(listOf(SecretEntity(SecretType.Move.key, id, sealed)))
                val receipts = accounts.map { it.receipt }
                save(id, deviceId, MoveState.Prepared, fingerprint, receipts)
            }
            saved.deviceId != deviceId -> MoveReply.Unknown
            saved.content != null && saved.content != fingerprint ->
                throw MoveRefused(MoveRefusal(MoveProblem.OtherContent))
            else -> saved.reply
        }
    }

    suspend fun find(deviceId: String, id: String): MoveReply = own {
        moveOf(deviceId, id)?.reply ?: MoveReply.Unknown
    }

    /** Takes over all accounts of the move, or none. */
    suspend fun commit(deviceId: String, id: String): MoveReply {
        var changed = emptyList<String>()
        // No attempt to use a reset can start while the hub gets those of the app.
        val reply = resets.withoutNewAttempts { busy ->
            own {
                val move = moveOf(deviceId, id) ?: return@own MoveReply.Unknown
                if (move.state != MoveState.Prepared) return@own move.reply
                val name = database.deviceDao().byId(deviceId)?.name.orEmpty()
                val receipts =
                    reader.read(open(id)).map { merge.activate(it, busy, deviceName = name) }
                changed = receipts.mapNotNull { it.hubId }
                save(id, deviceId, MoveState.Committed, move.content, receipts).also {
                    dao.deleteContents(SecretType.Move.key)
                }
            }
        }
        onMoved(changed)
        return reply
    }

    /** Ends the move, also one that has not arrived yet. A committed one stays as it is. */
    suspend fun abort(deviceId: String, id: String): MoveReply = own {
        val saved = dao.byId(id)
        when {
            saved != null && saved.deviceId != deviceId -> MoveReply.Unknown
            saved != null && saved.state != MoveState.Prepared -> saved.reply
            else ->
                save(id, deviceId, MoveState.Aborted, saved?.content, emptyList()).also {
                    dao.deleteContents(SecretType.Move.key)
                }
        }
    }

    /** Runs [block] in one transaction. Nothing of it stays when it refuses the move. */
    private suspend fun own(block: suspend () -> MoveReply): MoveReply = turn.withLock {
        try {
            database.withWriteTransaction<MoveReply> {
                // In the same transaction, so that no device can be removed in between.
                tidy()
                block()
            }
        } catch (refused: MoveRefused) {
            MoveReply.Refused(refused.refusal)
        }
    }

    private suspend fun tidy() {
        dao.abortOld(before = (clock.now() - LIFETIME).toEpochMilliseconds())
        dao.deleteContents(SecretType.Move.key)
    }

    private suspend fun moveOf(deviceId: String, id: String): MoveEntity? =
        dao.byId(id)?.takeIf { it.deviceId == deviceId }

    private suspend fun open(id: String): MoveRequest {
        val sealed = database.hubDao().secret(SecretType.Move.key, id)
        val plain = sealed?.let { box.open(SecretType.Move, id, it) }
        return HubJson.decodeFromString(checkNotNull(plain) { "No content" }.decodeToString())
    }

    private suspend fun save(
        id: String,
        deviceId: String,
        state: MoveState,
        content: String?,
        receipts: List<MoveReceipt>,
    ): MoveReply {
        val startedAt = dao.byId(id)?.startedAt ?: clock.now().toEpochMilliseconds()
        val text = HubJson.encodeToString(receipts)
        val move = MoveEntity(id, deviceId, startedAt, state, content, text)
        dao.save(move)
        return move.reply
    }

    private val MoveEntity.reply: MoveReply
        get() = MoveReply.Answer(MoveAnswer(state, HubJson.decodeFromString(receipts)))

    private companion object {
        val LIFETIME = 24.hours
    }
}
