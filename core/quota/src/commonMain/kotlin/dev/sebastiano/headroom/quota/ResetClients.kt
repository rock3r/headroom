package dev.sebastiano.headroom.quota

import dev.sebastiano.headroom.model.AskOutcome
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.QuotaErrorKind
import dev.sebastiano.headroom.model.RedeemOutcome
import dev.sebastiano.headroom.model.ResetAvailability
import dev.sebastiano.headroom.model.ResetTarget
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeSource
import kotlinx.io.IOException

/** What reading an account's resets gave. */
public sealed interface ResetRead {
    /** The provider answered. [availability] is null when the account has no resets. */
    public data class Known(val availability: ResetAvailability?) : ResetRead

    /** The resets could not be read. The app keeps showing the ones it read last. */
    public data object Failed : ResetRead
}

/** Reads one provider's resets, as part of each sync. It never throws for HTTP problems. */
public interface ResetReader {
    public val provider: Provider

    public suspend fun read(credentials: ProviderCredentials): ResetRead
}

/** What [ResetRedeemer.prepare] found. Nothing is used yet. */
public sealed interface ResetPreparation {
    /** The reset to use. It must be saved before it is sent. */
    public data class Ready(val target: ResetTarget) : ResetPreparation

    /** There is nothing to send: [outcome] says why. */
    public data class Stopped(val outcome: RedeemOutcome) : ResetPreparation
}

/**
 * Uses one of a provider's resets, in two steps, so the choice can be saved in between: [prepare]
 * chooses the reset, and [send] uses exactly that one. It never throws for HTTP problems.
 */
public interface ResetRedeemer {
    public val provider: Provider

    /** Reads the resets of the pool [poolId] and chooses the next one. It uses nothing. */
    public suspend fun prepare(
        credentials: ProviderCredentials,
        poolId: String,
        attemptKey: String,
    ): ResetPreparation

    /**
     * Uses [target]. Only an answer that clearly says "no" gives an outcome that used nothing. A
     * lost connection, a server error and an answer the app does not know are all
     * [RedeemOutcome.Unconfirmed]. A "no" speaks for this request only, and not for an earlier one
     * with the same [attemptKey].
     */
    public suspend fun send(
        credentials: ProviderCredentials,
        target: ResetTarget,
        attemptKey: String,
    ): RedeemOutcome

    /**
     * Reads the resets again to find out whether [target] was used. It uses nothing. The answer is
     * a success, or still [RedeemOutcome.Unconfirmed].
     */
    public suspend fun check(
        credentials: ProviderCredentials,
        target: ResetTarget,
        attemptKey: String,
    ): RedeemOutcome = RedeemOutcome.Unconfirmed
}

/** Asks a provider for another reset, as Z.AI's reset cards. It never throws for HTTP problems. */
public interface ResetAsker {
    public val provider: Provider

    /** Only runs when the user asks: it is never polled. */
    public suspend fun ask(credentials: ProviderCredentials): AskOutcome

    /**
     * Sends one request with this [key]. It remembers nothing, so the caller must save the [key]
     * and the [AskAnswer], and must not ask before [AskAnswer.nextAt].
     */
    public suspend fun askOnce(credentials: ProviderCredentials, key: String): AskAnswer
}

/**
 * The answer to one request for another reset.
 *
 * @property canSendAgain whether the next request must have the same key, because this one failed
 *   in a way that may pass, or was not sent.
 * @property nextAt the provider takes no other request before this time. Null when it can come now.
 */
public data class AskAnswer(
    val outcome: AskOutcome,
    val canSendAgain: Boolean = false,
    val nextAt: Instant? = null,
)

/** The reset readers, redeemers and askers of every provider that has resets. */
public class ResetClients(
    private val readers: List<ResetReader>,
    private val redeemers: List<ResetRedeemer>,
    private val askers: List<ResetAsker> = emptyList(),
) {
    public fun reader(provider: Provider): ResetReader? = readers.firstOrNull {
        it.provider == provider
    }

    public fun redeemer(provider: Provider): ResetRedeemer? = redeemers.firstOrNull {
        it.provider == provider
    }

    public fun asker(provider: Provider): ResetAsker? = askers.firstOrNull {
        it.provider == provider
    }

    public companion object {
        /** No resets at all, for tests and builds without them. */
        public val None: ResetClients = ResetClients(emptyList(), emptyList())

        /**
         * Codex, Grok, Claude and Z.AI resets are read and used, and Z.AI can be asked for more.
         * Z.AI resets need the account's ZCode sign-in ([ProviderCredentials.zCode]). Whether the
         * app offers a redeem is its own decision
         * ([dev.sebastiano.headroom.model.canRedeemResets]).
         */
        public fun create(
            httpClient: QuotaHttpClient = KtorQuotaHttpClient(),
            clock: Clock = Clock.System,
            log: ResetLog = ResetLog.None,
        ): ResetClients {
            val codex = CodexResets(httpClient, clock, log)
            val grok = GrokResets(httpClient, clock, log)
            val zAi = ZAiResets(httpClient, clock, log)
            val claude = ClaudeResets(httpClient, clock, log)
            return ResetClients(
                readers = listOf(codex, grok, claude, zAi),
                redeemers = listOf(codex, grok, claude, zAi),
                askers = listOf(zAi),
            )
        }
    }
}

/** An HTTP exchange of a reset client, logged once it ends. */
internal class ResetCall(
    private val log: ResetLog,
    private val provider: Provider,
    private val operation: String,
    private val url: String,
) {
    private val started = TimeSource.Monotonic.markNow()

    /** Sends [request]; logs a transport failure and rethrows it. */
    suspend fun send(httpClient: QuotaHttpClient, request: QuotaHttpRequest): QuotaHttpResponse =
        try {
            httpClient.execute(request)
        } catch (e: IOException) {
            done("network error ${e::class.simpleName}")
            throw e
        }

    /** Logs how the call ended: statuses, the provider's answer, counts and the attempt key. */
    fun done(details: String) {
        val millis = started.elapsedNow().inWholeMilliseconds
        log.debug(
            "${provider.id} $operation ${ResetLogRedaction.path(url)}: $details (${millis}ms)",
        )
    }

    /** Logs a response the app could not read, with the fields it looked for. */
    fun unreadable(fields: String, body: String) {
        log.warn(
            "${provider.id} $operation: could not read $fields in " + ResetLogRedaction.body(body),
        )
    }
}

/** What a request that uses a reset did, when its HTTP status is not a success. */
internal fun sendOutcomeFor(statusCode: Int, retryAfter: Instant?): RedeemOutcome =
    when (val outcome = readFailureFor(statusCode, retryAfter)) {
        // A server error says nothing about the reset.
        is RedeemOutcome.Failed -> RedeemOutcome.Unconfirmed
        else -> outcome
    }

/** The outcome when the resets could not be read, by HTTP status. Nothing was used. */
internal fun readFailureFor(statusCode: Int, retryAfter: Instant?): RedeemOutcome =
    when (statusCode) {
        HTTP_UNAUTHORIZED,
        HTTP_FORBIDDEN -> RedeemOutcome.SignInAgain
        HTTP_TOO_MANY_REQUESTS -> RedeemOutcome.RateLimited(retryAfter)
        else -> RedeemOutcome.Failed(QuotaErrorKind.Unknown)
    }

/** The time a `Retry-After` header in seconds points to, or null. */
internal fun retryAfter(headers: Map<String, String>, now: Instant): Instant? =
    headers["retry-after"]?.trim()?.toLongOrNull()?.takeIf { it >= 0 }?.let { now + it.seconds }
