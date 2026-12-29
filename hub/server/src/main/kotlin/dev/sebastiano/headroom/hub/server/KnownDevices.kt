package dev.sebastiano.headroom.hub.server

import java.security.MessageDigest
import java.time.InstantSource
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged

/** Finds out which device calls. A device that waits too long for its number is not there. */
internal class KnownDevices(private val dao: DeviceDao, private val clock: InstantSource) {
    /** The device with this token, or null when the hub does not know it any more. */
    suspend fun signedIn(token: String): DeviceEntity? =
        dao.byTokenHash(hashOf(token))?.takeUnless(::isTooLate)?.also { markSeen(it) }

    /** The device with this ID, waiting or paired. */
    suspend fun device(id: String): DeviceEntity? = dao.byId(id)?.takeUnless(::isTooLate)

    /** Ask this again when work for a device ends later than its request. */
    suspend fun mayMakeChanges(id: String): Boolean =
        device(id)?.let { it.number == null && !it.readOnly } == true

    /** If this device is read-only, now and after each change. Null when it is not paired. */
    fun isReadOnly(id: String): Flow<Boolean?> = dao.observeReadOnly(id).distinctUntilChanged()

    /** The connection to this device works at this moment. */
    suspend fun seen(id: String) {
        dao.byId(id)?.let { markSeen(it) }
    }

    /** How long ago that was, for a [time] in milliseconds since 1970. */
    fun age(time: Long): Duration = (clock.millis() - time).coerceAtLeast(0).milliseconds

    private suspend fun markSeen(device: DeviceEntity) {
        // Not at each request, to spare the disk.
        if (age(device.seenAt) >= seenStep) dao.markSeen(device.id, clock.millis())
    }

    private fun isTooLate(device: DeviceEntity): Boolean =
        device.number != null && age(device.addedAt) >= Pairing.lifetime

    private companion object {
        val seenStep = 30.seconds
    }
}

/** The hub saves only this of a device's token. */
internal fun hashOf(token: String): String =
    MessageDigest.getInstance("SHA-256").digest(token.encodeToByteArray()).toHexString()
