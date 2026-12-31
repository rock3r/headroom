package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.LiveAccount
import dev.sebastiano.headroom.hub.protocol.LiveAttempt
import dev.sebastiano.headroom.hub.protocol.LiveBalance
import dev.sebastiano.headroom.hub.protocol.LiveDoubt
import dev.sebastiano.headroom.hub.protocol.LiveError
import dev.sebastiano.headroom.hub.protocol.LiveQuota
import dev.sebastiano.headroom.hub.protocol.LiveResetPool
import dev.sebastiano.headroom.hub.protocol.LiveResetStatus
import dev.sebastiano.headroom.hub.protocol.LiveResetTiming
import dev.sebastiano.headroom.hub.protocol.LiveResets
import dev.sebastiano.headroom.hub.protocol.LiveWindow
import dev.sebastiano.headroom.hub.protocol.LiveWindowKind
import dev.sebastiano.headroom.hub.protocol.LiveWindowPart
import dev.sebastiano.headroom.model.AuthFailureReason
import dev.sebastiano.headroom.model.QuotaErrorKind
import dev.sebastiano.headroom.model.QuotaSnapshot
import dev.sebastiano.headroom.model.QuotaWindow
import dev.sebastiano.headroom.model.ResetAvailability
import dev.sebastiano.headroom.model.ResetPool
import dev.sebastiano.headroom.model.ResetPoolStatus
import dev.sebastiano.headroom.model.ResetTiming
import dev.sebastiano.headroom.model.WindowKind

/** This account as the apps get it. @param can see [LiveAccount.can]. */
internal fun HubAccount.toMessage(can: Set<String>): LiveAccount {
    val account = state.account
    return LiveAccount(
        id = account.id,
        provider = account.provider.id,
        providerName = account.provider.displayName,
        label = account.label,
        nickname = account.nickname,
        quota = state.snapshot?.toMessage(resets.tickets),
        error = state.lastError?.toMessage(),
        isKeyExpired = state.authReason == AuthFailureReason.KeyExpired,
        wasInterrupted = wasInterrupted,
        isUnsure = isUnsure,
        needsCheck = needsCheck,
        isRefreshing = state.isRefreshing,
        can = can,
        attempts = resets.attempts.map { it.toMessage() },
        mark = mark,
    )
}

internal fun ResetAttemptEntity.toMessage(): LiveAttempt =
    LiveAttempt(
        key = attemptKey,
        poolId = poolId,
        poolLabel = poolLabel,
        state = state,
        at = at,
        expiresAt = expiresAt,
        isAutomatic = isAutomatic,
        answer = answer,
        resetsLeft = resetsLeft,
        retryAt = retryAt,
        can = actions,
    )

private fun QuotaSnapshot.toMessage(tickets: Map<String, PoolTicket>) =
    LiveQuota(
        fetchedAt = fetchedAt.toEpochMilliseconds(),
        plan = planLabel,
        windows = windows.map { it.toMessage() },
        balance = balance?.let { LiveBalance(it.amount, it.unit) },
        resets = resets?.toMessage(tickets),
        resetsReadFailed = resetsReadFailed,
        cursorLinked = cursorLinked,
        cursorReadFailed = cursorReadFailed,
        sharesCursorPool = sharesCursorPool,
    )

private fun QuotaWindow.toMessage() =
    LiveWindow(
        id = id,
        label = label,
        kind = kind.toMessage(),
        usedPercent = usedPercent,
        resetsAt = resetsAt?.toEpochMilliseconds(),
        lengthSeconds = length?.inWholeSeconds,
        group = group,
        isUnlimited = isUnlimited,
        usedAmount = usedAmount,
        limitAmount = limitAmount,
        amountUnit = amountUnit,
        expiresAt = expiresAt?.toEpochMilliseconds(),
        isRecognised = isRecognised,
        isSecondary = isSecondary,
        parts = parts.map { LiveWindowPart(it.id, it.label, it.usedPercent, it.colorSlot) },
    )

private fun ResetAvailability.toMessage(tickets: Map<String, PoolTicket>) =
    LiveResets(
        pools = pools.map { it.toMessage(tickets[it.id]) },
        requiresSignIn = requiresSignIn,
        canAskForMore = canAskForMore,
        ineligibleReason = ineligibleReason,
    )

private fun ResetPool.toMessage(ticket: PoolTicket?): LiveResetPool {
    val usedAt = ticket?.usedAt
    return LiveResetPool(
        id = id,
        label = label,
        available = available,
        total = total,
        status = status.toMessage(),
        timing = timing?.toMessage(),
        coversKinds = scope.kinds?.mapTo(mutableSetOf()) { it.toMessage() },
        coversWindows = scope.windowIds,
        expiries = expiries.map { it.toEpochMilliseconds() },
        ticket = ticket?.id?.takeIf { usedAt == null },
        doubt = usedAt?.let { LiveDoubt(ticket.id, it.toEpochMilliseconds()) },
    )
}

private fun QuotaErrorKind.toMessage() =
    when (this) {
        QuotaErrorKind.Auth -> LiveError.SignIn
        QuotaErrorKind.Access -> LiveError.Access
        QuotaErrorKind.RateLimited -> LiveError.RateLimited
        QuotaErrorKind.Network -> LiveError.Network
        QuotaErrorKind.Parse -> LiveError.Unreadable
        QuotaErrorKind.Unknown -> LiveError.Unknown
    }

private fun WindowKind.toMessage() =
    when (this) {
        WindowKind.Session -> LiveWindowKind.Session
        WindowKind.Daily -> LiveWindowKind.Daily
        WindowKind.Weekly -> LiveWindowKind.Weekly
        WindowKind.Monthly -> LiveWindowKind.Monthly
        WindowKind.Credit -> LiveWindowKind.Credit
        WindowKind.Other -> LiveWindowKind.Other
    }

private fun ResetPoolStatus.toMessage() =
    when (this) {
        ResetPoolStatus.Ready -> LiveResetStatus.Ready
        ResetPoolStatus.WaitingForLimit -> LiveResetStatus.WaitingForLimit
        ResetPoolStatus.Queued -> LiveResetStatus.Queued
        ResetPoolStatus.Paused -> LiveResetStatus.Paused
        ResetPoolStatus.NotUsableYet -> LiveResetStatus.NotUsableYet
    }

private fun ResetTiming.toMessage() =
    when (this) {
        ResetTiming.AtLimit -> LiveResetTiming.AtLimit
        ResetTiming.AnyTime -> LiveResetTiming.AnyTime
    }
