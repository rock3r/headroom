package dev.sebastiano.headroom.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ResetScopeTest {
    private fun named(vararg ids: String) = ResetScope.ofWindows(*ids).namedWindowIds

    @Test
    fun `a reset of the whole week and its parts names them all at once`() {
        assertEquals(
            listOf("five_hour", ResetScope.WEEKLY_LIMITS),
            named(
                "seven_day",
                "seven_day_cowork",
                "five_hour",
                "weekly_scoped_fable",
                "seven_day_oauth_apps",
            ),
        )
    }

    @Test
    fun `other resets name each limit`() {
        assertEquals(listOf("five_hour", "seven_day"), named("seven_day", "five_hour"))
        assertEquals(listOf("weekly_scoped_fable"), named("weekly_scoped_fable"))
        assertEquals(
            listOf("seven_day_opus", "weekly_scoped_fable"),
            named("weekly_scoped_fable", "seven_day_opus"),
        )
        assertEquals(emptyList(), ResetScope.Unknown.namedWindowIds)
    }

    @Test
    fun `a reset is early while no limit it resets is used up`() {
        assertTrue(pool(ResetTiming.AnyTime).isEarly(listOf(92.0, 5.0)))
        assertFalse(pool(ResetTiming.AnyTime).isEarly(listOf(100.0, 5.0)))
    }

    @Test
    fun `a reset is not early when it cannot be used or only works at a limit`() {
        assertFalse(pool(ResetTiming.AtLimit).isEarly(listOf(40.0)))
        assertFalse(pool(timing = null).isEarly(listOf(40.0)))
        assertFalse(
            pool(ResetTiming.AnyTime).copy(status = ResetPoolStatus.Queued).isEarly(listOf(40.0)),
        )
    }

    private fun pool(timing: ResetTiming?) =
        ResetPool("p", "Weekly", 1, ResetScope.ofWindows("seven_day"), timing = timing)
}
