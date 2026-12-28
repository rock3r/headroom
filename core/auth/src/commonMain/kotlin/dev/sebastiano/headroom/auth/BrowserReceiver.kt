package dev.sebastiano.headroom.auth

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Waits on this computer for the browser of a sign-in that another computer makes, as with Headroom
 * Hub. That computer has to know the [port] before it can say which page to open.
 */
public interface BrowserReceiver : AutoCloseable {
    public val port: Int

    /**
     * Whether [url] is safe to open: a page of the provider, which sends the browser back to here
     * with this [state].
     */
    public fun accepts(url: String, state: String): Boolean

    /**
     * Waits until the browser comes back.
     *
     * @throws AuthException.SignInFailed when it brings an error or another [state].
     * @throws AuthException.TimedOut when it does not come.
     */
    public suspend fun awaitReturn(state: String): BrowserReturn
}

/** The browser is back, and waits for one of the two answers. */
public interface BrowserReturn : AutoCloseable {
    /** The whole address that the browser came to, for whoever makes the sign-in. */
    public val address: String

    /** Sends the browser on to the app. */
    public suspend fun sendToApp()

    public suspend fun showFailure()
}

internal class LoopbackReceiver(
    private val spec: BrowserOAuthSpec,
    private val server: LoopbackServer,
    private val returnUrl: String,
    private val ioDispatcher: CoroutineDispatcher,
    private val bringAppToFront: () -> Unit,
) : BrowserReceiver {
    override val port: Int = server.port
    private val redirectUri = spec.loopbackRedirectUri(port)

    override fun accepts(url: String, state: String): Boolean {
        val expected =
            WebUri.parseOrNull(spec.authorizeUrl(redirectUri, Pkce("", ""), state)) ?: return false
        val page = WebUri.parseOrNull(url) ?: return false
        val query = url.substringBefore('#').substringAfter('?', "").split('&')
        // Twice the same name is not safe: this app and the provider could read another one.
        fun value(name: String) =
            query.map(::parseQuery).mapNotNull { it[name] }.singleOrNull().orEmpty()
        return state.isNotBlank() &&
            page.scheme == "https" &&
            page.host?.lowercase() == expected.host &&
            page.port == expected.port &&
            value("redirect_uri") == redirectUri &&
            value("state") == state
    }

    override suspend fun awaitReturn(state: String): BrowserReturn =
        Return(server.awaitCallback(state), state)

    override fun close(): Unit = server.close()

    private inner class Return(private val callback: LoopbackCallback, state: String) :
        BrowserReturn {
        override val address: String =
            urlWithQuery(redirectUri, listOf("code" to callback.code, "state" to state))

        override suspend fun sendToApp() {
            if (callback.isNavigation) return answer(CallbackPage.redirect(returnUrl))
            answer(CallbackPage.returnToApp(returnUrl))
            bringAppToFront()
        }

        override suspend fun showFailure() =
            answer(
                CallbackPage.failure(
                    "Sign-in could not be completed. Go back to Headroom and try again.",
                    returnUrl,
                ),
            )

        override fun close() = callback.close()

        private suspend fun answer(page: CallbackPage) =
            withContext(ioDispatcher) { callback.respond(page) }
    }
}
