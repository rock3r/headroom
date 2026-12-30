package dev.sebastiano.headroom.hub.accounts

import dev.sebastiano.headroom.hub.protocol.LiveCapability
import dev.sebastiano.headroom.hub.protocol.SignInRequest
import dev.sebastiano.headroom.model.Provider

/**
 * A second sign-in that the hub can make for an account of [provider].
 *
 * @property link its name in a [SignInRequest].
 * @property capability what the account can do on a hub that offers it.
 */
public enum class LinkedServiceOnHub(
    public val provider: Provider,
    public val link: String,
    public val capability: String,
) {
    ZCode(Provider.ZAi, SignInRequest.ZCODE, LiveCapability.LINK_ZCODE),
    Cursor(Provider.Grok, SignInRequest.CURSOR, LiveCapability.LINK_CURSOR);

    public companion object {
        public fun of(provider: Provider): LinkedServiceOnHub? = entries.find {
            it.provider == provider
        }
    }
}
