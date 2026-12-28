package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.auth.AuthException
import dev.sebastiano.headroom.auth.AuthMethod
import dev.sebastiano.headroom.auth.BrowserAuthorization
import dev.sebastiano.headroom.auth.DeviceCodeFlow
import dev.sebastiano.headroom.auth.TokenSet
import dev.sebastiano.headroom.hub.protocol.SignInProblem
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.QuotaErrorKind
import dev.sebastiano.headroom.model.QuotaResult
import dev.sebastiano.headroom.model.QuotaSnapshot
import dev.sebastiano.headroom.quota.ProviderCredentials
import java.io.IOException
import java.time.Instant
import java.time.InstantSource
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.toJavaDuration
import kotlin.time.toKotlinDuration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Who does a sign-in: one session of the dashboard, or one device.
 *
 * @property isAllowed asked again when the hub saves the sign-in.
 */
internal class SignInOwner(val key: String, val isAllowed: suspend () -> Boolean)

/** What the user says about a sign-in that may be for an account that the hub has already. */
internal sealed interface SignInAnswer {
    class Same(val accountId: String) : SignInAnswer

    class Other(val sameAccount: SameAccount) : SignInAnswer
}

/** What the user must do now, or what came of it. */
internal sealed interface SignInStep {
    /**
     * Sign in at [url], and bring back the code that the page shows, or the address of the page
     * that does not open.
     */
    class BringBack(val url: String, val showsCode: Boolean) : SignInStep

    /**
     * Type [code] at [url], or only sign in there when it is empty. The hub finds out by itself
     * when that is done.
     */
    class TypeCode(val code: String, val url: String) : SignInStep

    data object EnterKey : SignInStep

    /** The hub waits for the provider. */
    data object Working : SignInStep

    /** Say if this is one of these [accounts]. */
    class Compare(val accounts: List<KnownAccount>) : SignInStep

    class Done(val accountId: String, val isNew: Boolean) : SignInStep

    class Failed(val trouble: SignInTrouble) : SignInStep
}

/** @property otherAccount the name of the account that the user signed in to, if it is known. */
internal class SignInTrouble(val problem: SignInProblem, val otherAccount: String? = null)

/**
 * One sign-in at a provider, from the choice of the provider to the saved account.
 *
 * @property service where the user signs in, when this is a second sign-in of the account.
 */
internal class ProviderSignIn(
    val provider: Provider,
    val accountId: String?,
    val owner: SignInOwner,
    val end: Instant,
    val service: LinkedService? = null,
) {
    /** Where the user signs in. */
    val name: String = service?.displayName ?: provider.displayName

    val id: String = UUID.randomUUID().toString()

    @Volatile var step: SignInStep = SignInStep.Working

    @Volatile var isCancelled = false

    var authorization: BrowserAuthorization? = null
    var found: FoundTokens? = null
    var waiting: Job? = null

    // One at a time, so a code is not sent twice.
    val turn = Mutex()
}

/** @property snapshot the quota, when the hub had to read it to test an API key. */
internal class FoundTokens(val tokens: TokenSet, val snapshot: QuotaSnapshot?)

/** The sign-ins that have not ended. Each owner has one at a time. */
private class OpenSignIns(private val clock: InstantSource) {
    private val open = ConcurrentHashMap<String, ProviderSignIn>()

    /** Ends the one that this owner had before. */
    fun add(signIn: ProviderSignIn) {
        open.values.filter { isOver(it) }.forEach { remove(it.owner.key) }
        open.put(signIn.owner.key, signIn)?.let(::end)
    }

    fun of(ownerKey: String): ProviderSignIn? = open[ownerKey]?.takeUnless(::isOver)

    fun remove(ownerKey: String) {
        open.remove(ownerKey)?.let(::end)
    }

    fun isOver(signIn: ProviderSignIn): Boolean = clock.instant() >= signIn.end

    private fun end(signIn: ProviderSignIn) {
        signIn.isCancelled = true
        signIn.found = null
        signIn.waiting?.cancel()
    }
}

