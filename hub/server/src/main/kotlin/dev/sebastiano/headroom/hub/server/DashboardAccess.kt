package dev.sebastiano.headroom.hub.server

import java.time.InstantSource
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What the first setup saves. [address] is the host that the browser used. */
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
        dao.insertAll(
            values = listOf(HubValueEntity(ADDRESS, setup.address)),
            secrets = listOf(SecretEntity(SecretType.Password.key, ID, sealed)),
        )
    }

    private companion object {
        const val ID = "dashboard"
        const val ADDRESS = "setup-address"
    }
}

internal sealed interface SetupResult {
    data class Done(val session: String) : SetupResult

    data object WrongCode : SetupResult

    data object AlreadyDone : SetupResult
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
    clock: InstantSource,
    private val computation: CoroutineContext = Dispatchers.Default,
) {
    val sessions: Sessions = Sessions(clock)
    private val delays = SignInDelays(clock)

    // One at a time. Two setups cannot both win, and passwords cannot be tried in parallel.
    private val turn = Mutex()

    @Volatile
    var setup: SavedSetup? = saved
        private set

    /** Null after the setup. */
    @Volatile
    var setupCode: SetupCode? = if (saved == null) SetupCode(clock) else null
        private set

    suspend fun setUp(code: String, password: String, address: String): SetupResult =
        turn.withLock {
            val right = setupCode ?: return SetupResult.AlreadyDone
            if (!right.matches(code)) return SetupResult.WrongCode
            val new = SavedSetup(withContext(computation) { PasswordHash.of(password) }, address)
            store.save(new)
            setup = new
            setupCode = null
            SetupResult.Done(sessions.start())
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
