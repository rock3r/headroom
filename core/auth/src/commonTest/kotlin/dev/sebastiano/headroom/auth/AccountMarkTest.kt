package dev.sebastiano.headroom.auth

import dev.sebastiano.headroom.model.Provider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AccountMarkTest {
    private val signIn =
        TokenSet(
                provider = Provider.Codex,
                kind = CredentialKind.OAuth,
                accessToken = "fake-access",
                refreshToken = "fake-refresh",
                expiresAt = null,
                providerAccountId = "user-1",
            )
            .toCredential("a")

    @Test
    fun `two sign-ins for one subscription have the same mark on one hub`() {
        val other = signIn.copy(accountId = "b", accessToken = "newer", refreshToken = null)
        assertEquals(assertNotNull(signIn.markFor("hub-1")), other.markFor("hub-1"))
        assertNotEquals(signIn.markFor("hub-1"), signIn.markFor("hub-2"))
        assertNotEquals(
            signIn.markFor("hub-1"),
            signIn.copy(providerAccountId = "user-2").markFor("hub-1"),
        )
    }

    @Test
    fun `an API key is its own subscription and the mark does not show it`() {
        val key = signIn.copy(provider = Provider.ZAi, kind = CredentialKind.ApiKey)
        val mark = assertNotNull(key.markFor("hub-1"))
        assertFalse("fake-access" in mark)
        assertEquals(mark, key.copy(providerAccountId = null).markFor("hub-1"))
        assertNotEquals(mark, key.copy(accessToken = "other").markFor("hub-1"))
    }

    @Test
    fun `without enough from the provider there is no mark`() {
        assertNull(signIn.copy(providerAccountId = null).markFor("hub-1"))
        val claude = signIn.copy(provider = Provider.Claude)
        assertNull(claude.markFor("hub-1"))
        val organization = mapOf(CredentialExtras.CLAUDE_ORGANIZATION_ID to "org-1")
        assertNotNull(claude.copy(extras = organization).markFor("hub-1"))
    }
}
