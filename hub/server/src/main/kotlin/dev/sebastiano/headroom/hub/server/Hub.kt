package dev.sebastiano.headroom.hub.server

import java.io.IOException
import java.time.InstantSource
import java.util.Properties
import org.slf4j.LoggerFactory

private val log = LoggerFactory.getLogger("dev.sebastiano.headroom.hub")

/** A running hub. */
internal class Hub
private constructor(
    val identity: HubIdentity,
    val port: Int,
    private val access: DashboardAccess,
    private val stopServer: () -> Unit,
    private val database: HubDatabase,
    private val lock: FolderLock,
) : AutoCloseable {
    /** The code for the first setup, or null when that is done. */
    val setupCode: String?
        get() = access.setupCode?.text

    /** Stops the server before the database, and lets go of the folder last. */
    override fun close() {
        stopServer()
        database.close()
        lock.close()
    }

    companion object {
        suspend fun start(
            config: HubConfig,
            hubVersion: String = readHubVersion(),
            clock: InstantSource = InstantSource.system(),
        ): Hub {
            // Before anything is written, so a hub without a key leaves no trace.
            val box = SecretBox(readMasterKey(config.keyFile))
            val opened = mutableListOf<AutoCloseable>()
            try {
                val lock = FolderLock.acquire(config.dataFolder).also(opened::add)
                if (config.keyFile.toRealPath().startsWith(config.dataFolder.toRealPath())) {
                    log.warn(
                        "The master key is in the hub's data folder. A backup of the folder then " +
                            "contains the key to all sign-ins. Move the key to another place.",
                    )
                }
                val database = HubDatabase.open(config.dataFolder)
                opened += AutoCloseable { database.close() }
                val identity = HubIdentityStore(database.hubDao(), box).loadOrCreate()
                val setup = SetupStore(database.hubDao(), box)
                val access = DashboardAccess(setup, setup.load(), clock)
                val about = HubAbout(identity.hubId, hubVersion, identity.fingerprint)
                val pairing =
                    Pairing(
                        identity.hubId,
                        about.plainFingerprint,
                        database.deviceDao(),
                        clock,
                    )
                val guard = DashboardGuard(access, config.addresses)
                val devices = DashboardDevices(about, guard, pairing, config::linkHosts)
                val dashboard = Dashboard(about, access, guard, pairing, devices)
                val server =
                    hubServer(identity, config.host, config.port) {
                        hubModule(about, dashboard, DeviceApi(pairing))
                    }
                opened += AutoCloseable { server.stop() }
                try {
                    server.start(wait = false)
                } catch (error: IOException) {
                    throw HubStartException(
                        "The hub cannot listen on ${config.host}, port ${config.port}. " +
                            "Another program may use the port.",
                        error,
                    )
                }
                val port = server.engine.resolvedConnectors().first().port
                log.info("Headroom Hub $hubVersion is ready on port $port.")
                log.info("SHA-256 fingerprint of its certificate: ${identity.fingerprint}")
                access.setupCode?.let {
                    log.info(
                        "To set up the hub, open https://<its local address>:$port in a browser. " +
                            "Setup code, valid for ${SetupCode.lifetime}: ${it.text}",
                    )
                }
                return Hub(identity, port, access, { server.stop() }, database, lock)
            } catch (@Suppress("TooGenericExceptionCaught") error: Throwable) {
                // Whatever went wrong, the folder must be free for the next start.
                opened.asReversed().forEach { it.close() }
                throw error
            }
        }
    }
}

internal fun readHubVersion(): String {
    val properties = Properties()
    Hub::class.java.getResourceAsStream("/hub.properties")!!.use(properties::load)
    return properties.getProperty("version")
}
