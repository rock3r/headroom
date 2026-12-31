package dev.sebastiano.headroom.hub.server

import io.ktor.server.application.Application
import java.io.IOException
import java.time.InstantSource
import java.util.Properties
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.slf4j.LoggerFactory

private val log = LoggerFactory.getLogger("dev.sebastiano.headroom.hub")

/**
 * A hub with its data open. It is closed to everybody else until [open]: it has no port, and it
 * calls no provider.
 */
internal class Hub
private constructor(
    val identity: HubIdentity,
    val updates: HubUpdates,
    private val config: HubConfig,
    private val access: DashboardAccess,
    private val accounts: HubAccounts,
    private val links: LinkLog,
    private val reset: PasswordReset,
    private val module: Application.() -> Unit,
    private val parts: MutableList<AutoCloseable>,
) : AutoCloseable {
    val port: Int
        get() = links.port

    /** The code for the first setup, or null when that is done. */
    val setupCode: String?
        get() = access.setupCode?.text

    /** The code for a new password, or null while nobody has asked for one. */
    val resetCode: String?
        get() = access.resetCode?.text

    /**
     * Proves that this version can use its data and answer. The hub stays closed.
     *
     * @throws HubStartException if it cannot.
     */
    suspend fun test() {
        withTimeoutOrNull(TEST_LIMIT) { accounts.all.first() }
            ?: throw HubStartException("The hub cannot read its accounts.")
        testAnswers(identity, module)
    }

    /** Opens the port, and starts to sync the accounts. */
    fun open() {
        val server = hubServer(identity, config.host, config.port, module)
        parts += AutoCloseable { server.stop() }
        try {
            server.start(wait = false)
        } catch (error: IOException) {
            throw HubStartException(
                "The hub cannot listen on ${config.host}, port ${config.port}. " +
                    "Another program may use the port.",
                error,
            )
        }
        links.port = runBlocking { server.engine.resolvedConnectors().first().port }
        log.info("Headroom Hub ${updates.current.name} is ready on port $port.")
        log.info("SHA-256 fingerprint of its certificate: ${identity.fingerprint}")
        access.setupCode?.let { links.write(LogLink.Setup, it) }
        reset.look()
        accounts.start()
        updates.start()
    }

    /** Stops the server first and lets go of the folder last. */
    override fun close() {
        parts.asReversed().forEach { it.close() }
    }

    companion object {
        private val TEST_LIMIT = 30.seconds

        /** A hub that is open at once. */
        suspend fun start(
            config: HubConfig,
            hubVersion: HubVersion = readHubVersion(),
            clock: InstantSource = InstantSource.system(),
            providers: ProviderAccess = ProviderAccess.real(),
            updater: Updater? = null,
            outsideCheck: OutsideCheck = WebOutsideCheck(),
        ): Hub {
            val hub = prepare(config, hubVersion, clock, providers, updater, outsideCheck)
            try {
                hub.open()
            } catch (@Suppress("TooGenericExceptionCaught") error: Throwable) {
                hub.close()
                throw error
            }
            return hub
        }

        /** @param onLocked runs before the hub looks at its data. It can throw to stop the hub. */
        suspend fun prepare(
            config: HubConfig,
            hubVersion: HubVersion = readHubVersion(),
            clock: InstantSource = InstantSource.system(),
            providers: ProviderAccess = ProviderAccess.real(),
            updater: Updater? = null,
            outsideCheck: OutsideCheck = WebOutsideCheck(),
            onLocked: () -> Unit = {},
        ): Hub {
            // Before anything is written, so a hub without a key leaves no trace.
            val box = SecretBox(readMasterKey(config.keyFile))
            val opened = mutableListOf<AutoCloseable>()
            try {
                opened += FolderLock.acquire(config.dataFolder)
                onLocked()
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
                val outside = HubOutside(database.hubDao(), box, identity.hubId, outsideCheck)
                outside.load()
                val accounts =
                    HubAccounts(database, box, providers, settings.values, clock.asClock())
                opened += AutoCloseable { runBlocking { accounts.stop() } }
                MissingIdentities(
                        database.credentialDao(),
                        accounts.tokens,
                        AccountIdentity(box),
                    )
                    .find()
                accounts.resets.recover()
                val signIns = ProviderSignIns(providers, accounts, clock)
                opened += AutoCloseable { runBlocking { signIns.stop() } }
                val setup = SetupStore(database.hubDao(), box)
                val access = DashboardAccess(setup, setup.load(), clock)
                val launcherFolder = config.dataFolder.resolve("launcher")
                val updates = HubUpdates(hubVersion, launcherFolder, updater, clock.asClock())
                opened += AutoCloseable { runBlocking { updates.stop() } }
                val about =
                    HubAbout(
                        identity.hubId,
                        hubVersion.name,
                        identity.fingerprint,
                        updates.canUpdate,
                    )
                val pairing = Pairing(database.deviceDao(), clock)
                val firstNumber = firstStateNumber(database.hubDao(), clock)
                val marks = AccountMarks(accounts.tokens, identity.hubId)
                val feed =
                    LiveFeed(
                        accounts.resets.all.map(marks::mark),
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
                val accountPages =
                    DashboardAccounts(access, guard, accounts, signIns, clock.asClock())
                val parts =
                    listOf(
                        accountPages::install,
                        DashboardSettings(guard, settings, outside)::install,
                        DashboardOutside(guard, outside)::install,
                        reset::install,
                        DashboardUpdate(guard, updates, clock.asClock())::install,
                    )
                val dashboard = Dashboard(about, access, guard, accounts, devices, updates, parts)
                val apis =
                    listOf(
                        DeviceApi(pairing, outside)::install,
                        live::install,
                        ResetApi(pairing.known, accounts)::install,
                        MoveApi(pairing.known, accounts.moves)::install,
                        SignInApi(pairing.known, accounts, signIns)::install,
                        UpdateApi(pairing.known, updates)::install,
                    )
                opened += feed
                return Hub(
                    identity,
                    updates,
                    config,
                    access,
                    accounts,
                    links,
                    reset,
                    { hubModule(about, dashboard, apis) },
                    opened,
                )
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

internal fun readHubVersion(): HubVersion {
    val properties = Properties()
    Hub::class.java.getResourceAsStream("/hub.properties")!!.use(properties::load)
    return HubVersion(properties.getProperty("version"), properties.getProperty("build").toInt())
}
