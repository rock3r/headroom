package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.auth.StoredCredential
import dev.sebastiano.headroom.auth.TokenSet
import dev.sebastiano.headroom.auth.subscription

/**
 * Says which subscription a sign-in is for. Two accounts for one subscription could use two of its
 * resets, so the hub's database allows each identity only once.
 */
internal class AccountIdentity(private val box: SecretBox) {
    /** Returns null when the provider does not say enough. */
    fun of(tokens: TokenSet): String? = of(tokens.toCredential(accountId = ""))

    /** Returns null when the provider does not say enough. */
    fun of(signIn: StoredCredential): String? = signIn.subscription?.let(box::fingerprint)

    /** Says which account of the [service] this is. Each one can be linked only once. */
    fun of(service: LinkedService, tokens: TokenSet): String? {
        val account = tokens.providerAccountId ?: tokens.label?.lowercase() ?: return null
        return box.fingerprint(listOf(service.key, "link", account).joinToString("\n"))
    }
}
