package dev.sebastiano.headroom.hub.server

import java.io.IOException
import java.time.InstantSource
import java.util.Properties
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.runBlocking
import org.slf4j.LoggerFactory

private val log = LoggerFactory.getLogger("dev.sebastiano.headroom.hub")

/** A running hub. */
internal class Hub
private constructor(
    val identity: HubIdentity,
    val port: Int,
    private val access: DashboardAccess,
    private val parts: List<AutoCloseable>,
) : AutoCloseable {
    /** The code for the first setup, or null when that is done. */
    val setupCode: String?
        get() = access.setupCode?.text

    /** The code for a new password, or null while nobody has asked for one. */
    val resetCode: String?
        get() = access.resetCode?.text

    /** Stops the server first and lets go of the folder last. */
    override fun close() {
        parts.asReversed().forEach { it.close() }
    }

    companion object {
        suspend fun start(
            config: HubConfig,
            hubVersion: String = readHubVersion(),
            clock: InstantSource = InstantSource.system(),
            providers: ProviderAccess = ProviderAccess.real(),
        ): Hub {
            // Before anything is written, so a hub without a key leaves no trace.
            val box = SecretBox(readMasterKey(config.keyFile))
            val opened = mutableListOf<AutoCloseable>()
            try {
                opened += FolderLock.acquire(config.dataFolder)
                if (config.keyFile.toRealPath().startsWith(config.dataFolder.toRealPath())) {
                    log.warn(
                        "The master key is in the hub's data folder. A backup of the folder then " +
                            "contains the key to all sign-ins. Move the key to another place.",
                    )
                }
                val database = HubDatabase.open(config.dataFolder)
                opened += AutoCloseable { database.close() }
                val identity = HubIdentityStore(database.hubDao(), box).loadOrCreate()
                val settings = HubSettings.load(database.hubDao())
                val accounts =
                    HubAccounts(database, box, providers, settings.values, clock.asClock())
                opened += AutoCloseable { runBlocking { accounts.stop() } }
                accounts.resets.recover()
                val signIns = ProviderSignIns(providers, accounts, clock)
                opened += AutoCloseable { runBlocking { signIns.stop() } }
                val setup = SetupStore(database.hubDao(), box)
                val access = DashboardAccess(setup, setup.load(), clock)
                val about = HubAbout(identity.hubId, hubVersion, identity.fingerprint)
                val pairing = Pairing(database.deviceDao(), clock)
                val firstNumber = firstStateNumber(database.hubDao(), clock)
                val feed =
                    LiveFeed(
                        accounts.resets.all,
                        settings.values,
                        accounts.notices.last,
                        pairing.known,
                        firstNumber,
                    )
                val live = LiveApi(pairing.known, accounts, settings, feed)
                val guard = DashboardGuard(access, config.addresses)
                val devices = DashboardDevices(about, guard, pairing, config::linkHosts)
                val links = LinkLog(config)
                val reset = PasswordReset(config.dataFolder, access, guard, links)
                val accountPages = DashboardAccounts(access, guard, accounts, signIns)
                val parts =
                    listOf(
                        accountPages::install,
                        DashboardSettings(guard, settings)::install,
                        reset::install,
                    )
                val dashboard = Dashboard(about, access, guard, accounts, devices, parts)
                val server =
                    hubServer(identity, config.host, config.port) {
                        hubModule(
                            about,
                            dashboard,
                            listOf(
                                DeviceApi(pairing)::install,
                                live::install,
                                ResetApi(pairing.known, accounts)::install,
                                MoveApi(pairing.known, accounts.moves)::install,
                                SignInApi(pairing.known, accounts, signIns)::install,
                            ),
                        )
                    }
                opened += AutoCloseable { server.stop() }
                opened += feed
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
                links.port = port
                access.setupCode?.let { links.write(LogLink.Setup, it) }
                reset.look()
                accounts.start()
                return Hub(identity, port, access, opened)
            } catch (@Suppress("TooGenericExceptionCaught") error: Throwable) {
                // Whatever went wrong, the folder must be free for the next start.
                opened.asReversed().forEach { it.close() }
                throw error
            }
        }
    }
}

private fun InstantSource.asClock(): Clock =
    object : Clock {
        override fun now(): Instant = Instant.fromEpochMilliseconds(millis())
    }

internal fun readHubVersion(): String {
    val properties = Properties()
    Hub::class.java.getResourceAsStream("/hub.properties")!!.use(properties::load)
    return properties.getProperty("version")
}