/**
 * The sign-ins at providers that somebody is doing now. They are only in memory, so a restart ends
 * them. Each owner has one at a time.
 */
internal class ProviderSignIns(
    private val providers: ProviderAccess,
    private val accounts: HubAccounts,
    private val clock: InstantSource,
    context: CoroutineContext = Dispatchers.Default,
) {
    /** A browser that goes away does not stop what it has started. */
    private val work = CoroutineScope(context + SupervisorJob())
    private val open = OpenSignIns(clock)

    private val newEnd: Instant
        get() = clock.instant() + lifetime.toJavaDuration()

    /**
     * @param accountId the account that needs a new sign-in, or null to add an account.
     * @param port where the owner listens for the browser. Null when the user copies the result.
     * @throws AuthException.SignInFailed when the provider sends no browser to this [port].
     */
    suspend fun start(
        owner: SignInOwner,
        provider: Provider,
        accountId: String?,
        port: Int? = null,
    ): ProviderSignIn {
        val method = providers.methods.remote(provider)
        val authorization = (method as? AuthMethod.Browser)?.flow?.authorize(port)
        val signIn = ProviderSignIn(provider, accountId, owner, newEnd)
        open.add(signIn)
        if (authorization != null) {
            signIn.authorization = authorization
            val codePage = authorization.manualAuthorizeUrl.takeIf { port == null }
            val url = codePage ?: authorization.authorizeUrl
            signIn.step = SignInStep.BringBack(url, showsCode = codePage != null)
        }
        if (method is AuthMethod.ApiKey) signIn.step = SignInStep.EnterKey
        if (method is AuthMethod.DeviceCode) askForCode(signIn, method.flow)
        return signIn
    }

    /** Starts a second sign-in of this account, at the [service]. */
    suspend fun startLink(
        owner: SignInOwner,
        service: LinkedService,
        accountId: String,
    ): ProviderSignIn {
        val signIn = ProviderSignIn(service.provider, accountId, owner, newEnd, service)
        open.add(signIn)
        askForCode(signIn, service.flow(providers.methods))
        return signIn
    }

    /** The sign-in of this owner, or null when there is none or it took too long. */
    fun of(ownerKey: String): ProviderSignIn? = open.of(ownerKey)

    fun left(signIn: ProviderSignIn): Duration =
        java.time.Duration.between(clock.instant(), signIn.end).toKotlinDuration()

    fun cancel(ownerKey: String) = open.remove(ownerKey)

    /**
     * Uses what the user brought back from the provider, or an API key. Returns what is wrong with
     * the text when the user can try again with another one.
     */
    suspend fun submit(signIn: ProviderSignIn, text: String): SignInTrouble? =
        inTurn(signIn) {
            val before = signIn.step
            if (before !is SignInStep.BringBack && before != SignInStep.EnterKey) return@inTurn null
            signIn.step = SignInStep.Working
            try {
                finish(signIn, find(signIn, text), answer = null)
                null
            } catch (problem: TryAgain) {
                signIn.step = before
                SignInTrouble(problem.problem)
            } catch (error: AuthException) {
                signIn.step = failed(error.problem)
                null
            }
        }

    /** Goes on after [SignInStep.Compare]. */
    suspend fun answer(signIn: ProviderSignIn, answer: SignInAnswer) {
        inTurn(signIn) {
            val asked = signIn.step as? SignInStep.Compare
            val found = signIn.found
            val isKnown =
                answer !is SignInAnswer.Same ||
                    asked?.accounts.orEmpty().any { it.id == answer.accountId }
            if (asked != null && found != null && isKnown) finish(signIn, found, answer)
        }
    }

    suspend fun stop() {
        work.coroutineContext.job.cancelAndJoin()
    }

    private suspend fun <T> inTurn(signIn: ProviderSignIn, action: suspend () -> T): T =
        work.async { signIn.turn.withLock { action() } }.await()

    private suspend fun askForCode(signIn: ProviderSignIn, flow: DeviceCodeFlow) {
        val prompt =
            try {
                flow.start()
            } catch (error: AuthException) {
                signIn.step = failed(error.problem)
                return
            }
        if (!prompt.browserUri.startsWith("https://")) {
            signIn.step = failed(SignInProblem.UnsafePage)
            return
        }
        signIn.step = SignInStep.TypeCode(prompt.userCode, prompt.browserUri)
        signIn.waiting = work.launch {
            try {
                finish(signIn, FoundTokens(flow.awaitTokens(prompt), null), answer = null)
            } catch (error: AuthException) {
                signIn.step = failed(error.problem)
            }
        }
    }

    private suspend fun find(signIn: ProviderSignIn, text: String): FoundTokens {
        val authorization = signIn.authorization
        return try {
            if (authorization != null) FoundTokens(authorization.exchangePasted(text), null)
            else testKey(signIn.provider, text)
        } catch (error: AuthException.SignInFailed) {
            val isPage = authorization != null
            throw TryAgain(if (isPage) SignInProblem.WrongText else SignInProblem.NotAKey, error)
        } catch (error: AuthException.Network) {
            throw TryAgain(SignInProblem.Network, error)
        }
    }

    /** Nothing else says if a key is right, so this reads the quota with it. */
    private suspend fun testKey(provider: Provider, text: String): FoundTokens {
        val tokens = (providers.methods.remote(provider) as AuthMethod.ApiKey).tokens(text)
        val fetcher = checkNotNull(providers.fetchers.getOrNull(provider))
        return when (val result = fetcher.fetch(ProviderCredentials(tokens.accessToken))) {
            is QuotaResult.Success -> FoundTokens(tokens, result.snapshot)
            is QuotaResult.Failure ->
                throw TryAgain(
                    when (result.kind) {
                        QuotaErrorKind.Auth -> SignInProblem.KeyRefused
                        QuotaErrorKind.Network -> SignInProblem.Network
                        else -> SignInProblem.NoQuota
                    },
                )
        }
    }

    private suspend fun finish(
        signIn: ProviderSignIn,
        found: FoundTokens,
        answer: SignInAnswer?,
    ) {
        signIn.step = SignInStep.Working
        signIn.found = found
        signIn.step =
            try {
                when (val saved = save(signIn, found, answer)) {
                    null -> failed(SignInProblem.Refused)
                    is SavedSignIn.Done -> SignInStep.Done(saved.accountId, saved.isNew)
                    is SavedSignIn.Ask -> SignInStep.Compare(saved.accounts)
                    is SavedSignIn.Another -> failed(SignInProblem.OtherAccount, saved.owner?.name)
                    SavedSignIn.Gone -> failed(SignInProblem.Gone)
                }
            } catch (_: IOException) {
                failed(SignInProblem.NotSaved)
            }
        if (signIn.step !is SignInStep.Compare) signIn.found = null
    }

    private suspend fun save(
        signIn: ProviderSignIn,
        found: FoundTokens,
        answer: SignInAnswer?,
    ): SavedSignIn? {
        val isAllowed = suspend {
            !signIn.isCancelled && !open.isOver(signIn) && signIn.owner.isAllowed()
        }
        val (service, accountId) = signIn.service to signIn.accountId
        return if (service != null && accountId != null)
            accounts.link(service, accountId, found.tokens, isAllowed)
        else accounts.save(found.tokens, accountId, answer, found.snapshot, isAllowed)
    }

    private fun failed(problem: SignInProblem, otherAccount: String? = null) =
        SignInStep.Failed(SignInTrouble(problem, otherAccount))

    private class TryAgain(val problem: SignInProblem, cause: Throwable? = null) : Exception(cause)

    companion object {
        val lifetime = 10.minutes
    }
}

/** Never the provider's own words: they can have parts of a token. */
private val AuthException.problem: SignInProblem
    get() =
        when (this) {
            is AuthException.Network -> SignInProblem.Network
            is AuthException.TimedOut -> SignInProblem.TooLate
            is AuthException.SignInFailed -> SignInProblem.Denied
            else -> SignInProblem.Refused
        }
