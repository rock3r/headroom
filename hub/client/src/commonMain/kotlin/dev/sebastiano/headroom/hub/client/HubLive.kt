package dev.sebastiano.headroom.hub.client

import dev.sebastiano.headroom.hub.protocol.HubJson
import dev.sebastiano.headroom.hub.protocol.LiveHistory
import dev.sebastiano.headroom.hub.protocol.LiveNotices
import dev.sebastiano.headroom.hub.protocol.LiveState
import dev.sebastiano.headroom.hub.protocol.SignInProgress
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

/** Keeps the last state for the next start. It has the names of accounts, but no secrets. */
public interface HubStateKeeper {
    public fun load(): String?

    public fun save(text: String)

    public fun clear()
}

/**
 * What the app knows from its hub.
 *
 * @property state the last one that came, or null when none ever came.
 * @property isLive whether the hub is sending. If not, the [state] is an older one.
 */
public data class HubView(val state: LiveState?, val isLive: Boolean)

/**
 * Follows the live state of the hub that [controller] is connected to. It connects again by itself,
 * and tells the controller how the hub is. Call it from the thread of the [scope].
 *
 * @param follows false while nobody looks at the app, as on a phone in a pocket. The app then has
 *   no connection to the hub, and [catchUp] reads the newest state once.
 */
