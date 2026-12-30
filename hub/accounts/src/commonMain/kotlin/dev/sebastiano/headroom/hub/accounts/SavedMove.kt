package dev.sebastiano.headroom.hub.accounts

import dev.sebastiano.headroom.hub.protocol.HubJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import okio.FileSystem
import okio.IOException
import okio.Path

/**
 * Where a move of the app's accounts to a hub is. It has no secrets.
 *
 * @property id the name of the move. Empty when the app could not read what it had saved.
 * @property moving the accounts that go to the hub.
 * @property others the accounts that are removed after the move, but do not go to the hub.
 * @property newIds the IDs on the hub, by those in the app, once the hub has the accounts.
 * @property removing the accounts whose sign-ins and data must go. Nobody may see or use them.
 * @property lost the earlier moves of which nobody knows how they ended.
 */
@Serializable
public data class SavedMove(
    val phase: MovePhase,
    val id: String = "",
    val hubId: String = "",
    val moving: List<MovingAccount> = emptyList(),
    val others: List<String> = emptyList(),
    val newIds: Map<String, String> = emptyMap(),
    val removing: List<String> = emptyList(),
    val lost: List<LostMove> = emptyList(),
)

/**
 * The user has given up on this move, and the hub may have its accounts all the same. It can then
 * still use their resets, so this app must not use any of the same [providers].
 */
@Serializable
public data class LostMove(val id: String, val hubId: String, val providers: Set<String>)

/** @property name for the messages to the user, when the account is gone. */
@Serializable
public data class MovingAccount(val id: String, val provider: String, val name: String)

@Serializable
public enum class MovePhase {
    /** The app has never asked the hub to commit, so the accounts are the app's. */
    Preparing,
    /** The app may have asked. Only the hub knows whose the accounts are. */
    CommitPending,
    /** The accounts stay in the app, for good. The hub should still hear it. */
    Cancelled,
    /** The app must not use its sign-ins any more, and has to remove them. */
    Cleanup,
    /** There is no move now, but there are [SavedMove.lost] ones. */
    Over,
}

/** Whether nothing in the app may contact a provider. */
public val SavedMove?.closesGate: Boolean
    get() =
        when (this?.phase) {
            MovePhase.Preparing,
            MovePhase.CommitPending,
            MovePhase.Cleanup -> true
            MovePhase.Cancelled,
            MovePhase.Over,
            null -> false
        }

/** Whether a hub may be about to take the accounts over. */
public val SavedMove?.isUnderway: Boolean
    get() = this?.phase == MovePhase.Preparing || this?.phase == MovePhase.CommitPending

/** Keeps the [SavedMove] across restarts. */
public interface MoveStore {
    /** Null only when there is none: one that cannot be read must keep the gate closed. */
    public fun load(): SavedMove?

    /** @return false when it could not be stored. Null removes it. */
    public fun save(move: SavedMove?): Boolean
}

/** For what the app cannot read. Its accounts may be the hub's. */
private val unreadable = SavedMove(MovePhase.CommitPending)

public class ForgetfulMoveStore(private var saved: SavedMove? = null) : MoveStore {
    override fun load(): SavedMove? = saved

    override fun save(move: SavedMove?): Boolean {
        saved = move
        return true
    }
}

/** In the file at [path], which is replaced as a whole, so that there is never half of one. */
public class FileMoveStore(
    private val path: Path,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
) : MoveStore {
    override fun load(): SavedMove? =
        try {
            if (fileSystem.exists(path)) {
                HubJson.decodeFromString<SavedMove>(fileSystem.read(path) { readUtf8() })
            } else {
                null
            }
        } catch (_: IOException) {
            unreadable
        } catch (_: SerializationException) {
            unreadable
        }

    override fun save(move: SavedMove?): Boolean =
        try {
            if (move == null) {
                fileSystem.delete(path)
            } else {
                val temporary = checkNotNull(path.parent) / "${path.name}.tmp"
                fileSystem.write(temporary) { writeUtf8(HubJson.encodeToString(move)) }
                fileSystem.atomicMove(temporary, path)
            }
            true
        } catch (_: IOException) {
            false
        }
}
