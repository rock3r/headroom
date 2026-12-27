package dev.sebastiano.headroom.hub.server

import java.time.Instant
import java.time.InstantSource
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.hours
import kotlin.time.toJavaDuration

/** The open sessions of the dashboard. They are only in memory, so a restart ends them. */
internal class Sessions(private val clock: InstantSource) {
    private val ends = ConcurrentHashMap<String, Instant>()

    /** Returns the new session's ID. */
    fun start(): String {
        val now = clock.instant()
        ends.values.removeIf { it <= now }
        val id = randomBytes(ID_BYTES).toHexString()
        ends[id] = now + lifetime.toJavaDuration()
        return id
    }

    fun isOpen(id: String): Boolean = ends[id]?.let { clock.instant() < it } ?: false

    fun end(id: String) {
        ends.remove(id)
    }

    fun endAll() {
        ends.clear()
    }

    companion object {
        val lifetime = 12.hours
        private const val ID_BYTES = 32
    }
}
