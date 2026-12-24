package dev.sebastiano.headroom.model

import kotlin.test.Test
import kotlin.test.assertEquals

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
}
