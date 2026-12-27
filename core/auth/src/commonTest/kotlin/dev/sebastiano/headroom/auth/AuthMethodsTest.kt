package dev.sebastiano.headroom.auth

import dev.sebastiano.headroom.model.Provider
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AuthMethodsTest {
    private val methods = AuthMethods(http = { error("no network in this test") })

    @Test
    fun `every provider has a sign-in method`() {
        val kinds = Provider.entries.associateWith { methods.forProvider(it)::class }
        assertEquals(
            mapOf(
                Provider.Claude to AuthMethod.Browser::class,
                Provider.Codex to AuthMethod.Browser::class,
                Provider.Copilot to AuthMethod.DeviceCode::class,
                Provider.Grok to AuthMethod.Browser::class,
                Provider.Kimi to AuthMethod.DeviceCode::class,
                Provider.ZAi to AuthMethod.ApiKey::class,
                Provider.OpenCodeGo to AuthMethod.ApiKey::class,
                Provider.JetBrains to AuthMethod.Browser::class,
                Provider.Muse to AuthMethod.DeviceCode::class,
            ),
            kinds,
        )
        Provider.entries.forEach { assertEquals(it, methods.forProvider(it).provider) }
    }

    @Test
    fun `only Grok signs in another way when the browser is on another computer`() {
        val different =
            Provider.entries.filter {
                methods.remote(it)::class != methods.forProvider(it)::class
            }
        assertEquals(listOf(Provider.Grok), different)
        val grok = assertIs<AuthMethod.DeviceCode>(methods.remote(Provider.Grok))
        assertEquals(Provider.Grok, grok.flow.provider)
    }

    @Test
    fun `a sign-in on another computer uses only the ports of its provider`() {
        val codex = assertIs<AuthMethod.Browser>(methods.remote(Provider.Codex)).flow
        assertContains(codex.authorize().authorizeUrl, "localhost%3A1455%2F")
        assertFailsWith<AuthException.SignInFailed> { codex.authorize(port = 1456) }
        val claude = assertIs<AuthMethod.Browser>(methods.remote(Provider.Claude)).flow
        assertContains(claude.authorize(port = 5000).authorizeUrl, "localhost%3A5000%2F")
        assertFailsWith<AuthException.SignInFailed> { claude.authorize(port = 80) }
    }

    @Test
    fun `only Claude offers a page with a code to paste`() {
        assertTrue(
            assertIs<AuthMethod.Browser>(methods.forProvider(Provider.Claude)).offersCodePage,
        )
        assertFalse(assertIs<AuthMethod.Browser>(methods.forProvider(Provider.Grok)).offersCodePage)
        assertFalse(
            assertIs<AuthMethod.Browser>(methods.forProvider(Provider.Codex)).offersCodePage,
        )
        assertFalse(
            assertIs<AuthMethod.Browser>(methods.forProvider(Provider.JetBrains)).offersCodePage,
        )
    }

    @Test
    fun `flows belong to their provider`() {
        assertEquals(
            Provider.Claude,
            assertIs<AuthMethod.Browser>(methods.forProvider(Provider.Claude)).flow.provider,
        )
        assertEquals(
            Provider.Kimi,
            assertIs<AuthMethod.DeviceCode>(methods.forProvider(Provider.Kimi)).flow.provider,
        )
    }

    @Test
    fun `Muse signs in with a device code and cannot refresh`() {
        assertEquals(
            Provider.Muse,
            assertIs<AuthMethod.DeviceCode>(methods.forProvider(Provider.Muse)).flow.provider,
        )
        assertFalse(Provider.Muse in methods.refreshers)
    }

    @Test
    fun `every OAuth provider can refresh and Z_AI only its ZCode sign-in`() {
        assertEquals(
            setOf(
                Provider.Claude,
                Provider.Codex,
                Provider.Copilot,
                Provider.Grok,
                Provider.Kimi,
                Provider.JetBrains,
                Provider.ZAi,
            ),
            methods.refreshers.keys,
        )
        assertEquals(Provider.ZAi, methods.zCodeSignIn.provider)
    }

    @Test
    fun `an API key becomes a credential that never expires`() {
        val method = assertIs<AuthMethod.ApiKey>(methods.forProvider(Provider.ZAi))

        val tokens = method.tokens("  zai-key-123 \n", label = "Work")

        assertEquals(Provider.ZAi, tokens.provider)
        assertEquals(CredentialKind.ApiKey, tokens.kind)
        assertEquals("zai-key-123", tokens.accessToken)
        assertNull(tokens.refreshToken)
        assertNull(tokens.expiresAt)
        assertEquals("Work", tokens.label)
    }

    @Test
    fun `a blank or broken API key is refused`() {
        val method = assertIs<AuthMethod.ApiKey>(methods.forProvider(Provider.OpenCodeGo))
        assertFailsWith<AuthException.SignInFailed> { method.tokens("   ") }
        assertFailsWith<AuthException.SignInFailed> { method.tokens("two words") }
    }
}
