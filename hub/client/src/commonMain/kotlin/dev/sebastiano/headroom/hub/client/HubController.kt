package dev.sebastiano.headroom.hub.client

import dev.sebastiano.headroom.hub.protocol.PairAnswer
import dev.sebastiano.headroom.hub.protocol.PairRefusal
import dev.sebastiano.headroom.hub.protocol.PairRequest
import dev.sebastiano.headroom.hub.protocol.PairingLink
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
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
    private val clock: Clock = Clock.System,
) {
    /** One try to pair, from the user's yes to the end. */
    private class Attempt(val link: PairingLink) {
        val number = NumberExchange()
        var device: PairAnswer? = null
        var version = ""
        var connection: HubConnection? = null
        var job: Job? = null
    }

    /** Why an attempt ended. @property version of a hub that is too old. */
    private class End(val reason: HubFailure, val version: String? = null)

    private class Checked(val health: HubHealth, val version: String? = null)

    private var saved: SavedHub? = memory.read()

    /** What was known about [saved] before the user opened a new link. */
    private var before: HubState.Connected? = null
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
                if (connected != null) {
                    before = connected.copy(isChecking = false, notice = null)
                }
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
        if (now.isChecking) return
        mutableState.value = now.copy(problem = null, isChecking = true)
        current.number.type(number)
    }

    /** Goes back to where the user was before the link. */
    public fun cancel() {
        endAttempt()
        link = null
        mutableState.value = resting()
    }

    /**
     * Asks the hub if all is well. It does nothing while there is no hub, or while it runs.
     *
     * @param quietly shows only what has changed, and not that it asks.
     */
    public fun check(quietly: Boolean = false) {
        val hub = saved ?: return
        val now = state.value as? HubState.Connected ?: return
        if (now.isChecking || (quietly && check?.isActive == true)) return
        if (!quietly) mutableState.value = now.copy(isChecking = true)
        check?.cancel()
        check = scope.launch {
            val checked = if (quietly) healthOf(hub) else visibly { healthOf(hub) }
            val shown = state.value as? HubState.Connected ?: return@launch
            val known = saved ?: return@launch
            mutableState.value =
                shown.copy(
                    address = known.addresses.first().toString(),
                    version = checked.version ?: known.version,
                    health = checked.health,
                    checkedAt = now(),
                    isChecking = false,
                )
        }
    }

    /** Leaves the hub, also when it does not answer. */
    public fun leave() {
        val hub = saved ?: return
        val last = state.value as? HubState.Connected ?: return
        check?.cancel()
        mutableState.value = HubState.Leaving
        scope.launch {
            val isRemoved = last.health == HubHealth.Removed || connector.removeFrom(hub)
            if (memory.clear()) {
                saved = null
                before = null
                mutableState.value =
                    if (isRemoved) HubState.NotConnected()
                    else HubState.NotConnected(HubNotice.RemoveInDashboard, last.address)
            } else {
                val health = if (isRemoved) HubHealth.Removed else HubHealth.Unknown
                mutableState.value =
                    connected(hub, health)
                        .copy(
                            checkedAt = if (isRemoved) now() else null,
                            notice = HubNotice.CouldNotForget,
                        )
            }
        }
    }

    private fun pair() {
        val link = link ?: return
        val current = Attempt(link)
        attempt = current
        mutableState.value = HubState.Contacting(link.addresses.first().toString())
        current.job = scope.launch {
            val end = run(current)
            if (end != null) {
                val address = current.connection?.address ?: link.addresses.first()
                endAttempt()
                mutableState.value = HubState.Failed(address.toString(), end.reason, end.version)
            }
        }
    }

    /** Returns why the pairing ended, or null when this app is connected. */
    private suspend fun run(current: Attempt): End? {
        val problem = visibly { introduce(current) }
        val hub = current.connection
        val device = current.device
        if (problem != null || hub == null || device == null) {
            return problem ?: End(HubFailure.Unreachable)
        }
        val time = device.secondsToConfirm.seconds
        mutableState.value =
            HubState.EnterNumber(
                address = hub.address.toString(),
                deviceName = device.deviceName,
                endsAt = now() + time.inWholeSeconds,
            )
        val end =
            withTimeoutOrNull(time) {
                current.number.run(hub, device.token) { problem ->
                    val now = state.value as? HubState.EnterNumber
                    if (now != null) {
                        mutableState.value = now.copy(problem = problem, isChecking = false)
                    }
                }
            }
        return when (end) {
            NumberEnd.Right -> finish(current, hub, device.token)
            NumberEnd.Wrong -> End(HubFailure.WrongNumber)
            NumberEnd.Refused -> End(HubFailure.Refused)
            null -> End(HubFailure.TooLate)
        }
    }

    /** Finds the hub and gives it the code. Returns what went wrong, or null. */
    private suspend fun introduce(current: Attempt): End? {
        val link = current.link
        val found =
            when (val found = connector.find(link.addresses, link.fingerprint, link.hubId)) {
                is Found.Hub -> found
                is Found.Nothing -> return End(found.reason, found.version)
            }
        current.connection = found.connection
        current.version = found.version
        return when (val answer = found.connection.pair(PairRequest(link.code, deviceName))) {
            is HubAnswer.Ok -> {
                current.device = answer.value
                null
            }
            is HubAnswer.CodeRefused -> End(answer.reason.toFailure())
            HubAnswer.Unreachable -> End(HubFailure.Unreachable)
            HubAnswer.OtherCertificate -> End(HubFailure.OtherCertificate)
            HubAnswer.UnknownDevice,
            HubAnswer.NotAHub -> End(HubFailure.OtherHub)
        }
    }

    private fun finish(
        current: Attempt,
        hub: HubConnection,
        token: String,
    ): End? {
        val link = current.link
        val addresses = listOf(hub.address) + (link.addresses - hub.address)
        val new = SavedHub(link.hubId, addresses, link.fingerprint, token, current.version)
        if (!memory.write(new)) return End(HubFailure.CouldNotSave)
        saved = new
        before = null
        this.link = null
        attempt = null
        hub.close()
        mutableState.value = connected(new, HubHealth.Fine).copy(checkedAt = now())
        return null
    }

    private suspend fun healthOf(hub: SavedHub): Checked {
        val found =
            when (val found = connector.find(hub.addresses, hub.fingerprint, hub.hubId)) {
                is Found.Hub -> found
                is Found.Nothing -> return Checked(found.reason.toHealth(), found.version)
            }
        val answer = found.connection.use { it.device(hub.token) }
        if (answer == HubAnswer.UnknownDevice) return Checked(HubHealth.Removed)
        if (answer !is HubAnswer.Ok) return Checked(HubHealth.Unreachable)
        val address = found.connection.address
        val new =
            hub.copy(
                addresses = listOf(address) + (hub.addresses - address),
                version = found.version,
            )
        // When this fails, the app only starts with the older address the next time.
        if (new != hub) memory.write(new)
        saved = new
        return Checked(HubHealth.Fine)
    }

    /** Stops the attempt, and tells the hub that nobody waits any more. */
    private fun endAttempt() {
        val current = attempt ?: return
        attempt = null
        val hub = current.connection
        val token = current.device?.token
        if (hub != null) {
            scope.launch {
                if (token != null) hub.leave(token)
                hub.close()
            }
        }
        current.job?.cancel()
    }

    private fun resting(): HubState =
        saved?.let { before ?: connected(it, HubHealth.Unknown) } ?: HubState.NotConnected()

    private fun now(): Long = clock.now().epochSeconds
}

private fun connected(hub: SavedHub, health: HubHealth) =
    HubState.Connected(hub.addresses.first().toString(), hub.version, health)

/** Tells [hub] that this device leaves. False when the hub may still have it in its list. */
private suspend fun HubConnector.removeFrom(hub: SavedHub): Boolean {
    val found = find(hub.addresses, hub.fingerprint, hub.hubId)
    if (found !is Found.Hub) return false
    val answer = found.connection.use { it.leave(hub.token) }
    return answer is HubAnswer.Ok || answer == HubAnswer.UnknownDevice
}

/** A step that is over before anybody can read it looks like a mistake, so it takes a moment. */
private suspend fun <T> visibly(work: suspend () -> T): T = coroutineScope {
    val moment = launch { delay(500.milliseconds) }
    work().also { moment.join() }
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
