package dev.sebastiano.headroom.auth

import dev.sebastiano.headroom.model.Provider

/**
 * One browser sign-in, without the listener for its redirect: the pages to open, and the exchange
 * of the code that comes back. The PKCE verifier stays in here.
 */
public class BrowserAuthorization
internal constructor(
    private val spec: BrowserOAuthSpec,
    private val pkce: Pkce,
    /** Comes back with the code, and proves that the code is for this sign-in. */
    public val state: String,
    private val port: Int,
) {
    private val loopbackRedirectUri = spec.loopbackRedirectUri(port)

    public val provider: Provider
        get() = spec.provider

    /** The page that redirects the browser to its own computer. */
    public val authorizeUrl: String = spec.authorizeUrl(loopbackRedirectUri, pkce, state)

    /** The page that shows a code to paste, or null when the provider has none. */
    public val manualAuthorizeUrl: String? =
        spec.manualRedirectUri?.let { spec.authorizeUrl(it, pkce, state) }

    /**
     * Exchanges what the user pasted for tokens: the whole address of the page after the sign-in,
     * or `code#state`. The state must be there and right.
     *
     * @throws AuthException.SignInFailed when the text is not for this sign-in. The user can try
     *   again with other text.
     */
    public suspend fun exchangePasted(input: String): TokenSet =
        exchange(read(input, requireState = true))

    /** @throws AuthException.SignInFailed when [input] is not a code for this sign-in. */
    internal fun read(input: String, requireState: Boolean = spec.pasteRequiresState): Code {
        val parsed = PastedCode.parse(input)
        when {
            parsed.error != null ->
                throw AuthException.SignInFailed("Sign-in was canceled or failed: ${parsed.error}")
            parsed.code == null -> throw AuthException.SignInFailed("No authorization code found")
            parsed.state == null && requireState ->
                throw AuthException.SignInFailed(
                    if (spec.pasteRequiresState) "Paste the whole code, including the part after #"
                    else "Paste the whole address of the page",
                )
            parsed.state != null && parsed.state != state ->
                throw AuthException.SignInFailed("Invalid state parameter")
        }
        return Code(checkNotNull(parsed.code), redirectUriFor(parsed))
    }

    internal suspend fun exchange(code: Code): TokenSet =
        spec.exchange(code.value, code.redirectUri, pkce, state)

    /** Exchanges a code that a redirect brought. */
    internal suspend fun exchangeRedirect(code: String): TokenSet =
        spec.exchange(code, loopbackRedirectUri, pkce, state)

    /**
     * The redirect URI the pasted code was issued for. A pasted loopback callback URL came from
     * [authorizeUrl]; anything else came from the manual page, when there is one.
     */
    private fun redirectUriFor(parsed: PastedCode): String {
        val fromLoopback = parsed.url?.let(::isLoopbackCallback) ?: false
        return if (fromLoopback) loopbackRedirectUri
        else spec.manualRedirectUri ?: loopbackRedirectUri
    }

    private fun isLoopbackCallback(url: String): Boolean {
        val uri = WebUri.parseOrNull(url) ?: return false
        val path = uri.path.ifEmpty { "/" }
        return uri.scheme == "http" &&
            uri.host in LOOPBACK_HOSTS &&
            uri.port == port &&
            path == spec.loopback.path
    }

    /** A code, and the redirect URI that the exchange must repeat. */
    internal class Code(val value: String, val redirectUri: String)

    private companion object {
        val LOOPBACK_HOSTS = setOf("localhost", "127.0.0.1", "[::1]", "::1")
    }
}
