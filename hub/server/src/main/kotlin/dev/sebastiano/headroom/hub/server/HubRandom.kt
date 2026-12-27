package dev.sebastiano.headroom.hub.server

import java.security.SecureRandom

/**
 * The one place where the hub makes a [SecureRandom]. Lint's TrulyRandom check, about Android 4.3
 * and older, is ignored for this file only, in `lint.xml`.
 */
private val random = SecureRandom()

internal fun randomBytes(count: Int): ByteArray = ByteArray(count).also(random::nextBytes)

internal fun randomDigits(count: Int): String =
    (1..count).joinToString("") { random.nextInt(DIGITS).toString() }

private const val DIGITS = 10
