package dev.sebastiano.headroom.auth

import dev.sebastiano.headroom.model.Provider
import okio.ByteString.Companion.encodeUtf8

/**
 * Says which subscription this sign-in is for, or null when the provider does not say enough. For
 * an API key it is the key, so keep it as secret as the key. Headroom Hub saves a keyed hash of
 * this text, so its form can never change.
 */
public val StoredCredential.subscription: String?
    get() {
        val name = provider.id
        if (kind == CredentialKind.ApiKey)
            return listOf(name, "key", accessToken).joinToString("\n")
        val account = listOf(name, "account", providerAccountId ?: return null)
        // One Claude account can be in more than one organization, each with its own limits.
        val parts =
            if (provider != Provider.Claude) account
            else account + (extras[CredentialExtras.CLAUDE_ORGANIZATION_ID] ?: return null)
        return parts.joinToString("\n")
    }

/**
 * The same text for each sign-in to one subscription, on the hub with this [hubId] only. A device
 * can find its own accounts with it among those of the hub, and nobody can read a key from it.
 */
public fun StoredCredential.markFor(hubId: String): String? =
    subscription?.encodeUtf8()?.hmacSha256(hubId.encodeUtf8())?.substring(0, MARK_BYTES)?.hex()

private const val MARK_BYTES = 16
