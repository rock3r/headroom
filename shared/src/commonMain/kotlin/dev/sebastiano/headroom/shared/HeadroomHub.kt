package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.hub.client.HubConnector
import dev.sebastiano.headroom.hub.client.HubController
import dev.sebastiano.headroom.hub.client.HubLive
import dev.sebastiano.headroom.hub.client.HubMemory
import dev.sebastiano.headroom.hub.client.HubRequest
import dev.sebastiano.headroom.hub.client.HubState
import dev.sebastiano.headroom.hub.client.HubStateKeeper
import dev.sebastiano.headroom.hub.client.HubUpdating
import dev.sebastiano.headroom.hub.client.HubView
import dev.sebastiano.headroom.hub.protocol.LiveCapability
import dev.sebastiano.headroom.hub.protocol.PAIRING_DIGITS
import dev.sebastiano.headroom.hub.protocol.PairingLink
import dev.sebastiano.headroom.hub.protocol.SettingsChange
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.IOException
import okio.Path

/** Connecting to a hub of the user's own, and leaving it again. */
public class HeadroomHub
internal constructor(
    link: HubLink,
    private val scope: CoroutineScope,
    private val moves: MoveKeeper = MoveKeeper(),
) {
    private val controller = link.controller
    private val live = link.live
    private val updating = link.updating

    /** How long the number from the dashboard is. */
    public val numberDigits: Int = PAIRING_DIGITS

    /** Calls [onChange] with the state now and at every change, until [Watch.cancel]. */
    public fun watch(onChange: (HubState) -> Unit): Watch = scope.watch(controller.state, onChange)

    /**
     * Calls [onChange] with what the hub sends now and at every change, or with null while there is
     * no hub, until [Watch.cancel].
     */
    public fun watchLive(onChange: (HubLiveUi?) -> Unit): Watch =
        scope.watch(
            live.view.map { it?.toUi(live.hubId.orEmpty()) }.distinctUntilChanged(),
            onChange,
        )

    /** Connects again now, for example after the computer slept or changed its network. */
    public fun wake() {
        live.wake()
    }

    /**
     * How long before it expires the hub uses a reset by itself, or 0 to leave them all to the
     * user. It is one setting for all devices, and comes back with [watchLive].
     */
    public fun setUseResetsMinutes(minutes: Int) {
        scope.launch {
            live.send(HubRequest.Settings(SettingsChange(useResetsMinutes = minutes)))
        }
    }

    /** The user has looked at the resets of this account: see [HubLiveUi.uncheckedAccounts]. */
    public fun confirmResets(accountId: String) {
        scope.launch { live.send(HubRequest.ConfirmResets(accountId)) }
    }

    /** What the hub said after the notice with the number [after], or null when it is away. */
    public suspend fun notices(after: Long): HubNoticesUi? =
        withContext(scope.coroutineContext.minusKey(Job)) {
            live.notices(after)?.let { HubNoticeMapping.notices(it, after) }
        }

    /** Whether [text] is a whole pairing link. */
    public fun isPairingLink(text: String): Boolean = PairingLink.parse(text) != null

    /** A link that the user opened or pasted. It contacts nothing. */
    public fun open(link: String) {
        controller.open(link)
    }

    /** The user agrees to contact the hub, which shows [deviceName] in its dashboard. */
    public fun confirm(deviceName: String) {
        controller.confirm(deviceName)
    }

    public fun tryAgain() {
        controller.tryAgain()
    }

    /** The number from the hub's dashboard. */
    public fun enter(number: String) {
        controller.enter(number)
    }

    public fun cancel() {
        controller.cancel()
    }

    /** Asks the hub if all is well. When it does so [quietly], it shows only what has changed. */
    public fun check(quietly: Boolean) {
        controller.check(quietly)
    }

    /**
     * Starts an update of the hub to its newest version. [HubState.Connected.update] says how far
     * it is.
     */
    public fun startUpdate() {
        updating.start()
    }

    /** It does nothing while accounts are on their way to the hub: see [HeadroomMoves]. */
    public fun leave() {
        val phase = moves.current.value?.phase
        if (phase == MovePhase.Preparing || phase == MovePhase.CommitPending) return
        controller.leave()
    }
}

