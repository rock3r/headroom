package dev.sebastiano.headroom.hub.client

import dev.sebastiano.headroom.hub.protocol.HubUpdate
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
    memory: HubMemory,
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

    internal val paired = PairedHub(memory)

    /** What was known about the paired hub before the user opened a new link. */
    private var before: HubState.Connected? = null
    private var link: PairingLink? = null
    private var attempt: Attempt? = null
    private var deviceName = ""
    private var check: Job? = null

    /** Whether [check] changes something on the hub. */
    private var mustFinish = false

    private val mutableState = MutableStateFlow(resting())
    public val state: StateFlow<HubState> = mutableState.asStateFlow()

    private val PairingLink.leadsToThisHub: Boolean
        get() = paired.hub.value.let { it?.hubId == hubId && it.fingerprint == fingerprint }

    /** The user opened or pasted this text. */
    public fun open(text: String) {
        val connected = state.value as? HubState.Connected
        val new = PairingLink.parse(text)
        when {
            state.value is HubState.Leaving -> Unit
            // Android gives the app its last link again, for example after an update of the app.
            connected != null && !connected.health.needsNewLink && new?.leadsToThisHub != false ->
                Unit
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
        val now = state.value as? HubState.Connected ?: return
        val isAsking = check?.isActive == true
        if (now.isChecking || (isAsking && (quietly || mustFinish))) return
        if (!quietly) mutableState.value = now.copy(isChecking = true)
        ask {
            val work = suspend { connector.checkOn(paired) }
            if (quietly) work() else visibly(work)
        }
    }

    /**
     * Shows what [work] finds out. It takes the place of a check, which could know less.
     *
     * @param mustFinish no check may stop it, because it changes something on the hub.
     */
    internal fun ask(mustFinish: Boolean = false, work: suspend () -> Checked) {
        check?.cancel()
        this.mustFinish = mustFinish
        check = scope.launch { saw(work(), endsCheck = true) }
    }

    /** Shows how the hub was just now. */
    internal fun saw(checked: Checked, endsCheck: Boolean = false) {
        val shown = state.value as? HubState.Connected ?: return
        val known = paired.hub.value ?: return
        // Silence says nothing about an update. The hub is silent while it restarts.
        val update = if (checked.update != null) checked.update.update else shown.update
        mutableState.value =
            shown.copy(
                address = known.addresses.first().toString(),
                outside = paired.outsideHost.takeIf { checked.health == HubHealth.Fine },
                publicName = known.outside?.host,
                version = checked.version ?: known.version,
                health = checked.health,
                checkedAt = clock.seconds(),
                isChecking = shown.isChecking && !endsCheck,
                notice = checked.notice ?: shown.notice?.takeUnless { it.isOver(update) },
                update = update,
            )
    }

    /** Leaves the hub, also when it does not answer. */
    public fun leave() {
        val hub = paired.hub.value ?: return
        val last = state.value as? HubState.Connected ?: return
        check?.cancel()
        mutableState.value = HubState.Leaving
        scope.launch {
            val isRemoved = last.health == HubHealth.Removed || connector.removeFrom(hub)
            if (paired.forget()) {
                before = null
                mutableState.value =
                    if (isRemoved) HubState.NotConnected()
                    else HubState.NotConnected(HubNotice.RemoveInDashboard, last.address)
            } else {
                val health = if (isRemoved) HubHealth.Removed else HubHealth.Unknown
                mutableState.value =
                    connected(hub, health)
                        .copy(
                            checkedAt = if (isRemoved) clock.seconds() else null,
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
                endsAt = clock.seconds() + time.inWholeSeconds,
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
            when (val found = connector.findAt(link.addresses, link.fingerprint, link.hubId)) {
                is Found.Hub -> found
                is Found.Nothing -> return End(found.reason, found.old?.version)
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
        if (!paired.remember(new)) return End(HubFailure.CouldNotSave)
        before = null
        this.link = null
        attempt = null
        hub.close()
        mutableState.value = connected(new, HubHealth.Fine).copy(checkedAt = clock.seconds())
        return null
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
        paired.hub.value?.let { before ?: connected(it, HubHealth.Unknown) }
            ?: HubState.NotConnected()
}

private fun Clock.seconds(): Long = now().epochSeconds

private fun connected(hub: SavedHub, health: HubHealth) =
    HubState.Connected(
        address = hub.addresses.first().toString(),
        version = hub.version,
        health = health,
        publicName = hub.outside?.host,
    )

/** Tells [hub] that this device leaves. False when the hub may still have it in its list. */
private suspend fun HubConnector.removeFrom(hub: SavedHub): Boolean {
    val found = find(hub)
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

private fun HubNotice.isOver(update: HubUpdate?) =
    this == HubNotice.UpdateDidNotBegin && update?.state?.isInProgress == true
