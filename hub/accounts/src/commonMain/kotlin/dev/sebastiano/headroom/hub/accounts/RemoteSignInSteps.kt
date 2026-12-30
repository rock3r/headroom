package dev.sebastiano.headroom.hub.accounts

import dev.sebastiano.headroom.auth.AuthMethod
import dev.sebastiano.headroom.auth.AuthMethods
import dev.sebastiano.headroom.auth.BrowserReceiver
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.signin.AuthSignInSteps

/** What this device does in a sign-in that the hub makes. */
public interface RemoteSignInSteps {
    /** Waits for the browser, or null when [provider] does not send it back. */
    public suspend fun receive(provider: Provider): BrowserReceiver?

    /** Whether [url] is on a site where users of [provider] type a code. */
    public fun isCodePage(provider: Provider, url: String): Boolean

    /** Whether [url] is on the site of [service], where the user signs in. */
    public fun isPageOf(service: LinkedServiceOnHub, url: String): Boolean

    public fun bringAppToFront()
}

public class AuthRemoteSignInSteps(
    private val methods: AuthMethods = AuthMethods(),
    private val returnUrl: String = AuthSignInSteps.RETURN_URL,
    private val toFront: () -> Unit = {},
) : RemoteSignInSteps {
    override suspend fun receive(provider: Provider): BrowserReceiver? =
        (methods.remote(provider) as? AuthMethod.Browser)?.flow?.receive(returnUrl, toFront)

    override fun isCodePage(provider: Provider, url: String): Boolean =
        methods.isCodePage(provider, url)

    override fun isPageOf(service: LinkedServiceOnHub, url: String): Boolean =
        when (service) {
            LinkedServiceOnHub.ZCode -> methods.isZCodePage(url)
            LinkedServiceOnHub.Cursor -> methods.isCursorPage(url)
        }

    override fun bringAppToFront(): Unit = toFront()
}
