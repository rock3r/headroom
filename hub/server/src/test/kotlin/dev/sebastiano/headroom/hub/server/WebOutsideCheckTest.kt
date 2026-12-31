package dev.sebastiano.headroom.hub.server

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import dev.sebastiano.headroom.hub.protocol.OutsideAccess
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class WebOutsideCheckTest {
    private var answer: HttpExchange.() -> Pair<Int, String?> = { 200 to null }
    private val server =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                val (status, hub) = exchange.answer()
                hub?.let { exchange.responseHeaders.add("Headroom-Hub", it) }
                if (status == 302) exchange.responseHeaders.add("Location", "/sign-in")
                exchange.sendResponseHeaders(status, -1)
                exchange.close()
            }
            start()
        }
    private val access = OutsideAccess("127.0.0.1:${server.address.port}", "id", "secret")

    @AfterTest fun stop() = server.stop(0)

    private val HttpExchange.hasToken
        get() =
            requestHeaders.getFirst("CF-Access-Client-Id") == "id" &&
                requestHeaders.getFirst("CF-Access-Client-Secret") == "secret"

    private fun look() = runBlocking { WebOutsideCheck("http").check(access, HUB) }

    @Test
    fun `it works when only the token opens the way to this hub`() {
        answer = { if (hasToken) 200 to HUB else 302 to null }
        assertEquals(OutsideResult.Works, look())
    }

    @Test
    fun `a hub that answers without the token is open, on any path`() {
        answer = { 200 to HUB }
        assertEquals(OutsideResult.Open, look())
        answer = { if (hasToken || requestURI.path != "/hello") 401 to HUB else 302 to null }
        assertEquals(OutsideResult.Open, look())
    }

    @Test
    fun `an open hub does not get the token`() {
        var isSent = false
        answer = {
            isSent = isSent || hasToken
            200 to HUB
        }
        look()
        assertTrue(!isSent)
    }

    @Test
    fun `each trouble has its own result`() {
        val results =
            mapOf(
                302 to OutsideResult.TokenRefused,
                403 to OutsideResult.TokenRefused,
                502 to OutsideResult.TunnelDown,
                530 to OutsideResult.TunnelDown,
                200 to OutsideResult.NotThisHub,
            )
        for ((status, expected) in results) {
            answer = { status to null }
            assertEquals(expected, look())
        }
        answer = { 200 to "another hub" }
        assertEquals(OutsideResult.NotThisHub, look())
        server.stop(0)
        assertEquals(OutsideResult.NoAnswer, look())
    }

    private companion object {
        const val HUB = "hub-1"
    }
}
