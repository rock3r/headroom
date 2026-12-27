package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.NumberAnswer
import dev.sebastiano.headroom.hub.protocol.PAIRING_DIGITS
import dev.sebastiano.headroom.hub.protocol.PairRefusal
import dev.sebastiano.headroom.hub.protocol.PairRequest
import java.security.MessageDigest
import java.time.Instant
import java.time.InstantSource
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration
import kotlin.time.toKotlinDuration
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What the dashboard shows about the newest pairing code. */
internal sealed interface Invitation {
    data object None : Invitation

    /** Nobody has used the [code] yet. */
    class Open(val code: String, val left: Duration) : Invitation

    /** An app has used the code. The [device] waits for its number, or is paired already. */
    class Used(val device: DeviceEntity) : Invitation

    /** Nobody used the code in time, or the user cancelled it. */
    data object Expired : Invitation

    /** The app stopped, the user refused it, or the right number did not come in time. */
    data object Gone : Invitation
}

internal sealed interface PairResult {
    class Done(val token: String, val deviceName: String) : PairResult

    class Refused(val reason: PairRefusal) : PairResult
}

/**
 * Adds and removes devices. The codes are only in memory, so no copy of the database has one, and a
 * restart ends them.
 */
internal class Pairing(private val dao: DeviceDao, private val clock: InstantSource) {
    private class Code(val text: String, var end: Instant, var deviceId: String? = null)

    /** The newest one is the last. The others stay, to tell an old code from a wrong one. */
    private val codes = ArrayDeque<Code>()

    // One at a time, so a code works once and nobody gets more tries than allowed.
    private val turn = Mutex()

    /** Makes a new code, unless the last one can still be used. */
    suspend fun invite() = turn.withLock {
        if (state() is Invitation.Open || waiting() != null) return@withLock
        codes += Code(randomBytes(CODE_BYTES).toHexString(), clock.instant() + time)
        if (codes.size > MAX_CODES) codes.removeFirst()
    }

    suspend fun invitation(): Invitation = turn.withLock { state() }

    /** Ends the last code, and forgets the device that waits with it. */
    suspend fun cancelInvitation() = turn.withLock {
        waiting()?.let { dao.delete(it.id) }
        codes.lastOrNull()?.end = clock.instant()
    }

    suspend fun pair(request: PairRequest): PairResult = turn.withLock {
        val typed = request.code.encodeToByteArray()
        val code = codes.find { MessageDigest.isEqual(it.text.encodeToByteArray(), typed) }
        val refusal =
            when {
                code == null -> PairRefusal.UnknownCode
                code.deviceId != null -> PairRefusal.UsedCode
                clock.instant() >= code.end -> PairRefusal.ExpiredCode
                else -> null
            }
        if (code == null || refusal != null) {
            return PairResult.Refused(refusal ?: PairRefusal.UnknownCode)
        }
        val token = randomBytes(TOKEN_BYTES).toHexString()
        val device =
            DeviceEntity(
                id = UUID.randomUUID().toString(),
                name = freeName(cleanDeviceName(request.deviceName), devicesNow()),
                tokenHash = hash(token),
                number = randomDigits(PAIRING_DIGITS),
                addedAt = clock.millis(),
                seenAt = clock.millis(),
            )
        // The code is used up also when the hub stops before it can answer.
        code.deviceId = device.id
        dao.insert(device)
        PairResult.Done(token, device.name)
    }

    /**
     * Checks the number that the user typed into the app. The right one pairs the device, and the
     * last wrong one removes it. Returns null when the hub does not know the device any more.
     */
    suspend fun confirm(token: String, typed: String): NumberAnswer? = turn.withLock {
        val device = signedIn(token) ?: return null
        val triesLeft = MAX_TRIES - device.wrongNumbers
        // An app asks again when it did not get the answer to the right number.
        val number = device.number ?: return NumberAnswer(correct = true, triesLeft)
        if (MessageDigest.isEqual(number.encodeToByteArray(), typed.encodeToByteArray())) {
            dao.pair(device.id)
            return NumberAnswer(correct = true, triesLeft)
        }
        if (triesLeft > 1) dao.countWrongNumber(device.id) else dao.delete(device.id)
        NumberAnswer(correct = false, triesLeft - 1)
    }

    /** The device with this token, or null when the hub does not know it any more. */
    suspend fun signedIn(token: String): DeviceEntity? =
        dao.byTokenHash(hash(token))?.takeUnless(::isTooLate)?.also { device ->
            // Not at each request, to spare the disk.
            if (age(device.seenAt) >= seenStep) dao.markSeen(device.id, clock.millis())
        }

    /** The device with this ID, waiting or paired. */
    suspend fun device(id: String): DeviceEntity? = dao.byId(id)?.takeUnless(::isTooLate)

    suspend fun devices(): List<DeviceEntity> = turn.withLock { devicesNow() }

    private suspend fun devicesNow(): List<DeviceEntity> {
        dao.deleteWaitingSince((clock.instant() - time).toEpochMilli())
        return dao.all()
    }

    /** How long ago that was, for a [time] in milliseconds since 1970. */
    fun age(time: Long): Duration = (clock.millis() - time).coerceAtLeast(0).milliseconds

    suspend fun remove(id: String) = turn.withLock { dao.delete(id) }

    private suspend fun state(): Invitation {
        val code = codes.lastOrNull() ?: return Invitation.None
        val left = java.time.Duration.between(clock.instant(), code.end).toKotlinDuration()
        val id = code.deviceId
        if (id == null) {
            return if (left.isPositive()) Invitation.Open(code.text, left) else Invitation.Expired
        }
        return device(id)?.let(Invitation::Used) ?: Invitation.Gone
    }

    private suspend fun waiting(): DeviceEntity? =
        (state() as? Invitation.Used)?.device?.takeIf { it.number != null }

    private fun isTooLate(device: DeviceEntity): Boolean =
        device.number != null && Instant.ofEpochMilli(device.addedAt) + time <= clock.instant()

    private fun hash(token: String): String =
        MessageDigest.getInstance("SHA-256").digest(token.encodeToByteArray()).toHexString()

    companion object {
        /** For using a code, and then again for typing the number. */
        val lifetime = 10.minutes
        private val time = lifetime.toJavaDuration()
        private const val CODE_BYTES = 16
        private const val TOKEN_BYTES = 32
        private const val MAX_CODES = 20
        const val MAX_TRIES = 3
        private val seenStep = 30.seconds
    }
}

/** A name that a person can read in one line. It comes from the other side. */
internal fun cleanDeviceName(name: String): String {
    val hidden =
        setOf(
            CharCategory.CONTROL,
            CharCategory.FORMAT,
            CharCategory.LINE_SEPARATOR,
            CharCategory.PARAGRAPH_SEPARATOR,
        )
    return name
        .filterNot { it.category in hidden }
        .trim()
        .take(MAX_NAME)
        .ifEmpty { "Device without a name" }
}

private const val MAX_NAME = 64

/** Two devices with one name look the same in the dashboard, so the second one gets a number. */
private fun freeName(name: String, others: List<DeviceEntity>): String {
    val taken = others.mapTo(mutableSetOf()) { it.name }
    val names = sequenceOf(name) + generateSequence(2) { it + 1 }.map { "$name $it" }
    return names.first { it !in taken }
}
