package dev.sebastiano.headroom.hub.protocol

import kotlinx.serialization.Serializable

/** Where a hub answers. The [host] of an IPv6 address has no brackets. */
@Serializable
public data class HubAddress(val host: String, val port: Int) {
    /** As in the address bar of a browser. */
    override fun toString(): String = if (':' in host) "[$host]:$port" else "$host:$port"

    public companion object {
        internal const val MAX_PORT: Int = 65_535
        private const val MAX_BYTE = 255
        private const val MAX_NAME = 253
        private const val LOCAL = ".local"
        private val ipv4 = Regex("""(0|[1-9]\d{0,2})(\.(0|[1-9]\d{0,2})){3}""")
        private val ipv6 = Regex("""[0-9a-f:]*:[0-9a-f:]*(\.\d+)*""")
        private val name = Regex("""[a-z0-9_-]+(\.[a-z0-9_-]+)*""")

        /**
         * True for an IP address, `localhost` and a `.local` name. macOS refuses the hub's own
         * certificate for all other names.
         */
        public fun isSupported(host: String): Boolean =
            when {
                ipv4.matches(host) -> host.split('.').all { it.toInt() <= MAX_BYTE }
                ':' in host -> ipv6.matches(host)
                host == "localhost" -> true
                else ->
                    host.length <= MAX_NAME &&
                        host.endsWith(LOCAL) &&
                        name.matches(host.removeSuffix(LOCAL))
            }

        /** Reads `host:port` or `[host]:port`. Returns null when an app cannot use it. */
        internal fun parse(text: String): HubAddress? {
            val port = text.substringAfterLast(':', "").toIntOrNull()
            val host = text.substringBeforeLast(':').removeSurrounding("[", "]").lowercase()
            if (port == null || port !in 1..MAX_PORT || !isSupported(host)) return null
            return HubAddress(host, port)
        }
    }
}
