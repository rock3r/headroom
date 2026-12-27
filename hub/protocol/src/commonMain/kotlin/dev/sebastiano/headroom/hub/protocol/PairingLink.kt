package dev.sebastiano.headroom.hub.protocol

/**
 * What the hub's dashboard hands to an app: where the hub is, how to recognise it, and a [code]
 * that works once. Any web page can open such a link, so an app contacts nothing before the user
 * agrees.
 *
 * @property addresses the ones to try, with the most likely one first.
 * @property fingerprint the SHA-256 of the hub's certificate, as 64 small hex digits.
 */
public data class PairingLink(
    val hubId: String,
    val addresses: List<HubAddress>,
    val code: String,
    val fingerprint: String,
) {
    init {
        require(idShape.matches(hubId)) { "Not a hub ID" }
        require(addresses.size in 1..MAX_ADDRESSES) { "Not a list of addresses" }
        require(codeShape.matches(code)) { "Not a code" }
        require(fingerprintShape.matches(fingerprint)) { "Not a fingerprint" }
    }

    /** The link itself. It contains the code, so never write it to a log. */
    public val text: String
        get() = buildString {
            append(START).append(ID).append('=').append(hubId)
            addresses.forEach {
                val address = it.toString().replace("[", "%5B").replace("]", "%5D")
                append('&').append(ADDRESS).append('=').append(address)
            }
            append('&').append(CODE).append('=').append(code)
            append('&').append(CERTIFICATE).append('=').append(fingerprint)
        }

    /** Without the code. */
    override fun toString(): String = "PairingLink(hubId=$hubId, addresses=$addresses)"

    public companion object {
        /** The most addresses that a link can have. */
        public const val MAX_ADDRESSES: Int = 8

        private const val START = "headroom://hub?"
        private const val ID = "id"
        private const val ADDRESS = "at"
        private const val CODE = "code"
        private const val CERTIFICATE = "cert"
        private const val MAX_LENGTH = 2_000

        private val idShape = Regex("[A-Za-z0-9-]{1,64}")
        private val codeShape = Regex("[0-9a-f]{32}")
        private val fingerprintShape = Regex("[0-9a-f]{64}")

        /** Returns null for a text that is not a pairing link, or that has no address to use. */
        public fun parse(text: String): PairingLink? {
            val plain = text.filterNot(Char::isWhitespace)
            if (plain.length > MAX_LENGTH || !plain.startsWith(START)) return null
            val fields =
                plain
                    .removePrefix(START)
                    .split('&')
                    .groupBy(
                        keySelector = { it.substringBefore('=') },
                        valueTransform = { it.substringAfter('=', "") },
                    )
            // Two values for one field would leave open which one the user has seen.
            fun one(name: String) = fields[name]?.singleOrNull().orEmpty()
            val addresses = fields[ADDRESS].orEmpty()
            if (addresses.size > MAX_ADDRESSES) return null
            return try {
                PairingLink(
                    hubId = one(ID),
                    addresses =
                        addresses.mapNotNull {
                            HubAddress.parse(
                                it.replace("%5B", "[", ignoreCase = true)
                                    .replace("%5D", "]", ignoreCase = true)
                                    .replace("%3A", ":", ignoreCase = true),
                            )
                        },
                    code = one(CODE),
                    fingerprint = one(CERTIFICATE),
                )
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }
}
