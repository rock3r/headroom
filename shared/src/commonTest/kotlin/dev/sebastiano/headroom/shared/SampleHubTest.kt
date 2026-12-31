package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.hub.client.HubAnswer
import dev.sebastiano.headroom.hub.client.HubConnector
import dev.sebastiano.headroom.hub.client.HubFailure
import dev.sebastiano.headroom.hub.client.HubHealth
import dev.sebastiano.headroom.hub.client.HubState
import dev.sebastiano.headroom.hub.protocol.HubAddress
import dev.sebastiano.headroom.hub.protocol.OutsideAccess
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class SampleHubTest {
    @Test
    fun `each moment leads to its own state`() = runTest {
        for (moment in HubMoment.all) {
            val controller = sampleHub(moment, backgroundScope).controller
            advanceTimeBy(2.seconds)
            runCurrent()
            val state = controller.state.value
            if (moment.failure != null) {
                assertEquals((state as HubState.Failed).copy(reason = moment.failure), state)
            } else {
                assertEquals(moment.health, (state as HubState.Connected).health)
                assertEquals(false, state.isChecking)
            }
        }
    }

    @Test
    fun `a moment has a name that can be typed`() {
        assertEquals(HubFailure.LinkExpired, HubMoment.named("pairing-link-expired")?.failure)
        assertEquals(HubHealth.HubTooOld, HubMoment.named("connected-hub-too-old")?.health)
        assertNull(HubMoment.named("connected-unknown"))
        assertEquals(hubMomentNames.distinct(), hubMomentNames)
        assertTrue(hubMomentNames.all { Regex("[a-z-]+").matches(it) })
    }

    @Test
    fun `a critique reaches only a hub on this computer`() = runTest {
        class Asked : Exception()
        val connector =
            LocalOnlyConnector(
                object : HubConnector {
                    override fun connect(address: HubAddress, fingerprint: String) = throw Asked()

                    override fun connect(outside: OutsideAccess, hubId: String) = throw Asked()
                },
            )
        val far = connector.connect(HubAddress("192.168.1.5", 8750), "")
        assertEquals(HubAnswer.Unreachable, far.hello())
        val outside = connector.connect(OutsideAccess("hub.example.com", "id", "secret"), "hub")
        assertEquals(HubAnswer.Unreachable, outside.hello())
        listOf("localhost", "127.0.0.1", "::1").forEach {
            assertFailsWith<Asked> { connector.connect(HubAddress(it, 8750), "") }
        }
    }
}
