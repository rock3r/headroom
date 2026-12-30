package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.auth.AuthException
import dev.sebastiano.headroom.auth.AuthMethods
import dev.sebastiano.headroom.auth.CredentialKind
import dev.sebastiano.headroom.auth.TokenSet
import dev.sebastiano.headroom.auth.TokenStore
import dev.sebastiano.headroom.hub.accounts.ForgetfulHubMemory
import dev.sebastiano.headroom.hub.accounts.ForgetfulHubState
import dev.sebastiano.headroom.hub.accounts.HubLink
import dev.sebastiano.headroom.hub.client.NetworkHubConnector
import dev.sebastiano.headroom.model.AlertPreferences
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.SettingsRepository
import dev.sebastiano.headroom.signin.AuthSignInSteps
import dev.sebastiano.headroom.signin.BrowserSession
import dev.sebastiano.headroom.signin.DeviceSession
import dev.sebastiano.headroom.signin.SignInSteps
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.datetime.TimeZone

/**
 * The parts of a Headroom that only plays: the demo accounts are signed in, every control works on
 * them, and nothing reaches a provider. The Mac app uses it for a design critique.
 */
internal fun sampleParts(
    tokenStore: TokenStore,
    settings: SettingsRepository,
    alerts: AlertPreferences,
    clock: () -> Instant = Clock.System::now,
    zone: () -> TimeZone = TimeZone::currentSystemDefault,
    compute: CoroutineDispatcher = Dispatchers.Default,
    openHub: (CoroutineScope) -> HubLink = {
        HubLink(
            LocalOnlyConnector(NetworkHubConnector()),
            ForgetfulHubMemory(),
            ForgetfulHubState(),
            it,
        )
    },
    onClose: () -> Unit = {},
): HeadroomParts {
    val accounts = SampleAccounts(SampleResets(clock()), clock, zone)
    return HeadroomParts(
        repository = accounts,
        tokenStore = tokenStore,
        signInSteps = SampleSignInSteps(),
        settings = settings,
        alerts = alerts,
        resetProvider = accounts.resetProvider,
        startZCode = { SampleDeviceSession(Provider.ZAi) },
        startCursor = { SampleDeviceSession(Provider.Grok) },
        clock = clock,
        zone = zone,
        compute = compute,
        openHub = openHub,
        onClose = onClose,
    )
}

/**
 * Sign-ins that start as the real ones do and ask no provider. A pasted code or a key finishes one.
 * A device code waits for as long as the user does, since nobody can confirm it.
 */
private class SampleSignInSteps(
    private val real: SignInSteps = AuthSignInSteps(AuthMethods()),
) : SignInSteps by real {
    override suspend fun startBrowser(provider: Provider): BrowserSession =
        SampleBrowserSession(provider)

    override suspend fun startDeviceCode(provider: Provider): DeviceSession =
        SampleDeviceSession(provider)
}

private class SampleBrowserSession(private val provider: Provider) : BrowserSession {
    private val code = CompletableDeferred<Unit>()
    override val authorizeUrl: String = "https://example.com/oauth/authorize"

    override fun submitPastedCode(code: String) {
        if (code.isBlank()) throw AuthException.SignInFailed("Enter a code")
        this.code.complete(Unit)
    }

    override suspend fun awaitTokens(onCodeReceived: () -> Unit): TokenSet {
        code.await()
        onCodeReceived()
        return TokenSet(
            provider = provider,
            kind = CredentialKind.OAuth,
            accessToken = "sample",
            refreshToken = null,
            expiresAt = null,
            label = "alex@example.com",
        )
    }

    override fun close() {
        code.cancel()
    }
}

private class SampleDeviceSession(provider: Provider) : DeviceSession {
    override val userCode: String = "HDRM-7K2Q"

    /** Shown, but never opened: whoever uses this Headroom keeps its links to itself. */
    override val verificationUrl: String =
        when (provider) {
            Provider.Copilot -> "https://github.com/login/device"
            Provider.Kimi -> "https://www.kimi.com/code/authorize_device"
            Provider.Muse -> "https://auth.meta.com/device"
            Provider.ZAi -> "https://zcode.z.ai"
            else -> "https://cursor.com"
        }

    override suspend fun awaitTokens(): TokenSet = awaitCancellation()
}
