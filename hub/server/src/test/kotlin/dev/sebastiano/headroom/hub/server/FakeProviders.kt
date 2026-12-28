package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.auth.AuthHttpRequest
import dev.sebastiano.headroom.auth.AuthHttpResponse
import dev.sebastiano.headroom.auth.AuthMethods
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.QuotaErrorKind
import dev.sebastiano.headroom.model.QuotaResult
import dev.sebastiano.headroom.quota.ProviderCredentials
import dev.sebastiano.headroom.quota.QuotaFetcher
import dev.sebastiano.headroom.quota.QuotaFetchers
import dev.sebastiano.headroom.quota.ResetClients
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Clock

internal const val ACCESS_TOKEN = "test-access-token"
internal const val ZCODE_TOKEN = "test-zcode-token"
internal const val API_KEY = "test-api-key"

/** Claude, GitHub, Z.AI and ZCode, as far as a sign-in needs them. Nothing leaves this computer. */
internal class FakeProviders {
    val requests = CopyOnWriteArrayList<AuthHttpRequest>()
    @Volatile var claudeAccount = "claude-1"
    @Volatile var claudeOrganization = "org-1"
    @Volatile var claudeStatus = 200
    @Volatile var isCopilotApproved = false
    @Volatile var zCodeAccount = "zcode-1"
    @Volatile var isZCodeApproved = false
    @Volatile var beforeAnswer: suspend () -> Unit = {}
    @Volatile var quotaError: QuotaErrorKind? = null
    @Volatile var resets: ResetClients = ResetClients.None

    val access: ProviderAccess
        get() {
            val methods = AuthMethods(http = ::answer)
            val fetchers = Provider.entries.map(::Fetcher)
            return ProviderAccess(
                methods,
                methods.refreshers,
                QuotaFetchers(fetchers),
                resets,
            )
        }

    private suspend fun answer(request: AuthHttpRequest): AuthHttpResponse {
        requests += request
        beforeAnswer()
        val url = request.url
        return when {
            "claude.com" in url -> AuthHttpResponse(claudeStatus, claudeTokens())
            url.endsWith("/login/device/code") -> ok(GITHUB_CODE)
            url.endsWith("/login/oauth/access_token") ->
                ok(
                    if (isCopilotApproved) """{"access_token":"test-github-token"}"""
                    else """{"error":"authorization_pending"}""",
                )
            url.endsWith("/copilot_internal/v2/token") ->
                ok("""{"token":"$ACCESS_TOKEN","expires_at":4000000000}""")
            url.endsWith("/oauth/cli/init") -> ok(ZCODE_PAGE)
            "/oauth/cli/poll/" in url -> ok(zCodeAnswer())
            url.endsWith("/api/auth/z/login") ->
                ok("""{"code":200,"data":{"access_token":"$ACCESS_TOKEN","expires_in":3600}}""")
            else -> error("Nothing answers at $url")
        }
    }

    private fun ok(body: String) = AuthHttpResponse(200, body)

    private fun zCodeAnswer() =
        if (!isZCodeApproved) """{"code":0,"data":{"status":"pending"}}"""
        else
            """{"code":0,"data":{"status":"ready","token":"$ZCODE_TOKEN",""" +
                """"zai":{"access_token":"$REFRESH_TOKEN"},""" +
                """"user":{"id":"$zCodeAccount","email":"$zCodeAccount@example.com"}}}"""

    private fun claudeTokens() =
        """{"access_token":"$ACCESS_TOKEN","refresh_token":"$REFRESH_TOKEN",""" +
            """"expires_in":28800,"organization":{"uuid":"$claudeOrganization"},""" +
            """"account":{"uuid":"$claudeAccount",""" +
            """"email_address":"$claudeAccount@example.com"}}"""

    private inner class Fetcher(override val provider: Provider) : QuotaFetcher {
        override suspend fun fetch(credentials: ProviderCredentials): QuotaResult {
            val error = quotaError
            if (error != null) return QuotaResult.Failure(error, "test")
            if (credentials.accessToken.startsWith("wrong")) {
                return QuotaResult.Failure(QuotaErrorKind.Auth, "test")
            }
            return QuotaResult.Success(snapshot(Clock.System.now()).copy(provider = provider))
        }
    }

    private companion object {
        const val ZCODE_PAGE =
            """{"code":0,"data":{"flow_id":"f","poll_interval_sec":1,""" +
                """"authorize_url":"https://chat.z.ai/auth?flow=f"}}"""
        const val GITHUB_CODE =
            """{"user_code":"ABCD-1234","device_code":"d","interval":1,"expires_in":900,""" +
                """"verification_uri":"https://github.com/login/device"}"""
    }
}
