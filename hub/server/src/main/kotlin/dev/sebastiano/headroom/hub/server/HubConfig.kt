package dev.sebastiano.headroom.hub.server

import java.nio.file.Path

/**
 * What the host tells the hub at start, in environment variables.
 *
 * @property dataFolder has the database. Nobody else may use it.
 * @property keyFile has the master key. The host provides it; the hub never makes one.
 * @property addresses are more names and addresses that a browser may use for the hub.
 */
internal data class HubConfig(
    val dataFolder: Path,
    val keyFile: Path,
    val host: String,
    val port: Int,
    val addresses: Set<String> = emptySet(),
) {
    /**
     * Where an app may find the hub, with the user's own addresses first. IPv6 is left out, because
     * those addresses change often.
     */
    fun linkHosts(): List<String> {
        val own =
            if (host == ANY) machineAddresses().filter { ':' !in it && isReachable(it) }.sorted()
            else listOf(host)
        return addresses.map(::hostName) + own
    }

    private fun isReachable(host: String): Boolean =
        host != "localhost" && !host.startsWith("127.") && !host.startsWith("169.254.")

    companion object {
        private const val ANY = "0.0.0.0"

        const val DATA = "HEADROOM_HUB_DATA"
        const val KEY_FILE = "HEADROOM_HUB_KEY_FILE"
        const val HOST = "HEADROOM_HUB_HOST"
        const val PORT = "HEADROOM_HUB_PORT"
        const val ADDRESSES = "HEADROOM_HUB_ADDRESSES"

        /** The name of the credential in the systemd unit. */
        const val CREDENTIAL = "headroom-hub-key"
        const val DEFAULT_PORT = 8750
        private const val MAX_PORT = 65_535

        fun from(environment: Map<String, String>): HubConfig {
            fun value(name: String) = environment[name]?.takeIf { it.isNotBlank() }
            // systemd sets the last one of each for StateDirectory= and LoadCredentialEncrypted=.
            val data = value(DATA) ?: value("STATE_DIRECTORY")
            val key = value(KEY_FILE) ?: value("CREDENTIALS_DIRECTORY")?.let { "$it/$CREDENTIAL" }
            val port = value(PORT)
            return HubConfig(
                dataFolder =
                    Path.of(data ?: throw HubStartException("Set $DATA to the hub's data folder.")),
                keyFile =
                    Path.of(
                        key ?: throw HubStartException("Set $KEY_FILE to the master key's file."),
                    ),
                host = value(HOST) ?: ANY,
                port =
                    if (port == null) DEFAULT_PORT
                    else
                        port.toIntOrNull()?.takeIf { it in 1..MAX_PORT }
                            ?: throw HubStartException("$PORT is not a port number."),
                addresses =
                    value(ADDRESSES)
                        .orEmpty()
                        .split(',')
                        .map { it.trim().lowercase() }
                        .filterTo(mutableSetOf()) { it.isNotEmpty() },
            )
        }
    }
}
