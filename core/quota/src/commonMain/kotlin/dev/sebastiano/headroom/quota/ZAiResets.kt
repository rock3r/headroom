package dev.sebastiano.headroom.quota

import dev.sebastiano.headroom.model.AskOutcome
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.QuotaErrorKind
import dev.sebastiano.headroom.model.RedeemOutcome
import dev.sebastiano.headroom.model.ResetAvailability
import dev.sebastiano.headroom.model.ResetDeadline
import dev.sebastiano.headroom.model.ResetPool
import dev.sebastiano.headroom.model.ResetScope
import dev.sebastiano.headroom.model.ResetTarget
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.uuid.Uuid
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/**
 * Z.AI Coding Plan reset cards: the calls ZCode makes from its usage screen ([ZCodeResetApi]). They
 * live on `zcode.z.ai`, not `api.z.ai`, and need the account's ZCode sign-in
 * ([ProviderCredentials.zCode]).
 * - Status: `GET …/coding-plan/reset/status` lists the 5-hour and the weekly cards, each with its
 *   `expire_at`.
 * - Use: `POST …/coding-plan/reset/use` with the attempt key as `idempotency_key` and the limit as
 *   `reset_type` (`FIVE_HOUR` or `WEEK`). It answers `used`. A success is followed by `POST
 *   …/reset/history/read`, so ZCode does not show the card as unseen; that call is best effort.
 * - Ask: `POST …/coding-plan/reset/opportunity` with its own `idempotency_key` asks Z.AI to issue a
 *   card. Business code 3301 is a "not now" with the time to ask again (`next_try_at`), and HTTP
 *   429 means the account asked too often. As in ZCode, asks are then held for that time but at
 *   least 5 minutes (10 when no time is named), or 10 minutes after a 429; an ask before then never
 *   reaches Z.AI. A failure holds nothing, and one that may pass sends the same key next time.
 *
 * [prepare] reads the status first, so a pool with no card answers [RedeemOutcome.NoCredit] without
 * using anything. The use names only the kind of card, so Z.AI picks the card itself: the one that
 * expires first, as far as the app knows. Only `used: false`, HTTP 401 or 403 and HTTP 429 say that
 * nothing was used.
 */
