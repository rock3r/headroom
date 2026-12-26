package dev.sebastiano.headroom.quota

import dev.sebastiano.headroom.model.RedeemOutcome
import kotlin.time.Clock
import kotlin.time.Instant

internal val FIXED_NOW: Instant = Instant.parse("2026-04-03T12:00:00Z")
internal val FIXED_CLOCK: Clock = fixedClock(FIXED_NOW)

/** A clock that always reads [at]. */
internal fun fixedClock(at: Instant): Clock =
    object : Clock {
        override fun now(): Instant = at
    }

/** An HTTP client that answers every request the same way and records what it was sent. */
internal class FakeQuotaHttpClient(private val respond: (QuotaHttpRequest) -> QuotaHttpResponse) :
    QuotaHttpClient {
    val requests = mutableListOf<QuotaHttpRequest>()

    override suspend fun execute(request: QuotaHttpRequest): QuotaHttpResponse {
        requests += request
        return respond(request)
    }
}

/** Prepares a reset of [poolId] and sends it, as the app does in one go when nothing is open. */
internal suspend fun ResetRedeemer.redeem(
    credentials: ProviderCredentials,
    poolId: String,
    attemptKey: String,
): RedeemOutcome =
    when (val prepared = prepare(credentials, poolId, attemptKey)) {
        is ResetPreparation.Ready -> send(credentials, prepared.target, attemptKey)
        is ResetPreparation.Stopped -> prepared.outcome
    }
