package dev.sebastiano.headroom.hub.client

import dev.sebastiano.headroom.hub.protocol.HubDevice
import dev.sebastiano.headroom.hub.protocol.HubUpdate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The hub that this app has paired with, here and in the safe storage. */
internal class PairedHub(private val memory: HubMemory) {
    private val mutableHub = MutableStateFlow(memory.read())
    val hub: StateFlow<SavedHub?> = mutableHub.asStateFlow()

    /** The public name through which the hub answered last, or null when it was in this network. */
    var outsideHost: String? = null
        private set

    /** @return false when the storage did not take it. Then nothing has changed. */
    fun remember(new: SavedHub): Boolean {
        if (!memory.write(new)) return false
        mutableHub.value = new
        outsideHost = null
        return true
    }

    /** @return false when the storage did not let go of it. Then nothing has changed. */
    fun forget(): Boolean {
        if (!memory.clear()) return false
        mutableHub.value = null
        return true
    }

    /**
     * The hub answered on this [connection], so the app shows this address first.
     *
     * @param device what the hub said about this device, or null when it was not asked.
     */
    fun reached(connection: HubConnection, version: String, device: HubDevice? = null) {
        val known = hub.value ?: return
        val address = connection.address
        outsideHost = address.host.takeIf { connection.isOutside }
        val new =
            known.copy(
                addresses =
                    if (connection.isOutside) known.addresses
                    else listOf(address) + (known.addresses - address),
                version = version,
                outside = if (device == null) known.outside else device.outside,
            )
        // When this fails, the app only knows less the next time.
        if (new != known) memory.write(new)
        mutableHub.value = new
    }
}

/** How a hub was when the app looked. @property version null when the app did not learn it. */
internal class Checked(
    val health: HubHealth,
    val version: String? = null,
    val update: SeenUpdate? = null,
    val notice: HubNotice? = null,
)

/** What the hub said about its update. @property update null when it cannot update itself. */
internal class SeenUpdate(val update: HubUpdate?)

/** Asks the hub if all is well. */
internal suspend fun HubConnector.checkOn(paired: PairedHub): Checked {
    val hub = paired.hub.value ?: return Checked(HubHealth.Unknown)
    val found =
        when (val found = find(hub)) {
            is Found.Hub -> found
            is Found.Nothing -> return checked(found, hub)
        }
    return found.connection.use { connection ->
        val answer = connection.device(hub.token)
        if (answer !is HubAnswer.Ok) return Checked(answer.toHealth())
        paired.reached(connection, found.version, answer.value)
        Checked(HubHealth.Fine, update = connection.seenUpdate(hub.token, found.canUpdate))
    }
}

/** An old hub gets the token too, but only to say how its update is. */
private suspend fun HubConnector.checked(found: Found.Nothing, hub: SavedHub): Checked {
    val old = found.old ?: return Checked(found.reason.toHealth())
    val update = connect(old, hub).use { it.seenUpdate(hub.token, old.canUpdate) }
    return Checked(found.reason.toHealth(), old.version, update)
}

private suspend fun HubConnection.seenUpdate(token: String, canUpdate: Boolean): SeenUpdate? {
    if (!canUpdate) return SeenUpdate(null)
    val answer = update(token, start = false)
    return (answer as? HubAnswer.Ok)?.let { SeenUpdate(it.value) }
}

/** For the answers to a request with the device token. */
internal fun HubAnswer<*>.toHealth(): HubHealth =
    when (this) {
        is HubAnswer.Ok -> HubHealth.Fine
        HubAnswer.UnknownDevice -> HubHealth.Removed
        HubAnswer.OtherCertificate -> HubHealth.OtherCertificate
        HubAnswer.Unreachable,
        is HubAnswer.CodeRefused,
        HubAnswer.NotAHub -> HubHealth.Unreachable
    }

/** For the reasons that a search can give. */
internal fun HubFailure.toHealth(): HubHealth =
    when (this) {
        HubFailure.OtherCertificate -> HubHealth.OtherCertificate
        HubFailure.OtherHub -> HubHealth.OtherHub
        HubFailure.HubTooOld -> HubHealth.HubTooOld
        HubFailure.AppTooOld -> HubHealth.AppTooOld
        else -> HubHealth.Unreachable
    }