internal class ZAiResets(
    httpClient: QuotaHttpClient,
    private val clock: Clock,
    log: ResetLog,
    zCodeHost: String = ZCODE_HOST,
) : ResetReader, ResetRedeemer, ResetAsker {
    override val provider: Provider = Provider.ZAi

    private val api = ZCodeResetApi(httpClient, clock, log, zCodeHost)

    private val holds = AskHolds()

    override suspend fun read(credentials: ProviderCredentials): ResetRead {
        val signIn =
            when (val zCode = credentials.zCode ?: ZCodeSignIn.Missing) {
                ZCodeSignIn.Missing -> return ResetRead.Known(SIGN_IN_NEEDED)
                ZCodeSignIn.Unavailable -> return ResetRead.Failed
                is ZCodeSignIn.Ready -> zCode
            }
        return when (val status = api.status(signIn, attemptKey = null)) {
            is ZCodeStatus.Read -> ResetRead.Known(availability(status))
            ZCodeStatus.Refused -> ResetRead.Known(SIGN_IN_NEEDED)
            else -> ResetRead.Failed
        }
    }

    override suspend fun prepare(
        credentials: ProviderCredentials,
        poolId: String,
        attemptKey: String,
    ): ResetPreparation {
        val type =
            ZCodeResetType.ofPool(poolId)
                ?: return ResetPreparation.Stopped(RedeemOutcome.Unsupported)
        val signIn =
            when (val found = signInOf(credentials)) {
                is SignIn.Ready -> found.zCode
                is SignIn.Missing -> return ResetPreparation.Stopped(found.outcome)
            }
        val status = api.status(signIn, attemptKey)
        if (status !is ZCodeStatus.Read) return ResetPreparation.Stopped(status.failure())
        val expiries = status.expiries(type)
        return if (expiries.isEmpty()) ResetPreparation.Stopped(RedeemOutcome.NoCredit)
        else ResetPreparation.Ready(ResetTarget(poolId, expiries.first(), expiries.size))
    }

    override suspend fun send(
        credentials: ProviderCredentials,
        target: ResetTarget,
        attemptKey: String,
    ): RedeemOutcome {
        val type = ZCodeResetType.ofPool(target.id) ?: return RedeemOutcome.Unsupported
        val signIn =
            when (val found = signInOf(credentials)) {
                is SignIn.Ready -> found.zCode
                is SignIn.Missing -> return found.outcome
            }
        if (ResetDeadline.isOver()) return RedeemOutcome.Failed(QuotaErrorKind.Unknown)
        val outcome = api.use(signIn, type, attemptKey, target.leftAfterUse)
        if (outcome is RedeemOutcome.Success) api.markHistoryRead(signIn)
        return outcome
    }

    /** The ZCode sign-in, or why there is none. Nothing was used then. */
    private fun signInOf(credentials: ProviderCredentials): SignIn =
        when (val zCode = credentials.zCode ?: ZCodeSignIn.Missing) {
            ZCodeSignIn.Missing -> SignIn.Missing(RedeemOutcome.SignInAgain)
            ZCodeSignIn.Unavailable -> SignIn.Missing(RedeemOutcome.Failed(QuotaErrorKind.Network))
            is ZCodeSignIn.Ready -> SignIn.Ready(zCode)
        }

    private sealed interface SignIn {
        class Ready(val zCode: ZCodeSignIn.Ready) : SignIn

        class Missing(val outcome: RedeemOutcome) : SignIn
    }

    override suspend fun ask(credentials: ProviderCredentials): AskOutcome {
        val signIn =
            when (val found = askerOf(credentials)) {
                is Asker.Ready -> found.zCode
                is Asker.Missing -> return found.outcome
            }
        val held = holds.until(signIn, clock.now())
        if (held != null || !holds.startAsking(signIn)) return AskOutcome.NotYet(held)
        return try {
            val key = holds.retryKey(signIn) ?: Uuid.random().toString()
            val answer = send(signIn, key)
            holds.keepKey(signIn, key.takeIf { answer.canSendAgain })
            holds.hold(signIn, answer.nextAt, clock.now())
            answer.outcome
        } finally {
            holds.stopAsking(signIn)
        }
    }

    override suspend fun askOnce(credentials: ProviderCredentials, key: String): AskAnswer =
        when (val found = askerOf(credentials)) {
            is Asker.Ready -> send(found.zCode, key)
            // Nothing was sent, so an older request with this key can still be open.
            is Asker.Missing -> AskAnswer(found.outcome, canSendAgain = true)
        }

    private suspend fun send(signIn: ZCodeSignIn.Ready, key: String): AskAnswer {
        val ask = api.opportunity(signIn, key)
        val now = clock.now()
        return when (val outcome = ask.outcome) {
            is AskOutcome.NotYet -> {
                // As ZCode: never sooner than 5 minutes, and 10 when the server names no time.
                val until = maxOf(outcome.retryAfter ?: now.plus(DECLINE_HOLD), now.plus(MIN_HOLD))
                AskAnswer(AskOutcome.NotYet(until), nextAt = until)
            }
            AskOutcome.Throttled -> AskAnswer(outcome, nextAt = now.plus(THROTTLED_HOLD))
            else -> AskAnswer(outcome, canSendAgain = ask.passing)
        }
    }

    /** The ZCode sign-in to ask with, or why there is none. */
    private fun askerOf(credentials: ProviderCredentials): Asker =
        when (val zCode = credentials.zCode ?: ZCodeSignIn.Missing) {
            ZCodeSignIn.Missing -> Asker.Missing(AskOutcome.Failed(QuotaErrorKind.Auth))
            ZCodeSignIn.Unavailable -> Asker.Missing(AskOutcome.Failed(QuotaErrorKind.Network))
            is ZCodeSignIn.Ready -> Asker.Ready(zCode)
        }

    private sealed interface Asker {
        class Ready(val zCode: ZCodeSignIn.Ready) : Asker

        class Missing(val outcome: AskOutcome) : Asker
    }

    private fun availability(status: ZCodeStatus.Read) =
        ResetAvailability(
            pools =
                ZCodeResetType.entries.map { type ->
                    val expiries = status.expiries(type)
                    ResetPool(
                        id = type.poolId,
                        label = type.label,
                        available = expiries.size,
                        scope = ResetScope.of(type.window),
                        expiries = expiries,
                    )
                },
            canAskForMore = true,
        )

    companion object {
        const val ZCODE_HOST: String = "https://zcode.z.ai"
        private val THROTTLED_HOLD: Duration = 10.minutes
        private val DECLINE_HOLD: Duration = 10.minutes
        private val MIN_HOLD: Duration = 5.minutes
        private val SIGN_IN_NEEDED = ResetAvailability(emptyList(), requiresSignIn = true)
    }
}

/**
 * Until when each ZCode sign-in must not ask for a card, and which sign-ins have an ask on its way.
 * Z.AI rate limits asks per account, so a hold belongs to one sign-in, keyed by its JWT.
 */
private class AskHolds {
    private val holds = mutableMapOf<String, Instant>()
    private val asking = mutableSetOf<String>()
    private val retryKeys = mutableMapOf<String, String>()
    private val lock = SynchronizedObject()

    /** The key of an ask that failed in a way that may pass, to send again. */
    fun retryKey(signIn: ZCodeSignIn.Ready): String? = synchronized(lock) { retryKeys[signIn.jwt] }

    fun keepKey(signIn: ZCodeSignIn.Ready, key: String?) {
        synchronized(lock) {
            if (key != null) retryKeys[signIn.jwt] = key else retryKeys.remove(signIn.jwt)
        }
    }

    fun until(signIn: ZCodeSignIn.Ready, now: Instant): Instant? =
        synchronized(lock) { holds[signIn.jwt]?.takeIf { it > now } }

    fun hold(signIn: ZCodeSignIn.Ready, until: Instant?, now: Instant) {
        synchronized(lock) {
            if (until != null && until > now) holds[signIn.jwt] = until
            else holds.remove(signIn.jwt)
        }
    }

    /** False when an ask of this sign-in is already on its way. */
    fun startAsking(signIn: ZCodeSignIn.Ready): Boolean =
        synchronized(lock) { asking.add(signIn.jwt) }

    fun stopAsking(signIn: ZCodeSignIn.Ready) {
        synchronized(lock) { asking.remove(signIn.jwt) }
    }
}
