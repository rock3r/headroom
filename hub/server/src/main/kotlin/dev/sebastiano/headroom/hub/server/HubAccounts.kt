package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.auth.AuthMethods
import dev.sebastiano.headroom.auth.CredentialProvider
import dev.sebastiano.headroom.auth.TokenRefresher
import dev.sebastiano.headroom.data.AccountsRepository
import dev.sebastiano.headroom.data.account.AccountQuotaFetcher
import dev.sebastiano.headroom.data.db.roomAccounts
import dev.sebastiano.headroom.model.AppSettings
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.quota.QuotaFetchers
import dev.sebastiano.headroom.quota.ResetClients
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
import kotlinx.coroutines.withTimeoutOrNull
import org.slf4j.LoggerFactory

private val log = LoggerFactory.getLogger("dev.sebastiano.headroom.hub")

/** How the hub talks to the providers. Tests have their own. */
internal class ProviderAccess(
    val refreshers: Map<Provider, TokenRefresher>,
    val fetchers: QuotaFetchers,
    val resets: ResetClients,
) {
    companion object {
        fun real(): ProviderAccess =
            ProviderAccess(AuthMethods().refreshers, QuotaFetchers.create(), ResetClients.create())
    }
}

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

    private val sync = HubSync(repository, flowOf(AppSettings().syncFrequency.period), clock)

    fun start() {
        sync.start(work)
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
