package dev.sebastiano.headroom.hub.server

import java.security.SecureRandom

/**
 * The one place where the hub makes a [SecureRandom]. Lint's TrulyRandom check, about Android 4.3
 * and older, is ignored for this file only, in `lint.xml`.
 */
private val random = SecureRandom()

internal fun randomBytes(count: Int): ByteArray = ByteArray(count).also(random::nextBytes)

internal fun randomDigits(count: Int): String = randomText(count, "0123456789")

internal fun randomText(count: Int, alphabet: String): String =
    (1..count).joinToString("") { alphabet[random.nextInt(alphabet.length)].toString() }
