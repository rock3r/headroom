package dev.sebastiano.headroom.auth

import dev.sebastiano.headroom.model.Provider
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer

class GrokDeviceAuthTest {
    private val now = Instant.parse("2026-09-27T12:00:00Z")
    private val server = MockWebServer()
    private lateinit var grok: GrokDeviceAuth

    @BeforeTest
    fun setUp() {
        server.start()
        val http = KtorAuthHttpClient()
        grok =
            GrokDeviceAuth(
                http = http,
                grok = GrokOAuth(http, fixedClock(now)),
                deviceEndpoint = server.url("/oauth2/device/code").toString(),
                tokenEndpoint = server.url("/oauth2/token").toString(),
            )
    }

    @AfterTest
    fun tearDown() {
        server.close()
    }

    @Test
    fun `requesting a code sends the xAI client and scopes`() = runTest {
        answer(200, code(page = "https://accounts.x.ai/oauth2/device"))

        val grant = grok.requestCode()

        val request = server.takeRequest()
        assertEquals("/oauth2/device/code", request.url.encodedPath)
        assertEquals(
            mapOf(
                "client_id" to "b1a00492-073a-47ea-816f-4c329264a828",
                "scope" to "openid profile email offline_access grok-cli:access api:access",
            ),
            form(request.body?.utf8()),
        )
        assertEquals("G-1", grant.userCode)
        assertEquals("https://accounts.x.ai/oauth2/device", grant.verificationUri)
        assertEquals(5.seconds, grant.interval)
        assertEquals(1800.seconds, grant.expiresIn)
    }

    @Test
    fun `a page that is not xAI's is refused`() = runTest {
        listOf("http://accounts.x.ai/d", "https://x.ai.example.com/d", "javascript:alert(1)")
            .forEach { page ->
                answer(200, code(page))
                assertFailsWith<AuthException.InvalidResponse>(page) { grok.requestCode() }
            }
    }

    @Test
    fun `an approved code gives the tokens of a browser sign-in`() = runTest {
        val idToken = fakeJwt("""{"sub":"xai-user","email":"sam@example.com"}""")
        answer(
            200,
            """{"access_token":"a","refresh_token":"r","expires_in":3600,"id_token":"$idToken"}""",
        )

        val tokens = assertIs<DevicePoll.Authorized>(grok.poll(grant())).tokens

        assertEquals(
            mapOf(
                "client_id" to "b1a00492-073a-47ea-816f-4c329264a828",
                "device_code" to "gdc",
                "grant_type" to "urn:ietf:params:oauth:grant-type:device_code",
            ),
            form(server.takeRequest().body?.utf8()),
        )
        assertEquals(Provider.Grok, tokens.provider)
        assertEquals("a", tokens.accessToken)
        assertEquals("r", tokens.refreshToken)
        assertEquals("xai-user", tokens.providerAccountId)
        assertEquals("sam@example.com", tokens.label)
        assertEquals(now + 58.minutes, tokens.expiresAt)
    }

    @Test
    fun `the errors of a poll have their meaning`() = runTest {
        val expected =
            mapOf(
                "authorization_pending" to DevicePoll.Pending::class,
                "slow_down" to DevicePoll.SlowDown::class,
                "expired_token" to DevicePoll.Expired::class,
                "access_denied" to DevicePoll.Denied::class,
            )
        expected.forEach { (error, meaning) ->
            answer(400, """{"error":"$error"}""")
            assertEquals(meaning, grok.poll(grant())::class)
        }
        answer(400, """{"error":"invalid_client"}""")
        assertFailsWith<AuthException.Rejected> { grok.poll(grant()) }
    }

    private fun answer(status: Int, body: String) {
        server.enqueue(MockResponse(code = status, body = body))
    }

    private fun code(page: String) =
        """{"user_code":"G-1","device_code":"gdc","verification_uri":"$page",""" +
            """"expires_in":1800,"interval":5}"""

    private fun grant() =
        DeviceCodeGrant("G-1", "gdc", "https://accounts.x.ai/d", null, 5.seconds, null)

    private fun form(body: String?) = queryPairs("?" + checkNotNull(body)).toMap()
}
