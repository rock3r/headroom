package dev.sebastiano.headroom.data.account

import dev.sebastiano.headroom.auth.AuthException
import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.QuotaErrorKind
import dev.sebastiano.headroom.model.RedeemOutcome
import dev.sebastiano.headroom.quota.ProviderCredentials
import kotlinx.io.IOException

/** The sign-in for a request about an account's resets. */
public sealed interface ResetCredentials {
    public class Ready(public val value: ProviderCredentials) : ResetCredentials

    /** There is no sign-in that works now: [outcome] says why. Nothing was sent. */
    public class Missing(public val outcome: RedeemOutcome) : ResetCredentials
}

/** The sign-in of [account] to read or use its resets, refreshed when needed. */
public suspend fun AccountQuotaFetcher.resetCredentials(account: Account): ResetCredentials =
    try {
        ResetCredentials.Ready(providerCredentials(account))
    } catch (failure: AuthException) {
        ResetCredentials.Missing(failure.toOutcome())
    } catch (_: IOException) {
        ResetCredentials.Missing(RedeemOutcome.Failed(QuotaErrorKind.Unknown))
    }

private fun AuthException.toOutcome(): RedeemOutcome =
    when (this) {
        is AuthException.Network,
        is AuthException.TimedOut -> RedeemOutcome.Failed(QuotaErrorKind.Network)
        is AuthException.Rejected ->
            if (requiresSignIn) RedeemOutcome.SignInAgain
            else RedeemOutcome.Failed(QuotaErrorKind.Unknown)
        is AuthException.NotSignedIn,
        is AuthException.SignInExpired,
        is AuthException.SignInFailed -> RedeemOutcome.SignInAgain
        is AuthException.InvalidResponse -> RedeemOutcome.Failed(QuotaErrorKind.Parse)
    }
