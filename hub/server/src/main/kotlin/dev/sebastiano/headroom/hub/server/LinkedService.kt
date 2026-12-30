package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.auth.AuthMethods
import dev.sebastiano.headroom.auth.CursorCredential
import dev.sebastiano.headroom.auth.DeviceCodeFlow
import dev.sebastiano.headroom.auth.ZCodeCredential
import dev.sebastiano.headroom.hub.protocol.LiveCapability
import dev.sebastiano.headroom.hub.protocol.SignInRequest
import dev.sebastiano.headroom.model.CursorPrompt
import dev.sebastiano.headroom.model.Provider

/**
 * A second sign-in that an account of [provider] can have, at another service.
 *
 * @property key its name in a [SignInRequest].
 * @property capability what a device needs to start it.
 */
internal enum class LinkedService(
    val key: String,
    val provider: Provider,
    val displayName: String,
    val capability: String,
) {
    /** Z.AI gives and uses its resets only there. */
    ZCode(SignInRequest.ZCODE, Provider.ZAi, "ZCode", LiveCapability.LINK_ZCODE),

    /** Only Cursor knows the usage of its models. */
    Cursor(SignInRequest.CURSOR, Provider.Grok, "Cursor", LiveCapability.LINK_CURSOR);

    /** The ID of the credential, next to the account's own one. */
    fun credentialId(accountId: String): String =
        when (this) {
            ZCode -> ZCodeCredential.idFor(accountId)
            Cursor -> CursorCredential.idFor(accountId)
        }

    fun flow(methods: AuthMethods): DeviceCodeFlow =
        when (this) {
            ZCode -> methods.zCodeSignIn
            Cursor -> methods.cursorSignIn
        }

    companion object {
        fun of(key: String): LinkedService? = entries.find { it.key == key }

        fun of(provider: Provider): LinkedService? = entries.find { it.provider == provider }
    }
}

/** @property reason why the user may want to sign in there. */
internal class LinkOffer(val service: LinkedService, val reason: String)

/** The second sign-in that this account does not have, or that does not work any more. */
internal val HubAccount.linkOffer: LinkOffer?
    get() =
        when {
            state.snapshot?.resets?.requiresSignIn == true ->
                LinkOffer(
                    LinkedService.ZCode,
                    "The hub needs a ZCode sign-in to see its spare resets.",
                )
            state.snapshot == null -> null
            else ->
                when (state.cursorPrompt) {
                    CursorPrompt.NotLinked ->
                        "With a Cursor sign-in, the hub also shows the limits of its Cursor models."
                    CursorPrompt.ReadFailed ->
                        "The hub cannot read the limits of its Cursor models. " +
                            "If this stays, sign in to Cursor again."
                    null -> null
                }?.let { LinkOffer(LinkedService.Cursor, it) }
        }
