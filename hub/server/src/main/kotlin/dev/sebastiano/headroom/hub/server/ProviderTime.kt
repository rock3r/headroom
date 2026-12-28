package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.quota.QuotaHttpClient
import dev.sebastiano.headroom.quota.QuotaHttpRequest
import dev.sebastiano.headroom.quota.QuotaHttpResponse
import java.time.DateTimeException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlin.time.toKotlinInstant
import kotlinx.coroutines.currentCoroutineContext

/**
 * Notes what time it is for the provider, while requests run in this coroutine context. The clock
 * of the hub's computer may be wrong, and a reset expires by the clock of the provider.
 */
internal class ProviderTime : AbstractCoroutineContextElement(ProviderTime) {
    private class Reading(val atMost: Instant, val since: TimeMark)

    @Volatile private var last: Reading? = null

    /**
     * The provider has answered a request that began at [asked]. Its clock then shows [date] or a
     * time up to the length of the request later. The header has no parts of a second.
     */
    fun note(date: Instant?, asked: TimeMark, now: TimeMark) {
        last = date?.let { Reading(it + asked.elapsedNow() + 1.seconds, now) }
    }

    /**
     * A clock that does not jump. It starts with the later one of the provider's time and [local].
     * Null when the last answer did not say what time it is.
     */
    fun clock(local: Instant): (() -> Instant)? {
        val reading = last ?: return null
        val ahead = maxOf(local - (reading.atMost + reading.since.elapsedNow()), 0.seconds)
        return { reading.atMost + reading.since.elapsedNow() + ahead }
    }

    companion object Key : CoroutineContext.Key<ProviderTime>
}

/** Tells [ProviderTime] about each answer. */
internal class DatedHttpClient(
    private val client: QuotaHttpClient,
    private val time: TimeSource = TimeSource.Monotonic,
) : QuotaHttpClient {
    override suspend fun execute(request: QuotaHttpRequest): QuotaHttpResponse {
        val asked = time.markNow()
        val response = client.execute(request)
        currentCoroutineContext()[ProviderTime]?.note(
            httpDate(response.headers["date"]),
            asked,
            time.markNow(),
        )
        return response
    }
}

internal fun httpDate(text: String?): Instant? =
    try {
        text?.let {
            ZonedDateTime.parse(it, DateTimeFormatter.RFC_1123_DATE_TIME)
                .toInstant()
                .toKotlinInstant()
        }
    } catch (_: DateTimeException) {
        null
    }
