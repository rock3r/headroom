package dev.sebastiano.headroom.auth

import dev.sebastiano.headroom.model.Provider
import kotlin.time.Duration.Companion.seconds

/**
 * Grok (xAI) sign-in with a device code, for Headroom Hub: it needs no redirect to the computer
 * that asks. The tokens are the same as those of [grok]'s browser sign-in, which refreshes them.
 */
internal class GrokDeviceAuth(
    private val http: AuthHttpClient,
    private val grok: GrokOAuth,
    private val deviceEndpoint: String = DEVICE_URL,
    private val tokenEndpoint: String = GrokOAuth.TOKEN_URL,
) : DeviceCodeSpec {
    override val provider: Provider = Provider.Grok

    override suspend fun requestCode(): DeviceCodeGrant {
        val context = "xAI device code request"
        val json =
            http
                .postForm(
                    deviceEndpoint,
                    listOf("client_id" to GrokOAuth.CLIENT_ID, "scope" to GrokOAuth.SCOPE),
                )
                .successJson(context)
        return DeviceCodeGrant(
            userCode = json.requireString("user_code", context),
            deviceCode = json.requireString("device_code", context),
            verificationUri = xAiPage(json.requireString("verification_uri", context)),
            verificationUriComplete = json.string("verification_uri_complete")?.let(::xAiPage),
            interval = (json.long("interval") ?: DEFAULT_INTERVAL).coerceAtLeast(1).seconds,
            expiresIn = json.long("expires_in")?.seconds,
        )
    }

    override suspend fun poll(grant: DeviceCodeGrant): DevicePoll {
        val context = "xAI device sign-in"
        val response =
            http.postForm(
                tokenEndpoint,
                listOf(
                    "client_id" to GrokOAuth.CLIENT_ID,
                    "device_code" to grant.deviceCode,
                    "grant_type" to DEVICE_GRANT_TYPE,
                ),
            )
        if (response.isSuccessful) {
            return DevicePoll.Authorized(grok.tokens(response, context, requireRefresh = true))
        }
        return when (parseJsonObject(response.body, context).string("error")) {
            "authorization_pending" -> DevicePoll.Pending
            "slow_down" -> DevicePoll.SlowDown
            "expired_token" -> DevicePoll.Expired
            "access_denied" -> DevicePoll.Denied("xAI sign-in was denied")
            else -> throw response.rejected(context)
        }
    }

    /** The user opens this page and signs in there, so it must be xAI's own. */
    private fun xAiPage(url: String): String {
        val uri = WebUri.parseOrNull(url)
        if (uri?.scheme != "https" || uri.host?.endsWith(".x.ai") != true) {
            throw AuthException.InvalidResponse("Untrusted verification_uri")
        }
        return url
    }

    companion object {
        const val DEVICE_URL = "https://auth.x.ai/oauth2/device/code"
        const val DEVICE_GRANT_TYPE = "urn:ietf:params:oauth:grant-type:device_code"
        const val DEFAULT_INTERVAL = 5L
    }
}
