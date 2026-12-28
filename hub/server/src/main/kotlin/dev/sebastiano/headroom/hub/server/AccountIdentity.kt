package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.auth.CredentialExtras
import dev.sebastiano.headroom.auth.CredentialKind
import dev.sebastiano.headroom.auth.TokenSet
import dev.sebastiano.headroom.model.Provider

/**
 * Says which subscription a sign-in is for. Two accounts for one subscription could use two of its
 * resets, so the hub's database allows each identity only once.
 */
internal class AccountIdentity(private val box: SecretBox) {
    /** Returns null when the provider does not say enough. */
    fun of(tokens: TokenSet): String? =
        parts(tokens)?.let { box.fingerprint(it.joinToString("\n")) }

    /** Says which account of the [service] this is. Each one can be linked only once. */
    fun of(service: LinkedService, tokens: TokenSet): String? {
        val account = tokens.providerAccountId ?: tokens.label?.lowercase() ?: return null
        return box.fingerprint(listOf(service.key, "link", account).joinToString("\n"))
    }

    private fun parts(tokens: TokenSet): List<String>? {
        val provider = tokens.provider.id
        if (tokens.kind == CredentialKind.ApiKey) return listOf(provider, "key", tokens.accessToken)
        val account = listOf(provider, "account", tokens.providerAccountId ?: return null)
        // One Claude account can be in more than one organization, each with its own limits.
        return if (tokens.provider != Provider.Claude) account
        else tokens.extras[CredentialExtras.CLAUDE_ORGANIZATION_ID]?.let { account + it }
    }
}
