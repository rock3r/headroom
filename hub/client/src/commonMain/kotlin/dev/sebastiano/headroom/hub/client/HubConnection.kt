package dev.sebastiano.headroom.hub.client

import dev.sebastiano.headroom.hub.protocol.HubAddress
import dev.sebastiano.headroom.hub.protocol.HubDevice
import dev.sebastiano.headroom.hub.protocol.HubHello
import dev.sebastiano.headroom.hub.protocol.HubUpdate
import dev.sebastiano.headroom.hub.protocol.LiveHistory
import dev.sebastiano.headroom.hub.protocol.LiveNotices
import dev.sebastiano.headroom.hub.protocol.LiveState
import dev.sebastiano.headroom.hub.protocol.NumberAnswer
import dev.sebastiano.headroom.hub.protocol.OutsideAccess
import dev.sebastiano.headroom.hub.protocol.PairAnswer
import dev.sebastiano.headroom.hub.protocol.PairRefusal
import dev.sebastiano.headroom.hub.protocol.PairRequest
import dev.sebastiano.headroom.hub.protocol.SignInProgress
import kotlinx.coroutines.flow.Flow

public interface HubConnector {
    /** The connection accepts only the certificate with this SHA-256 [fingerprint]. */
    public fun connect(address: HubAddress, fingerprint: String): HubConnection

    /**
     * The way through the internet. The connection accepts a certificate that the system trusts,
     * and only answers that say that they come from the hub with this [hubId].
     */
    public fun connect(outside: OutsideAccess, hubId: String): HubConnection
}

/** One address of a hub. No call throws, except when its coroutine is cancelled. */
public interface HubConnection : AutoCloseable {
    public val address: HubAddress

    /** True when it goes through the internet. */
    public val isOutside: Boolean
        get() = false

    public suspend fun hello(): HubAnswer<HubHello>

    public suspend fun pair(request: PairRequest): HubAnswer<PairAnswer>

    public suspend fun device(token: String): HubAnswer<HubDevice>

    /** Sends the [number] that the user read in the dashboard. */
    public suspend fun confirm(token: String, number: String): HubAnswer<NumberAnswer>

    public suspend fun leave(token: String): HubAnswer<Unit>

    /**
     * The live states, each one when it comes. The last answer is not [HubAnswer.Ok], and says why
     * no more come.
     */
    public fun live(token: String): Flow<HubAnswer<LiveState>>

    /** The answer is false when the hub did not do it, for example because it may not. */
    public suspend fun send(token: String, request: HubRequest): HubAnswer<Boolean>

    /** The answer is null when the hub does not have the sign-in, or refuses to start it. */
    public suspend fun signIn(
        token: String,
        request: HubSignInRequest,
    ): HubAnswer<SignInProgress?>

    /** The hub talks to the provider before it answers, so this can take a while. */
    public suspend fun reset(token: String, request: HubResetRequest): HubAnswer<HubResetAnswer>

    /** Only [HubAnswer.Ok] says where a move is. */
    public suspend fun move(token: String, request: HubMoveRequest): HubAnswer<HubMoveAnswer>

    /** The notices after the one with the number [after]. */
    public suspend fun notices(token: String, after: Long): HubAnswer<LiveNotices>

    public suspend fun history(
        token: String,
        accountId: String,
        windowId: String,
    ): HubAnswer<LiveHistory>

    /**
     * How far the hub is with updating itself, after it was told to [start] or not. This works with
     * a hub of any version. The answer is null when the hub cannot update itself.
     */
    public suspend fun update(token: String, start: Boolean): HubAnswer<HubUpdate?>
}

public sealed interface HubAnswer<out T> {
    public data class Ok<T>(val value: T) : HubAnswer<T>

    public data object Unreachable : HubAnswer<Nothing>

    public data object OtherCertificate : HubAnswer<Nothing>

    /** The hub does not know this token. */
    public data object UnknownDevice : HubAnswer<Nothing>

    /** The hub did not take the code. */
    public data class CodeRefused(val reason: PairRefusal) : HubAnswer<Nothing>

    /** An answer that no hub gives. */
    public data object NotAHub : HubAnswer<Nothing>
}
