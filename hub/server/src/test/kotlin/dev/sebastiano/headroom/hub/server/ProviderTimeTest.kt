package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.quota.QuotaHttpClient
import dev.sebastiano.headroom.quota.QuotaHttpRequest
import dev.sebastiano.headroom.quota.QuotaHttpResponse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TestTimeSource
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext

class ProviderTimeTest {
    private val time = TestTimeSource()
    private val seen = ProviderTime()
    private var headers = mapOf("date" to "Sun, 06 Nov 1994 08:49:37 GMT")
    private val client =
        DatedHttpClient(
            object : QuotaHttpClient {
                override suspend fun execute(request: QuotaHttpRequest): QuotaHttpResponse {
                    time += 4.seconds
                    return QuotaHttpResponse(statusCode = 200, headers = headers, body = "")
                }
            },
            time,
        )

    @Test
    fun `the time can be later by the request and one second and then counts on`() = runTest {
        ask()
        val clock = assertNotNull(seen.clock(local = SENT - 1.hours))
        assertEquals(SENT + 5.seconds, clock())
        time += 1.minutes
        assertEquals(SENT + 65.seconds, clock())
    }

    @Test
    fun `a clock of the hub that is later wins`() = runTest {
        ask()
        time += 10.seconds
        val clock = assertNotNull(seen.clock(local = SENT + 1.hours))
        time += 1.minutes
        assertEquals(SENT + 1.hours + 1.minutes, clock())
    }

    @Test
    fun `an answer without a time is no clock also after one that had it`() = runTest {
        assertNull(seen.clock(SENT))
        ask()
        headers = emptyMap()
        ask()
        assertNull(seen.clock(SENT))
        assertNull(httpDate("yesterday"))
    }

    private suspend fun ask() {
        withContext(seen) { client.execute(QuotaHttpRequest(url = "https://example.com")) }
    }

    private companion object {
        val SENT = Instant.parse("1994-11-06T08:49:37Z")
    }
}
