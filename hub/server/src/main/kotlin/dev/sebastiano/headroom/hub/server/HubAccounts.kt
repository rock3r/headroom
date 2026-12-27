package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.auth.AuthMethods
import dev.sebastiano.headroom.auth.CredentialProvider
import dev.sebastiano.headroom.auth.CursorCredential
import dev.sebastiano.headroom.auth.TokenRefresher
import dev.sebastiano.headroom.auth.TokenSet
import dev.sebastiano.headroom.auth.ZCodeCredential
import dev.sebastiano.headroom.data.AccountsRepository
import dev.sebastiano.headroom.data.account.AccountQuotaFetcher
import dev.sebastiano.headroom.data.db.roomAccounts
import dev.sebastiano.headroom.model.AccountState
import dev.sebastiano.headroom.model.AppSettings
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.QuotaSnapshot
import dev.sebastiano.headroom.quota.QuotaFetchers
import dev.sebastiano.headroom.quota.ResetClients
import java.util.UUID
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.slf4j.LoggerFactory

private val log = LoggerFactory.getLogger("dev.sebastiano.headroom.hub")

/** How the hub talks to the providers. Tests have their own. */
internal class ProviderAccess(
    val methods: AuthMethods,
    val refreshers: Map<Provider, TokenRefresher>,
    val fetchers: QuotaFetchers,
    val resets: ResetClients,
) {
    companion object {
        fun real(): ProviderAccess {
            val methods = AuthMethods()
            return ProviderAccess(
                methods,
                methods.refreshers,
                QuotaFetchers.create(),
                ResetClients.create(),
            )
        }
    }
}

/**
 * One account, as the dashboard shows it.
 *
 * @property isUnsure see [CredentialEntity.unsure].
 * @property wasInterrupted see [HubTokenStore.wasInterrupted].
 */
internal class HubAccount(
    val state: AccountState,
    val isUnsure: Boolean = false,
    val wasInterrupted: Boolean = false,
)

/** The accounts of the hub: their sign-ins, their numbers, and the scheduler that syncs them. */
internal class HubAccounts(
    database: HubDatabase,
    box: SecretBox,
    providers: ProviderAccess,
    clock: Clock = Clock.System,
    context: CoroutineContext = Dispatchers.Default,
) {
    /** Never the message: it can have parts of a provider's answer. */
    private val failures = CoroutineExceptionHandler { _, error ->
        log.error("The hub could not finish a task: ${error::class.simpleName}")
    }
    private val work = CoroutineScope(context + SupervisorJob() + failures)

    /** Apart from [work], so that a token refresh can end when everything else has stopped. */
    private val refreshes = CoroutineScope(context + SupervisorJob() + failures)

    val tokens: HubTokenStore = HubTokenStore(database.credentialDao(), box)

    private val credentials =
        CredentialProvider(
            store = tokens,
            refreshers =
                providers.refreshers.mapValues { (_, refresher) ->
                    TokenRefresher { tokens.refreshing(it) { refresher.refresh(it) } }
                },
            clock = clock,
            refreshScope = refreshes,
        )

    val repository: AccountsRepository =
        roomAccounts(
            quotas = database.quotaDao(),
            order = database.accountOrderDao(),
            fetch = AccountQuotaFetcher(credentials, providers.fetchers, providers.resets)::fetch,
            clock = clock::now,
            scope = work,
        )

    private val signIns = database.signInDao()
    private val identity = AccountIdentity(box)

    private val sync = HubSync(repository, flowOf(AppSettings().syncFrequency.period), clock)

    fun start() {
        sync.start(work)
    }

    suspend fun list(): List<HubAccount> {
        val unsure = signIns.unsureIds().toSet()
        return repository.current().map {
            HubAccount(it, it.account.id in unsure, tokens.wasInterrupted(it.account.id))
        }
    }

    /**
     * Saves a finished sign-in with its account, or nothing. After that it reads the quota, unless
     * the caller already has the [snapshot].
     */
    suspend fun save(
        found: TokenSet,
        accountId: String?,
        answer: SignInAnswer?,
        snapshot: QuotaSnapshot?,
        isAllowed: suspend () -> Boolean,
    ): SavedSignIn {
        val chosen = (answer as? SignInAnswer.Same)?.accountId
        val signIn =
            FinishedSignIn(
                tokens = found,
                identity = identity.of(found),
                accountId = accountId ?: chosen,
                isChosen = chosen != null,
                answer = (answer as? SignInAnswer.Other)?.sameAccount,
                isAllowed = isAllowed,
                seal = tokens::seal,
            )
        val saved = signIns.save(signIn, newId = UUID.randomUUID().toString())
        if (saved is SavedSignIn.Done) {
            if (snapshot == null) work.launch { repository.refresh(saved.accountId) }
            else repository.storeSnapshot(snapshot.copy(accountId = saved.accountId))
        }
        return saved
    }

    /** The user has found out that this is no account that the hub already had. */
    suspend fun setSure(accountId: String) = signIns.setSure(accountId)

    /** Deletes the account with its history and all its sign-ins. */
    suspend fun remove(accountId: String) {
        val linked = listOf(ZCodeCredential.idFor(accountId), CursorCredential.idFor(accountId))
        signIns.remove(accountId, linked + accountId)
    }

    /**
     * Stops the scheduler, then waits for token refreshes that have started: their old tokens may
     * not work any more. Close the database after this.
     */
    suspend fun stop() {
        work.coroutineContext.job.cancelAndJoin()
        val running = refreshes.coroutineContext.job
        withTimeoutOrNull(REFRESH_WAIT) { running.children.toList().joinAll() }
        running.cancelAndJoin()
    }

    private companion object {
        /** Less than the ten seconds that a container gets before its system ends it. */
        val REFRESH_WAIT = 8.seconds
    }
}
