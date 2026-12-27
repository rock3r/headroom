package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.auth.AuthException
import dev.sebastiano.headroom.auth.AuthMethod
import dev.sebastiano.headroom.auth.BrowserAuthorization
import dev.sebastiano.headroom.auth.DeviceCodeFlow
import dev.sebastiano.headroom.auth.TokenSet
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

    /** Type [code] at [url]. The hub finds out by itself when that is done. */
    class TypeCode(val code: String, val url: String) : SignInStep

    data object EnterKey : SignInStep

    /** The hub waits for the provider. */
    data object Working : SignInStep

    /** Say if this is one of these [accounts]. */
    class Compare(val accounts: List<KnownAccount>) : SignInStep

    class Done(val accountId: String, val isNew: Boolean) : SignInStep

    class Failed(val reason: String) : SignInStep
}

/** One sign-in at a provider, from the choice of the provider to the saved account. */
internal class ProviderSignIn(
    val provider: Provider,
    val accountId: String?,
    val owner: SignInOwner,
    val end: Instant,
) {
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
    private val open = ConcurrentHashMap<String, ProviderSignIn>()

    /** @param accountId the account that needs a new sign-in, or null to add an account. */
    suspend fun start(owner: SignInOwner, provider: Provider, accountId: String?) {
        open.values.filter { isOver(it) }.forEach { cancel(it.owner.key) }
        val end = clock.instant() + lifetime.toJavaDuration()
        val signIn = ProviderSignIn(provider, accountId, owner, end)
        open.put(owner.key, signIn)?.let(::end)
        when (val method = providers.methods.remote(provider)) {
            is AuthMethod.ApiKey -> signIn.step = SignInStep.EnterKey
            is AuthMethod.Browser -> {
                val authorization = method.flow.authorize()
                signIn.authorization = authorization
                val codePage = authorization.manualAuthorizeUrl
                val url = codePage ?: authorization.authorizeUrl
                signIn.step = SignInStep.BringBack(url, showsCode = codePage != null)
            }
            is AuthMethod.DeviceCode -> askForCode(signIn, method.flow)
        }
    }

    /** The sign-in of this owner, or null when there is none or it took too long. */
    fun of(ownerKey: String): ProviderSignIn? = open[ownerKey]?.takeUnless(::isOver)

    fun left(signIn: ProviderSignIn): Duration =
        java.time.Duration.between(clock.instant(), signIn.end).toKotlinDuration()

    fun cancel(ownerKey: String) {
        open.remove(ownerKey)?.let(::end)
    }

    /**
     * Uses what the user brought back from the provider, or an API key. Returns what is wrong with
     * the text when the user can try again with another one.
     */
    suspend fun submit(signIn: ProviderSignIn, text: String): String? =
        inTurn(signIn) {
            val before = signIn.step
            if (before !is SignInStep.BringBack && before != SignInStep.EnterKey) return@inTurn null
            signIn.step = SignInStep.Working
            try {
                finish(signIn, find(signIn, text), answer = null)
                null
            } catch (problem: TryAgain) {
                signIn.step = before
                problem.text
            } catch (error: AuthException) {
                signIn.step = SignInStep.Failed(error.reason(signIn.provider.displayName))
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
        val name = signIn.provider.displayName
        val prompt =
            try {
                flow.start()
            } catch (error: AuthException) {
                signIn.step = SignInStep.Failed(error.reason(name))
                return
            }
        if (!prompt.browserUri.startsWith("https://")) {
            signIn.step = SignInStep.Failed("$name sent an address that is not safe.")
            return
        }
        signIn.step = SignInStep.TypeCode(prompt.userCode, prompt.browserUri)
        signIn.waiting = work.launch {
            try {
                finish(signIn, FoundTokens(flow.awaitTokens(prompt), null), answer = null)
            } catch (error: AuthException) {
                signIn.step = SignInStep.Failed(error.reason(name))
            }
        }
    }

    private suspend fun find(signIn: ProviderSignIn, text: String): FoundTokens {
        val authorization = signIn.authorization
        return try {
            if (authorization != null) FoundTokens(authorization.exchangePasted(text), null)
            else testKey(signIn.provider, text)
        } catch (error: AuthException.SignInFailed) {
            throw TryAgain(if (authorization != null) WRONG_TEXT else "${error.message}.", error)
        } catch (error: AuthException.Network) {
            throw TryAgain(error.reason(signIn.provider.displayName), error)
        }
    }

    /** Nothing else says if a key is right, so this reads the quota with it. */
    private suspend fun testKey(provider: Provider, text: String): FoundTokens {
        val tokens = (providers.methods.remote(provider) as AuthMethod.ApiKey).tokens(text)
        val fetcher = checkNotNull(providers.fetchers.getOrNull(provider))
        return when (val result = fetcher.fetch(ProviderCredentials(tokens.accessToken))) {
            is QuotaResult.Success -> FoundTokens(tokens, result.snapshot)
            is QuotaResult.Failure ->
                throw when (result.kind) {
                    QuotaErrorKind.Auth ->
                        AuthException.SignInFailed("${provider.displayName} refused this key")
                    QuotaErrorKind.Network -> AuthException.Network(result.message)
                    else ->
                        AuthException.SignInFailed(
                            "${provider.displayName} did not give the quota for this key",
                        )
                }
        }
    }

    private suspend fun finish(
        signIn: ProviderSignIn,
        found: FoundTokens,
        answer: SignInAnswer?,
    ) {
        signIn.step = SignInStep.Working
        signIn.found = found
        val name = signIn.provider.displayName
        signIn.step =
            try {
                val saved =
                    accounts.save(found.tokens, signIn.accountId, answer, found.snapshot) {
                        !signIn.isCancelled && !isOver(signIn) && signIn.owner.isAllowed()
                    }
                when (saved) {
                    is SavedSignIn.Done -> SignInStep.Done(saved.accountId, saved.isNew)
                    is SavedSignIn.Ask -> SignInStep.Compare(saved.accounts)
                    is SavedSignIn.Another -> SignInStep.Failed(anotherText(name, saved.owner))
                    SavedSignIn.Gone ->
                        SignInStep.Failed("It took too long, or the account was removed.")
                }
            } catch (_: IOException) {
                SignInStep.Failed("The hub could not save it. Check the disk of its computer.")
            }
        if (signIn.step !is SignInStep.Compare) signIn.found = null
    }

    private fun anotherText(name: String, owner: KnownAccount?): String =
        if (owner == null) "This is another $name account. Sign in to the right one."
        else "This is the account ${owner.name}, which the hub has already."

    private fun isOver(signIn: ProviderSignIn): Boolean = clock.instant() >= signIn.end

    private fun end(signIn: ProviderSignIn) {
        signIn.isCancelled = true
        signIn.found = null
        signIn.waiting?.cancel()
    }

    private class TryAgain(val text: String, cause: Throwable) : Exception(cause)

    companion object {
        val lifetime = 10.minutes
        private const val WRONG_TEXT =
            "This is not from the page that you opened here. Copy all of the text again."
    }
}

/** Never the provider's own words: they can have parts of a token. */
private fun AuthException.reason(name: String): String =
    when (this) {
        is AuthException.Network -> "The hub cannot reach $name. Try again."
        is AuthException.TimedOut -> "Nobody finished the sign-in at $name in time."
        is AuthException.SignInFailed -> "$name did not allow the sign-in."
        else -> "$name did not accept the sign-in. Start again."
    }
