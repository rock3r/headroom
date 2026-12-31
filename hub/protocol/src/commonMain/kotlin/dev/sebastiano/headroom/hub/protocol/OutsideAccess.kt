package dev.sebastiano.headroom.hub.protocol

import kotlinx.serialization.Serializable

/**
 * The way to the hub from other networks: a public name that leads through a Cloudflare Tunnel, and
 * the service token that Cloudflare Access asks for. Only a paired device gets it. The certificate
 * there belongs to Cloudflare, so an app checks it like that of any website.
 *
 * @property host the name only, without a port.
 */
@Serializable
public data class OutsideAccess(
    val host: String,
    val clientId: String,
    val clientSecret: String,
) {
    public val address: HubAddress
        get() = HubAddress(host, HTTPS_PORT)

    /** Without the token. */
    override fun toString(): String = "OutsideAccess(host=$host)"

    public companion object {
        /** The headers that Cloudflare Access reads. */
        public const val ID_HEADER: String = "CF-Access-Client-Id"
        public const val SECRET_HEADER: String = "CF-Access-Client-Secret"

        private const val HTTPS_PORT = 443
        private const val MAX_NAME = 253
        private const val LABEL = "[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?"
        private val publicName = Regex("""($LABEL\.)+[a-z][a-z0-9-]*[a-z0-9]""")
        private val tokenShape = Regex("[!-~]{1,200}")

        /** True for a full name in small letters, as in `hub.example.com`. */
        public fun isPublicName(host: String): Boolean =
            host.length <= MAX_NAME && publicName.matches(host) && !HubAddress.isSupported(host)

        /** True for a text that can be sent as a part of the token. */
        public fun isTokenPart(text: String): Boolean = tokenShape.matches(text)
    }
}
