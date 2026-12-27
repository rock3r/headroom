package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.LiveAccount
import dev.sebastiano.headroom.hub.protocol.LiveBalance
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
        quota = state.snapshot?.toMessage(),
        error = state.lastError?.toMessage(),
        isKeyExpired = state.authReason == AuthFailureReason.KeyExpired,
        wasInterrupted = wasInterrupted,
        isUnsure = isUnsure,
        isRefreshing = state.isRefreshing,
        can = can,
    )
}

private fun QuotaSnapshot.toMessage() =
    LiveQuota(
        fetchedAt = fetchedAt.toEpochMilliseconds(),
        plan = planLabel,
        windows = windows.map { it.toMessage() },
        balance = balance?.let { LiveBalance(it.amount, it.unit) },
        resets = resets?.toMessage(),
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

private fun ResetAvailability.toMessage() =
    LiveResets(
        pools = pools.map { it.toMessage() },
        requiresSignIn = requiresSignIn,
        canAskForMore = canAskForMore,
        ineligibleReason = ineligibleReason,
    )

private fun ResetPool.toMessage() =
    LiveResetPool(
        id = id,
        label = label,
        available = available,
        total = total,
        status = status.toMessage(),
        timing = timing?.toMessage(),
        coversKinds = scope.kinds?.mapTo(mutableSetOf()) { it.toMessage() },
        coversWindows = scope.windowIds,
        expiries = expiries.map { it.toEpochMilliseconds() },
    )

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
