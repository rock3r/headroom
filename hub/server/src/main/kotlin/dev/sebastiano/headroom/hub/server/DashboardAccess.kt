package dev.sebastiano.headroom.hub.server

import java.time.InstantSource
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The password, and what else the first setup saves. [address] is the host that the browser used.
 */
internal class SavedSetup(val password: PasswordHash, val address: String)

internal class SetupStore(private val dao: HubDao, private val box: SecretBox) {
    /** Returns null until the first setup is done. */
    suspend fun load(): SavedSetup? {
        val sealed = dao.secret(SecretType.Password.key, ID) ?: return null
        val password = box.open(SecretType.Password, ID, sealed)
        val address = dao.value(ADDRESS)
        if (password == null || address == null) {
            throw HubStartException("The hub's database is damaged.")
        }
        return SavedSetup(PasswordHash(password.decodeToString()), address)
    }

    suspend fun save(setup: SavedSetup) {
        val sealed = box.seal(SecretType.Password, ID, setup.password.encoded.encodeToByteArray())
        dao.replaceAll(
            values = listOf(HubValueEntity(ADDRESS, setup.address)),
            secrets = listOf(SecretEntity(SecretType.Password.key, ID, sealed)),
        )
    }

    private companion object {
        const val ID = "dashboard"
        const val ADDRESS = "setup-address"
    }
}

/** What came of a code from the log, for the first setup or for a new password. */
internal sealed interface CodeResult {
    data class Done(val session: String) : CodeResult

    data object WrongCode : CodeResult

    data class Wait(val left: Duration) : CodeResult

    /** The hub has no code for this now. */
    data object NotOffered : CodeResult
}

internal sealed interface SignInResult {
    data class Done(val session: String) : SignInResult

    data object WrongPassword : SignInResult

    data class Wait(val left: Duration) : SignInResult
}

/** Decides who can use the dashboard: the first setup, the password and the sessions. */
internal class DashboardAccess(
    private val store: SetupStore,
    saved: SavedSetup?,
    private val clock: InstantSource,
    private val computation: CoroutineContext = Dispatchers.Default,
) {
    val sessions: Sessions = Sessions(clock)
    private val delays = SignInDelays(clock)
    private val codeDelays = SignInDelays(clock)

    // One at a time. Two setups cannot both win, and passwords cannot be tried in parallel.
    private val turn = Mutex()

    @Volatile
    var setup: SavedSetup? = saved
        private set

    /** Null after the setup. */
    @Volatile
    var setupCode: LogCode? = if (saved == null) LogCode(clock) else null
        private set

    /** Null until the owner asks for a new password, and after that. */
    @Volatile
    var resetCode: LogCode? = null
        get() = field?.takeUnless { it.isOver }
        private set

    fun offerReset(): LogCode = LogCode(clock).also { resetCode = it }

    suspend fun setUp(
        code: String,
        password: String,
        address: String,
        source: String,
    ): CodeResult = turn.withLock {
        checkCode(setupCode, code, source)?.let {
            return it
        }
        save(password, address)
        setupCode = null
        CodeResult.Done(sessions.start())
    }

    /** Also ends all sessions, because somebody else may know the old password. */
    suspend fun reset(code: String, password: String, source: String): CodeResult = turn.withLock {
        val address = setup?.address ?: return CodeResult.NotOffered
        checkCode(resetCode, code, source)?.let {
            return it
        }
        save(password, address)
        resetCode = null
        sessions.endAll()
        delays.right(source)
        CodeResult.Done(sessions.start())
    }

    private suspend fun save(password: String, address: String) {
        val new = SavedSetup(withContext(computation) { PasswordHash.of(password) }, address)
        store.save(new)
        setup = new
    }

    /** Returns null for the right code. */
    private fun checkCode(right: LogCode?, typed: String, source: String): CodeResult? {
        if (right == null) return CodeResult.NotOffered
        codeDelays.wait(source)?.let {
            return CodeResult.Wait(it)
        }
        if (right.matches(typed)) {
            codeDelays.right(source)
            return null
        }
        codeDelays.wrong(source)
        return CodeResult.WrongCode
    }

    /** Does not even look at the password while the [source] must wait. */
    suspend fun signIn(password: String, source: String): SignInResult = turn.withLock {
        delays.wait(source)?.let {
            return SignInResult.Wait(it)
        }
        val right = setup?.password
        if (right != null && withContext(computation) { right.matches(password) }) {
            delays.right(source)
            SignInResult.Done(sessions.start())
        } else {
            delays.wrong(source)
            SignInResult.WrongPassword
        }
    }
}
