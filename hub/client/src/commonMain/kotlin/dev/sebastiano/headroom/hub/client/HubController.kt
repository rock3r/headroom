package dev.sebastiano.headroom.hub.client

import dev.sebastiano.headroom.hub.protocol.HubDevice
import dev.sebastiano.headroom.hub.protocol.PairRefusal
import dev.sebastiano.headroom.hub.protocol.PairRequest
import dev.sebastiano.headroom.hub.protocol.PairingLink
import dev.sebastiano.headroom.hub.protocol.pairingNumber
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Connects this app to a hub, looks after the connection, and leaves again. Each step of the user
 * is one function, and [state] says what comes next. Call it from one thread, the one of the
 * [scope].
 */
public class HubController(
    private val connector: HubConnector,
    private val memory: HubMemory,
    private val scope: CoroutineScope,
) {
    /** One try to pair, from the user's yes to the end. */
    private class Attempt(val link: PairingLink) {
        val nonce = Uuid.random().toHexString()
        val number = pairingNumber(link.hubId, link.fingerprint, link.code, nonce)
        val numberTyped = CompletableDeferred<Unit>()
        var token: String? = null
        var connection: HubConnection? = null
        var job: Job? = null
    }

    private var saved: SavedHub? = memory.read()
    private var link: PairingLink? = null
    private var attempt: Attempt? = null
    private var deviceName = ""
    private var check: Job? = null

    private val mutableState = MutableStateFlow(resting())
    public val state: StateFlow<HubState> = mutableState.asStateFlow()

    /** The user opened or pasted this text. */
    public fun open(text: String) {
        val connected = state.value as? HubState.Connected
        val new = PairingLink.parse(text)
        when {
            state.value is HubState.Leaving -> Unit
            connected != null && !connected.health.needsNewLink ->
                mutableState.value = connected.copy(notice = HubNotice.AlreadyConnected)
            new == null ->
                if (connected == null && attempt == null) {
                    mutableState.value = HubState.NotConnected(HubNotice.NotALink)
                }
            else -> {
                endAttempt()
                check?.cancel()
                link = new
                mutableState.value = HubState.Confirm(new.addresses.map { it.toString() })
            }
        }
    }

    /** The user agrees to the addresses of the link. [name] is what the dashboard shows. */
    public fun confirm(name: String) {
        if (state.value !is HubState.Confirm) return
        deviceName = name
        pair()
    }

    /** Uses the same link again. */
    public fun tryAgain() {
        val failed = state.value as? HubState.Failed ?: return
        if (failed.reason.canTryAgain && link != null) pair() else mutableState.value = resting()
    }

    /** The user typed the number from the dashboard. */
    public fun enter(number: String) {
        val now = state.value as? HubState.EnterNumber ?: return
        val current = attempt ?: return
        if (number.filter(Char::isDigit) == current.number) {
            mutableState.value = HubState.WaitForApproval(now.address, now.deviceName)
            current.numberTyped.complete(Unit)
        } else if (now.wrong + 1 >= MAX_WRONG) {
            endAttempt()
            mutableState.value = HubState.Failed(now.address, HubFailure.WrongNumber)
        } else {
            mutableState.value = now.copy(wrong = now.wrong + 1)
        }
    }

    /** Goes back to where the user was before the link. */
    public fun cancel() {
        endAttempt()
        link = null
        mutableState.value = resting()
    }

    /** Asks the hub if all is well. It does nothing while there is no hub, or while it runs. */
    public fun check() {
        val hub = saved ?: return
        val now = state.value as? HubState.Connected ?: return
        if (check?.isActive == true) return
        mutableState.value = now.copy(isChecking = true)
        check = scope.launch {
            val health = healthOf(hub)
            val shown = state.value as? HubState.Connected ?: return@launch
            val known = saved ?: return@launch
            mutableState.value =
                shown.copy(
                    address = known.addresses.first().toString(),
                    version = known.version,
                    health = health,
                    isChecking = false,
                )
        }
    }

    /** Leaves the hub, also when it does not answer. */
    public fun leave() {
        val hub = saved ?: return
        if (state.value !is HubState.Connected) return
        check?.cancel()
        mutableState.value = HubState.Leaving
        scope.launch {
            val found = connector.find(hub.addresses, hub.fingerprint, hub.hubId)
            val isRemoved =
                found is Found.Hub &&
                    found.connection.use {
                        val answer = it.leave(hub.token)
                        answer is HubAnswer.Ok || answer == HubAnswer.UnknownDevice
                    }
            if (memory.clear()) {
                saved = null
                val notice = if (isRemoved) null else HubNotice.RemoveInDashboard
                mutableState.value = HubState.NotConnected(notice)
            } else {
                val health = if (isRemoved) HubHealth.Removed else HubHealth.Unknown
                mutableState.value = connected(hub, health).copy(notice = HubNotice.CouldNotForget)
            }
        }
    }

    private fun pair() {
        val link = link ?: return
        val current = Attempt(link)
        attempt = current
        mutableState.value = HubState.Contacting(link.addresses.first().toString())
        current.job = scope.launch {
            val failure = run(current)
            if (failure != null) {
                val address = current.connection?.address ?: link.addresses.first()
                endAttempt()
                mutableState.value = HubState.Failed(address.toString(), failure)
            }
        }
    }

    /** Returns why the pairing ended, or null when this app is connected. */
    private suspend fun run(current: Attempt): HubFailure? {
        val link = current.link
        val found =
            when (val found = connector.find(link.addresses, link.fingerprint, link.hubId)) {
                is Found.Hub -> found
                is Found.Nothing -> return found.reason
            }
        val hub = found.connection
        current.connection = hub
        val answer = hub.pair(PairRequest(link.code, deviceName, current.nonce))
        val device =
            when (answer) {
                is HubAnswer.Ok -> answer.value
                is HubAnswer.CodeRefused -> return answer.reason.toFailure()
                HubAnswer.Unreachable -> return HubFailure.Unreachable
                HubAnswer.OtherCertificate -> return HubFailure.OtherCertificate
                HubAnswer.UnknownDevice,
                HubAnswer.NotAHub -> return HubFailure.OtherHub
            }
        current.token = device.token
        mutableState.value = HubState.EnterNumber(hub.address.toString(), deviceName)
        val isApproved =
            withTimeoutOrNull(device.secondsToApprove.seconds) { awaitApproval(hub, device.token) }
        if (isApproved != true) {
            return if (isApproved == null) HubFailure.NotApprovedInTime else HubFailure.Refused
        }
        // The user may approve first. The number still proves that this is their own dashboard.
        current.numberTyped.await()
        return finish(current, hub, device.token, found.version)
    }

    private fun finish(
        current: Attempt,
        hub: HubConnection,
        token: String,
        version: String,
    ): HubFailure? {
        val link = current.link
        val addresses = listOf(hub.address) + (link.addresses - hub.address)
        val new = SavedHub(link.hubId, addresses, link.fingerprint, token, version)
        if (!memory.write(new)) return HubFailure.CouldNotSave
        saved = new
        this.link = null
        attempt = null
        hub.close()
        mutableState.value = connected(new, HubHealth.Fine)
        return null
    }

    /** True when the user approved this app, false when they refused it. */
    private suspend fun awaitApproval(hub: HubConnection, token: String): Boolean {
        while (true) {
            val answer: HubAnswer<HubDevice> = hub.device(token)
            if (answer is HubAnswer.Ok && answer.value.approved) return true
            if (answer == HubAnswer.UnknownDevice) return false
            // Anything else can pass, such as a Wi-Fi that is away for a moment.
            delay(pause)
        }
    }

    private suspend fun healthOf(hub: SavedHub): HubHealth {
        val found =
            when (val found = connector.find(hub.addresses, hub.fingerprint, hub.hubId)) {
                is Found.Hub -> found
                is Found.Nothing -> return found.reason.toHealth()
            }
        val answer = found.connection.use { it.device(hub.token) }
        if (answer == HubAnswer.UnknownDevice) return HubHealth.Removed
        if (answer !is HubAnswer.Ok) return HubHealth.Unreachable
        val address = found.connection.address
        val new =
            hub.copy(
                addresses = listOf(address) + (hub.addresses - address),
                version = found.version,
            )
        // When this fails, the app only starts with the older address the next time.
        if (new != hub) memory.write(new)
        saved = new
        return HubHealth.Fine
    }

    /** Stops the attempt, and tells the hub that nobody waits any more. */
    private fun endAttempt() {
        val current = attempt ?: return
        attempt = null
        val hub = current.connection
        val token = current.token
        if (hub != null) {
            scope.launch {
                if (token != null) hub.leave(token)
                hub.close()
            }
        }
        current.job?.cancel()
    }

    private fun resting(): HubState =
        saved?.let { connected(it, HubHealth.Unknown) } ?: HubState.NotConnected()

    private fun connected(hub: SavedHub, health: HubHealth) =
        HubState.Connected(hub.addresses.first().toString(), hub.version, health)

    private companion object {
        const val MAX_WRONG = 3
        val pause = 2.seconds
    }
}

private fun PairRefusal.toFailure(): HubFailure =
    when (this) {
        PairRefusal.UnknownCode -> HubFailure.LinkUnknown
        PairRefusal.ExpiredCode -> HubFailure.LinkExpired
        PairRefusal.UsedCode -> HubFailure.LinkUsed
    }

/** For the reasons that a search can give. */
private fun HubFailure.toHealth(): HubHealth =
    when (this) {
        HubFailure.OtherCertificate -> HubHealth.OtherCertificate
        HubFailure.OtherHub -> HubHealth.OtherHub
        HubFailure.HubTooOld -> HubHealth.HubTooOld
        HubFailure.AppTooOld -> HubHealth.AppTooOld
        else -> HubHealth.Unreachable
    }
