package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.auth.AuthMethods
import dev.sebastiano.headroom.auth.CredentialProvider
import dev.sebastiano.headroom.auth.TokenRefresher
import dev.sebastiano.headroom.auth.TokenSet
import dev.sebastiano.headroom.data.AccountsRepository
import dev.sebastiano.headroom.data.account.AccountQuotaFetcher
import dev.sebastiano.headroom.data.account.resetCredentials
import dev.sebastiano.headroom.data.db.roomAccounts
import dev.sebastiano.headroom.data.db.roomResetEvents
import dev.sebastiano.headroom.hub.protocol.LiveSettings
import dev.sebastiano.headroom.model.AccountState
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.QuotaSnapshot
import dev.sebastiano.headroom.quota.KtorQuotaHttpClient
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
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
                ResetClients.create(DatedHttpClient(KtorQuotaHttpClient())),
            )
        }
    }
}

/**
 * One account, as the dashboard shows it.
 *
 * @property isUnsure see [CredentialEntity.unsure].
 * @property needsCheck see [UncheckedAccountEntity].
 * @property wasInterrupted whether the provider refuses the sign-in, and the hub stopped while it
 *   renewed that one.
 * @property resets only [HubResets.all] fills it.
 * @property mark only [AccountMarks] fills it.
 */
internal data class HubAccount(
    val state: AccountState,
    val isUnsure: Boolean = false,
    val wasInterrupted: Boolean = false,
    val needsCheck: Boolean = false,
    val resets: AccountResets = AccountResets(),
    val mark: String? = null,
) {
    /** The user can only check resets that the hub has read. Before that, none looks like zero. */
    val canCheckResets: Boolean
        get() {
            val snapshot = state.snapshot ?: return false
            val isKnown = !snapshot.resetsReadFailed && snapshot.resets?.requiresSignIn != true
            return needsCheck && isKnown
        }
}

/** The accounts of the hub: their sign-ins, their numbers, and the scheduler that syncs them. */
internal class HubAccounts(
    database: HubDatabase,
    box: SecretBox,
    providers: ProviderAccess,
    settings: StateFlow<LiveSettings>,
    clock: Clock = Clock.System,
    context: CoroutineContext = Dispatchers.Default,
) {
    /** Never the message: it can have parts of a provider's answer. */
    private val failures = CoroutineExceptionHandler { _, error ->
        log.error("The hub could not finish a task: ${error::class.simpleName}")
    }
    private val work = CoroutineScope(context + SupervisorJob() + failures)

    /**
     * Apart from [work], so that a token refresh, or a request that uses a reset, can end when
     * everything else has stopped.
     */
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

    private val fetcher = AccountQuotaFetcher(credentials, providers.fetchers, providers.resets)

    val repository: AccountsRepository =
        roomAccounts(
            quotas = database.quotaDao(),
            order = database.accountOrderDao(),
            fetch = fetcher::fetch,
            clock = clock::now,
            scope = work,
            retention = { settings.value.retention },
        )

    private val signIns = database.signInDao()
    private val identity = AccountIdentity(box)

    private val sync = HubSync(repository, settings.map { it.syncPeriod }, clock)

    fun start() {
        sync.start(work)
        resets.start()
        automatic.start(work)
        moves.start(work)
    }

    /** All accounts, now and after each change. */
    val all: Flow<List<HubAccount>> =
        combine(
                // Before the first look into the database, the repository has no accounts.
                repository.accounts.filter { it.isNotEmpty() || repository.current().isEmpty() },
                signIns.observeMarks(),
                ::withMarks,
            )
            .distinctUntilChanged()

    private val resetAccounts =
        ResetAccounts(all, ::list, repository::refresh, fetcher::resetCredentials)

    val resets: HubResets =
        HubResets(
            database.resetAttemptDao(),
            roomResetEvents(database.quotaDao(), clock::now),
            providers.resets,
            resetAccounts,
            clock,
            work,
            requests = refreshes,
        )

    val asks: HubAsks =
        HubAsks(database.resetAskDao(), providers.resets, resetAccounts, clock, refreshes)

    val notices: HubNotices = HubNotices(database.noticeDao(), clock)

    private val automatic =
        HubAutoResets(
            database.resetAttemptDao(),
            resets,
            resetAccounts,
            settings,
            ResetTeller(database.resetAttemptDao(), notices, ::list, clock),
            clock,
        )

    private val moveDao = database.moveDao()

    val moves: HubMoves =
        HubMoves(database, box, tokens, resets, clock) { ids ->
            ids.forEach { work.launch { repository.refresh(it) } }
        }

    suspend fun list(): List<HubAccount> =
        withMarks(repository.current(), signIns.observeMarks().first())

    private fun withMarks(states: List<AccountState>, marks: List<CredentialMarks>) =
        states.map { state ->
            val mark = marks.find { it.id == state.account.id }
            // During a refresh the mark is there too, and then it says nothing.
            val wasInterrupted = mark?.refreshing == true && state.isSignInExpired
            HubAccount(state, mark?.unsure == true, wasInterrupted, mark?.needsCheck == true)
        }

    /** Syncs one account, or all. Returns false when there is no such account. */
    suspend fun refreshSoon(accountId: String?): Boolean {
        if (accountId != null && !has(accountId)) return false
        work.launch { repository.refresh(accountId) }
        return true
    }

    /**
     * Gives the account the user's own name, or takes it away. Returns false when there is no such
     * account.
     */
    suspend fun rename(accountId: String, nickname: String?): Boolean {
        if (!has(accountId)) return false
        if (nickname != null) repository.renameAccount(accountId, nickname.take(MAX_NAME))
        return true
    }

    private suspend fun has(accountId: String) =
        repository.current().any { it.account.id == accountId }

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

    /**
     * Saves a second sign-in of an account, or nothing, and reads its numbers again. Returns null
     * when the [service] does not say whose sign-in it is.
     */
    suspend fun link(
        service: LinkedService,
        accountId: String,
        found: TokenSet,
        isAllowed: suspend () -> Boolean,
    ): SavedSignIn? {
        val whose = identity.of(service, found) ?: return null
        val signIn =
            FinishedSignIn(
                tokens = found,
                identity = whose,
                accountId = accountId,
                isAllowed = isAllowed,
                seal = tokens::seal,
            )
        val saved = signIns.link(signIn, service)
        if (saved is SavedSignIn.Done) work.launch { repository.refresh(accountId) }
        return saved
    }

    /** The user has found out that this is no account that the hub already had. */
    suspend fun setSure(accountId: String) = signIns.setSure(accountId)

    /** The user has looked at the account's resets, and the hub may use them by itself. */
    suspend fun confirmResets(accountId: String) = moveDao.setChecked(accountId)

    /** Deletes the account with its history and all its sign-ins. */
    suspend fun remove(accountId: String) {
        val linked = LinkedService.entries.map { it.credentialId(accountId) }
        signIns.remove(accountId, linked + accountId)
    }

    /**
     * Stops the scheduler, then waits for token refreshes that have started, because their old
     * tokens may not work any more, and for requests that use a reset. Close the database after
     * this.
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
        const val MAX_NAME = 100
    }
}