public class HubLive(
    private val connector: HubConnector,
    private val controller: HubController,
    private val keeper: HubStateKeeper,
    scope: CoroutineScope,
    private val follows: StateFlow<Boolean> = MutableStateFlow(true),
) {
    private val paired = controller.paired
    private val wakes = MutableStateFlow(0)
    private val mutableView = MutableStateFlow(firstView())

    /** The hub that the state in the [view] comes from. */
    public var hubId: String? = paired.hub.value?.hubId
        private set

    /** Null while there is no hub. */
    public val view: StateFlow<HubView?> = mutableView.asStateFlow()

    /** Whether somebody looks at the app, so that it stays connected or tries to. */
    public val isFollowing: Boolean
        get() = follows.value

    init {
        scope.launch {
            // The address can change while the app is connected. That is still the same hub.
            combine(paired.hub, wakes, follows) { hub, wake, isFollowing ->
                    Reason(hub?.hubId, hub?.token, wake, isFollowing)
                }
                .distinctUntilChanged()
                .collectLatest {
                    val hub = paired.hub.value
                    if (hub == null) {
                        keeper.clear()
                        mutableView.value = null
                    } else {
                        startWith(hub.hubId)
                        if (follows.value) follow()
                        else mutableView.update { view -> view?.copy(isLive = false) }
                    }
                }
        }
    }

    /** Connects again now, for example after the computer slept or changed its network. */
    public fun wake() {
        wakes.update { it + 1 }
    }

    /**
     * Reads the state of the hub once, for an app that does not follow it now.
     *
     * @return false when the hub did not send it.
     */
    public suspend fun catchUp(): Boolean {
        if (view.value?.isLive == true) return true
        val hub = paired.hub.value ?: return false
        startWith(hub.hubId)
        val end = withTimeoutOrNull(longestCatchUp) { listen(isOnce = true) {} }
        // The user left the hub while it answered, so the answer says nothing about the app now.
        if (!isPairedWith(hub.hubId, hub.token)) return false
        // The app began to follow the hub in the meantime, and knows more than this answer.
        if (view.value?.isLive == true) return true
        if (end != null) controller.saw(end)
        return end?.health == HubHealth.Fine
    }

    /** @return true when the hub did it, and false when it refused or did not answer. */
    public suspend fun send(request: HubRequest): Boolean =
        ask { send(it, request) } == HubAnswer.Ok(true)

    /** Does one step of a sign-in to a provider for the hub. */
    public suspend fun signIn(request: HubSignInRequest): HubAnswer<SignInProgress?> =
        ask { signIn(it, request) } ?: HubAnswer.Unreachable

    /** @return null when the hub cannot be found. Nothing was sent then. */
    public suspend fun reset(request: HubResetRequest): HubAnswer<HubResetAnswer>? = ask {
        reset(it, request)
    }

    /** @return null when the hub cannot be found. Nothing was sent then. */
    public suspend fun move(request: HubMoveRequest): HubAnswer<HubMoveAnswer>? = ask {
        move(it, request)
    }

    /** The hub that this app is connected to now, whether it answers or not. */
    public val pairedHubId: String?
        get() = paired.hub.value?.hubId

    /** The notices after the one with the number [after], or null when the hub did not say them. */
    public suspend fun notices(after: Long): LiveNotices? =
        (ask { notices(it, after) } as? HubAnswer.Ok)?.value

    /** How much of a window was used over time, or null when the hub did not say it. */
    public suspend fun history(accountId: String, windowId: String): LiveHistory? =
        (ask { history(it, accountId, windowId) } as? HubAnswer.Ok)?.value

    private suspend fun <T> ask(what: suspend HubConnection.(token: String) -> HubAnswer<T>) =
        paired.hub.value?.let { hub ->
            when (val found = connector.find(hub)) {
                is Found.Hub -> {
                    val answer = found.connection.use { it.what(hub.token) }
                    // It is there after all, so there is no reason to wait for the next try.
                    if (answer is HubAnswer.Ok && view.value?.isLive == false) wake()
                    answer
                }
                is Found.Nothing -> null
            }
        }

    /** A new hub can take the place of an old one. Nothing of the old one may stay. */
    private fun startWith(newId: String) {
        if (mutableView.value != null && hubId == newId) return
        hubId = newId
        keeper.clear()
        mutableView.value = HubView(null, isLive = false)
    }

    private suspend fun follow() {
        var pause = shortestPause
        while (true) {
            var wasThere = false
            val end = listen {
                wasThere = true
                pause = shortestPause
            }
            // A hub that was there a moment ago gets one more try before the user hears of it.
            if (!wasThere || end.health == HubHealth.Removed) {
                mutableView.update { it?.copy(isLive = false) }
                controller.saw(end)
            }
            if (end.health == HubHealth.Removed) awaitCancellation()
            delay(pause)
            pause = minOf(pause * 2, longestPause)
        }
    }

    /**
     * Shows what the hub sends until that ends, and returns why it ended.
     *
     * @param isOnce true to end after the first state.
     */
    private suspend fun listen(isOnce: Boolean = false, onFirst: () -> Unit): Checked {
        val hub = paired.hub.value ?: return Checked(HubHealth.Unknown)
        val found =
            when (val found = connector.find(hub)) {
                is Found.Hub -> found
                is Found.Nothing -> return Checked(found.reason.toHealth(), found.old?.version)
            }
        var end = HubHealth.Unreachable
        var isFirst = true
        found.connection.use { connection ->
            val answers = connection.live(hub.token).let { if (isOnce) it.take(1) else it }
            answers.collect { answer ->
                // It can come after the user has left the hub: see [catchUp].
                if (!isPairedWith(hub.hubId, hub.token)) return@collect
                if (answer !is HubAnswer.Ok) {
                    end = answer.toHealth()
                    return@collect
                }
                if (isFirst) {
                    isFirst = false
                    onFirst()
                    paired.reached(connection, found.version)
                    controller.saw(Checked(HubHealth.Fine, found.version))
                }
                val isLive = !isOnce || view.value?.isLive == true
                take(hub.hubId, answer.value, isLive)
                if (isOnce) end = HubHealth.Fine
            }
        }
        return Checked(end)
    }

    /** The address can change while the app is connected. That is still the same hub. */
    private fun isPairedWith(hubId: String, token: String): Boolean =
        paired.hub.value.let { it?.hubId == hubId && it.token == token }

    private fun take(hubId: String, new: LiveState, isLive: Boolean) {
        val last = mutableView.value?.state
        val newest = if (last != null && last.number > new.number) last else new
        mutableView.value = HubView(newest, isLive)
        if (newest != last) keeper.save(HubJson.encodeToString(KeptState(hubId, newest)))
    }

    private fun firstView(): HubView? {
        val hub = paired.hub.value ?: return null
        return HubView(keeper.read()?.takeIf { it.hubId == hub.hubId }?.state, isLive = false)
    }

    private companion object {
        val shortestPause = 1.seconds
        val longestPause = 60.seconds
        val longestCatchUp = 20.seconds
    }
}

/** Whatever makes the app connect anew when it changes. */
private data class Reason(
    val hubId: String?,
    val token: String?,
    val wake: Int,
    val follows: Boolean,
)

@Serializable private data class KeptState(val hubId: String, val state: LiveState)

private fun HubStateKeeper.read(): KeptState? =
    load()?.let { text ->
        try {
            HubJson.decodeFromString<KeptState>(text)
        } catch (_: SerializationException) {
            // The hub sends a new one soon.
            null
        }
    }
