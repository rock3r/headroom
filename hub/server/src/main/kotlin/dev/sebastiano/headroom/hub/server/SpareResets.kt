package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.model.ExpiryLine
import dev.sebastiano.headroom.model.ResetAvailability
import dev.sebastiano.headroom.model.ResetPool
import dev.sebastiano.headroom.model.ResetPoolStatus
import dev.sebastiano.headroom.model.expiryLines
import kotlin.time.Duration
import kotlinx.html.FlowContent
import kotlinx.html.div
import kotlinx.html.p
import kotlinx.html.span

/** The kinds of resets that the account holds now. */
internal val ResetAvailability?.heldPools: List<ResetPool>
    get() = this?.pools.orEmpty().filter { it.available > 0 }

/** One line of an account's card: how many spare resets it has, and when the first one expires. */
internal fun FlowContent.spareResets(
    resets: ResetAvailability,
    readFailed: Boolean,
    age: (Long) -> Duration,
) {
    val pools = resets.heldPools
    div("limit") {
        span { +"Spare resets" }
        span("left") { +summary(pools) }
    }
    val expiry = pools.mapNotNull { it.soonestExpiry }.minOrNull()
    val first = if (pools.sumOf { it.available } == 1) "It expires" else "The first one expires"
    when {
        readFailed -> p("hint") { +"The hub could not read them in the last sync." }
        resets.ineligibleReason != null -> p("hint") { +resets.ineligibleReason.orEmpty() }
        expiry != null ->
            p("hint") { +"$first ${timeLeft(expiry, age)?.let { "in $it" } ?: "now"}" }
    }
}

/** One kind of spare resets, with the provider's name for it and all its dates. */
internal fun FlowContent.pool(pool: ResetPool, age: (Long) -> Duration) {
    div("limit") {
        span { +pool.label }
        span("left") { +summary(listOf(pool)) }
    }
    expiryLines(pool).forEach { p("hint") { +it.text(age) } }
}

/** For example "1 ready, 2 queued". */
private fun summary(pools: List<ResetPool>): String =
    ResetPoolStatus.entries
        .mapNotNull { status ->
            val count = pools.filter { it.status == status }.sumOf { it.available }
            if (count == 0) null else "$count ${status.word}"
        }
        .joinToString(", ")
        .ifEmpty { "None" }

private val ResetPoolStatus.word: String
    get() =
        when (this) {
            ResetPoolStatus.Ready -> "ready"
            ResetPoolStatus.WaitingForLimit -> "ready at a limit"
            ResetPoolStatus.Queued -> "queued"
            ResetPoolStatus.Paused -> "paused"
            ResetPoolStatus.NotUsableYet -> "not usable yet"
        }

private fun ExpiryLine.text(age: (Long) -> Duration): String =
    when (this) {
        is ExpiryLine.At -> {
            val left = timeLeft(at, age)?.let { "in $it" } ?: "now"
            "$count ${if (count == 1) "expires" else "expire"} $left"
        }
        is ExpiryLine.NoExpiry -> "$count without an expiry date"
        is ExpiryLine.More -> "$count more"
    }
