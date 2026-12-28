package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.hub.protocol.LiveAccount
import dev.sebastiano.headroom.hub.protocol.LiveAttemptState
import dev.sebastiano.headroom.hub.protocol.LiveCapability
import dev.sebastiano.headroom.hub.protocol.LiveError
import dev.sebastiano.headroom.hub.protocol.LiveQuota
import dev.sebastiano.headroom.hub.protocol.LiveResetPool
import dev.sebastiano.headroom.hub.protocol.LiveResetStatus
import dev.sebastiano.headroom.hub.protocol.LiveResetTiming
import dev.sebastiano.headroom.hub.protocol.LiveResets
import dev.sebastiano.headroom.hub.protocol.LiveWindow
import dev.sebastiano.headroom.hub.protocol.LiveWindowKind
import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.AccountState
import dev.sebastiano.headroom.model.AuthFailureReason
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.QuotaBalance
import dev.sebastiano.headroom.model.QuotaErrorKind
import dev.sebastiano.headroom.model.QuotaSnapshot
import dev.sebastiano.headroom.model.QuotaWindow
import dev.sebastiano.headroom.model.ResetAvailability
import dev.sebastiano.headroom.model.ResetPool
import dev.sebastiano.headroom.model.ResetPoolStatus
import dev.sebastiano.headroom.model.ResetScope
import dev.sebastiano.headroom.model.ResetTiming
import dev.sebastiano.headroom.model.WindowKind
import dev.sebastiano.headroom.model.WindowPart
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** The hub's message as the app's own type, or null when this app does not know the provider. */
internal fun LiveAccount.toState(): AccountState? {
    val provider = Provider.fromId(provider) ?: return null
    return AccountState(
        account = Account(id, provider, label, nickname),
        snapshot = quota?.toSnapshot(provider, id, hasOpenAttempt),
        lastError = error?.toModel(),
        isRefreshing = isRefreshing,
        authReason = if (isKeyExpired) AuthFailureReason.KeyExpired else null,
        canUseResets = LiveCapability.USE_RESET in can,
    )
}

/** The user can still open the resets then, to settle it. */
private val LiveAccount.hasOpenAttempt: Boolean
    get() = attempts.any { it.state == LiveAttemptState.Unconfirmed }

private fun LiveQuota.toSnapshot(
    provider: Provider,
    accountId: String,
    hasOpenAttempt: Boolean,
) =
    QuotaSnapshot(
        provider = provider,
        accountId = accountId,
        planLabel = plan,
        windows = windows.map { it.toModel() },
        fetchedAt = fetchedAt.toInstant(),
        balance = balance?.let { QuotaBalance(it.amount, it.unit) },
        resets = resets?.toModel(hasOpenAttempt),
        resetsReadFailed = resetsReadFailed,
        cursorLinked = cursorLinked,
        cursorReadFailed = cursorReadFailed,
        sharesCursorPool = sharesCursorPool,
    )

private fun LiveWindow.toModel() =
    QuotaWindow(
        id = id,
        label = label,
        kind = kind.toModel(),
        usedPercent = usedPercent,
        resetsAt = resetsAt?.toInstant(),
        length = lengthSeconds?.seconds,
        group = group,
        isUnlimited = isUnlimited,
        usedAmount = usedAmount,
        limitAmount = limitAmount,
        amountUnit = amountUnit,
        expiresAt = expiresAt?.toInstant(),
        isRecognised = isRecognised,
        isSecondary = isSecondary,
        parts = parts.map { WindowPart(it.id, it.label, it.usedPercent, it.colorSlot) },
    )

private fun LiveResets.toModel(hasOpenAttempt: Boolean) =
    ResetAvailability(
        pools = pools.map { it.toModel(hasOpenAttempt) },
        requiresSignIn = requiresSignIn,
        canAskForMore = canAskForMore,
        ineligibleReason = ineligibleReason,
    )

/**
 * Without a ticket, the hub would use none of these resets now: it waits for the numbers from after
 * the last one.
 */
private fun LiveResetPool.toModel(hasOpenAttempt: Boolean) =
    ResetPool(
        id = id,
        label = label,
        available = available,
        scope = ResetScope(coversKinds?.mapTo(mutableSetOf()) { it.toModel() }, coversWindows),
        expiries = expiries.map { it.toInstant() },
        total = total,
        status =
            if (status == LiveResetStatus.Ready && anyTicket == null && !hasOpenAttempt) {
                ResetPoolStatus.NotUsableYet
            } else {
                status.toModel()
            },
        timing = timing?.toModel(),
    )

private fun Long.toInstant() = Instant.fromEpochMilliseconds(this)

private fun LiveError.toModel() =
    when (this) {
        LiveError.SignIn -> QuotaErrorKind.Auth
        LiveError.Access -> QuotaErrorKind.Access
        LiveError.RateLimited -> QuotaErrorKind.RateLimited
        LiveError.Network -> QuotaErrorKind.Network
        LiveError.Unreadable -> QuotaErrorKind.Parse
        LiveError.Unknown -> QuotaErrorKind.Unknown
    }

private fun LiveWindowKind.toModel() =
    when (this) {
        LiveWindowKind.Session -> WindowKind.Session
        LiveWindowKind.Daily -> WindowKind.Daily
        LiveWindowKind.Weekly -> WindowKind.Weekly
        LiveWindowKind.Monthly -> WindowKind.Monthly
        LiveWindowKind.Credit -> WindowKind.Credit
        LiveWindowKind.Other -> WindowKind.Other
    }

private fun LiveResetStatus.toModel() =
    when (this) {
        LiveResetStatus.Ready -> ResetPoolStatus.Ready
        LiveResetStatus.WaitingForLimit -> ResetPoolStatus.WaitingForLimit
        LiveResetStatus.Queued -> ResetPoolStatus.Queued
        LiveResetStatus.Paused -> ResetPoolStatus.Paused
        LiveResetStatus.NotUsableYet -> ResetPoolStatus.NotUsableYet
    }

private fun LiveResetTiming.toModel() =
    when (this) {
        LiveResetTiming.AtLimit -> ResetTiming.AtLimit
        LiveResetTiming.AnyTime -> ResetTiming.AnyTime
        LiveResetTiming.Unknown -> null
    }
