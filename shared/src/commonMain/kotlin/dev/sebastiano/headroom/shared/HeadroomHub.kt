package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.hub.client.HubController
import dev.sebastiano.headroom.hub.client.HubMemory
import dev.sebastiano.headroom.hub.client.HubState
import dev.sebastiano.headroom.hub.protocol.PAIRING_DIGITS
import dev.sebastiano.headroom.hub.protocol.PairingLink
import kotlinx.coroutines.CoroutineScope

/** Connecting to a hub of the user's own, and leaving it again. */
public class HeadroomHub
internal constructor(private val controller: HubController, private val scope: CoroutineScope) {
    /** How long the number from the dashboard is. */
    public val numberDigits: Int = PAIRING_DIGITS

    /** Calls [onChange] with the state now and at every change, until [Watch.cancel]. */
    public fun watch(onChange: (HubState) -> Unit): Watch = scope.watch(controller.state, onChange)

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

    /** Asks the hub if all is well. */
    public fun check() {
        controller.check()
    }

    /** Asks too, but shows only when something has changed. */
    public fun checkQuietly() {
        controller.check(quietly = true)
    }

    public fun leave() {
        controller.leave()
    }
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