/** What the app has from its hub, besides the accounts in the overview. */
public data class HubLiveUi(
    /** The hub is sending. If not, the accounts are as the hub sent them last. */
    val isLive: Boolean,
    /** The hub has sent its accounts at least once. */
    val hasState: Boolean,
    /** This app may add accounts to the hub and sign in to them again. */
    val canSignIn: Boolean,
    val canChangeSettings: Boolean,
    /** See [HeadroomHub.setUseResetsMinutes]. */
    val useResetsMinutes: Int,
    /** Tells one hub from another. */
    val hubId: String,
    /** The number of the newest notice, or 0. */
    val lastNotice: Long,
    /** Accounts whose provider this app does not know. A newer app does. */
    val unknownAccounts: List<UnknownAccountUi>,
    /** The IDs of the accounts that wait for [HeadroomHub.confirmResets]. */
    val uncheckedAccounts: Set<String>,
)

private fun HubView.toUi(hubId: String): HubLiveUi {
    val accounts = state?.accounts.orEmpty()
    val can = state?.can.orEmpty()
    return HubLiveUi(
        isLive = isLive,
        hasState = state != null,
        canSignIn = LiveCapability.ADD_ACCOUNT in can,
        canChangeSettings = LiveCapability.CHANGE_SETTINGS in can,
        useResetsMinutes = state?.settings?.useResetsMinutes ?: 0,
        hubId = hubId,
        lastNotice = state?.lastNotice ?: 0,
        unknownAccounts =
            accounts
                .filter { it.toState() == null }
                .map { UnknownAccountUi(it.id, it.providerName, it.nickname ?: it.label) },
        uncheckedAccounts =
            accounts.filter { LiveCapability.CONFIRM_RESETS in it.can }.map { it.id }.toSet(),
    )
}

public data class UnknownAccountUi(val id: String, val providerName: String, val name: String)

/** The connection to a hub, and what comes through it. */
internal class HubLink(
    val controller: HubController,
    val live: HubLive,
    val updating: HubUpdating,
)

internal fun HubLink(
    connector: HubConnector,
    memory: HubMemory,
    keeper: HubStateKeeper,
    scope: CoroutineScope,
): HubLink {
    val controller = HubController(connector, memory, scope)
    return HubLink(
        controller,
        HubLive(connector, controller, keeper, scope),
        HubUpdating(connector, controller, scope),
    )
}

/** Keeps the connection with the sign-ins, because it has a token too. */
internal class SecureHubMemory(private val secrets: SecureValueStore) : HubMemory {
    override fun load(): String? = secrets.read(KEY)

    override fun save(text: String): Boolean = secrets.write(KEY, text)

    override fun clear(): Boolean = secrets.delete(KEY)

    private companion object {
        const val KEY = "hub"
    }
}

/** A connection that is gone when the app quits. */
internal class ForgetfulHubMemory(private val isFull: Boolean = false) : HubMemory {
    private var text: String? = null

    override fun load(): String? = text

    override fun save(text: String): Boolean {
        if (!isFull) this.text = text
        return !isFull
    }

    override fun clear(): Boolean {
        text = null
        return true
    }
}

/** The last state of a hub, gone when the app quits. */
internal class ForgetfulHubState : HubStateKeeper {
    private var text: String? = null

    override fun load(): String? = text

    override fun save(text: String) {
        this.text = text
    }

    override fun clear() {
        text = null
    }
}

/** The last state of a hub, in the file at [path]. Losing it costs only a moment at the start. */
internal class FileHubState(
    private val path: Path,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
) : HubStateKeeper {
    override fun load(): String? =
        try {
            if (fileSystem.exists(path)) fileSystem.read(path) { readUtf8() } else null
        } catch (_: IOException) {
            null
        }

    override fun save(text: String) {
        try {
            val temporary = checkNotNull(path.parent) / "${path.name}.tmp"
            fileSystem.write(temporary) { writeUtf8(text) }
            fileSystem.atomicMove(temporary, path)
        } catch (_: IOException) {
            // The hub sends it again at the next start.
        }
    }

    override fun clear() {
        try {
            fileSystem.delete(path)
        } catch (_: IOException) {
            // The next hub has another ID, so nobody sees this one.
        }
    }
}
