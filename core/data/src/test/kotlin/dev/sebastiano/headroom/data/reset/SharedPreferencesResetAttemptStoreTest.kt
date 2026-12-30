package dev.sebastiano.headroom.data.reset

import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import dev.sebastiano.headroom.model.ResetAttempt
import dev.sebastiano.headroom.model.ResetAttemptState
import dev.sebastiano.headroom.model.ResetTarget
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SharedPreferencesResetAttemptStoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val at = Instant.parse("2026-09-27T12:32:00Z")

    private fun attempt(key: String) =
        ResetAttempt("acc-1", "codex", key, at, ResetTarget("credit-a", at + 5.days, 2))

    @Test
    fun `keeps the attempts across instances`() {
        val attempts =
            listOf(attempt("key-1"), attempt("key-2").copy(state = ResetAttemptState.Used))

        assertTrue(SharedPreferencesResetAttemptStore(context).save(attempts))

        assertEquals(attempts, SharedPreferencesResetAttemptStore(context).load())
    }

    @Test
    fun `reads what Headroom 1_6 saved`() {
        val old = """[{"accountId":"a","poolId":"p","key":"k","atEpochMs":0}]"""
        context.getSharedPreferences("reset_attempts", Context.MODE_PRIVATE).edit(commit = true) {
            putString("attempts", old)
        }

        val epoch = Instant.fromEpochMilliseconds(0)
        assertEquals(
            listOf(ResetAttempt("a", "p", "k", epoch, target = null)),
            SharedPreferencesResetAttemptStore(context).load(),
        )
    }

    @Test
    fun `an unreadable file reads as no attempts`() {
        context
            .getSharedPreferences(SharedPreferencesResetAttemptStore.FILE, Context.MODE_PRIVATE)
            .edit(commit = true) { putString(SharedPreferencesResetAttemptStore.KEY, "not json") }

        assertTrue(SharedPreferencesResetAttemptStore(context).load().isEmpty())
    }

    @Test
    fun `damaged attempts are not the same as none`() {
        val prefs = context.getSharedPreferences("damaged", Context.MODE_PRIVATE)
        val store = SharedPreferencesResetAttemptStore(context, prefs)
        store.checkReadable()
        store.save(listOf(attempt("key-1")))
        store.checkReadable()
        prefs.edit(commit = true) { putString(SharedPreferencesResetAttemptStore.KEY, "not json") }
        assertFailsWith<IOException> { store.checkReadable() }
    }
}
