package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.RedeemOutcome
import dev.sebastiano.headroom.model.ResetAvailability
import dev.sebastiano.headroom.model.ResetPool
import dev.sebastiano.headroom.model.ResetScope
import dev.sebastiano.headroom.model.ResetTarget
import dev.sebastiano.headroom.quota.ProviderCredentials
import dev.sebastiano.headroom.quota.ResetClients
import dev.sebastiano.headroom.quota.ResetPreparation
import dev.sebastiano.headroom.quota.ResetRead
import dev.sebastiano.headroom.quota.ResetReader
import dev.sebastiano.headroom.quota.ResetRedeemer
import kotlin.time.Instant
import kotlin.time.TimeSource
import kotlinx.coroutines.currentCoroutineContext

internal const val POOL = "pool-1"

/** A provider with one kind of reset. [send] uses the one that it is told, as the real ones do. */
internal class FakeResets(override val provider: Provider) : ResetReader, ResetRedeemer {
    /** Each reset, by its ID, with its expiry. */
    var resets = emptyMap<String, Instant?>()
    /** A provider can go on to show a used reset. */
    val used = mutableSetOf<String>()
    var showsUsed = false
    var canRead = true
    val sent = mutableListOf<Pair<String, String>>()
    var answer: suspend (ResetTarget) -> RedeemOutcome = { use(it) }
    var checked: suspend (ResetTarget) -> RedeemOutcome = { RedeemOutcome.Unconfirmed }
    var beforeSend: suspend () -> Unit = {}

    /** What the provider's clock shows when it answers [prepare]. */
    var date: () -> Instant? = { null }
    var time: TimeSource = TimeSource.Monotonic

    val clients = ResetClients(listOf(this), listOf(this))

    private val left: List<ResetTarget>
        get() {
            val left = resets.filterKeys { it !in used }.entries
            return left
                .sortedBy { it.value ?: Instant.DISTANT_FUTURE }
                .map { ResetTarget(it.key, it.value, left.size) }
        }

    fun use(target: ResetTarget): RedeemOutcome {
        if (!used.add(target.id)) return RedeemOutcome.Success(null, replayed = true)
        return RedeemOutcome.Success(left.size)
    }

    override suspend fun read(credentials: ProviderCredentials): ResetRead {
        if (!canRead) return ResetRead.Failed
        val expiries = if (showsUsed) resets.values.toList() else left.map { it.expiresAt }
        val pool =
            ResetPool(
                id = POOL,
                label = "Reset",
                available = expiries.size,
                scope = ResetScope.Unknown,
                expiries = expiries.filterNotNull(),
            )
        return ResetRead.Known(ResetAvailability(listOf(pool)))
    }

    override suspend fun prepare(
        credentials: ProviderCredentials,
        poolId: String,
        attemptKey: String,
    ): ResetPreparation {
        currentCoroutineContext()[ProviderTime]?.note(date(), time.markNow(), time.markNow())
        return left.firstOrNull()?.let { ResetPreparation.Ready(it) }
            ?: ResetPreparation.Stopped(RedeemOutcome.NoCredit)
    }

    override suspend fun send(
        credentials: ProviderCredentials,
        target: ResetTarget,
        attemptKey: String,
    ): RedeemOutcome {
        sent += attemptKey to target.id
        beforeSend()
        return answer(target)
    }

    override suspend fun check(
        credentials: ProviderCredentials,
        target: ResetTarget,
        attemptKey: String,
    ): RedeemOutcome = checked(target)
}
