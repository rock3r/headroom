package dev.sebastiano.headroom.data.reset

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import dev.sebastiano.headroom.data.prefs.ResetAttemptsCodec
import dev.sebastiano.headroom.model.ResetAttempt
import dev.sebastiano.headroom.model.ResetAttemptStore
import java.io.IOException

/**
 * Keeps the reset attempts in private shared preferences, so Headroom still knows which reset may
 * be used after the app was stopped. It holds ids and times: no token.
 */
public class SharedPreferencesResetAttemptStore(
    context: Context,
    private val prefs: SharedPreferences = context.getSharedPreferences(FILE, Context.MODE_PRIVATE),
) : ResetAttemptStore {
    override fun load(): List<ResetAttempt> =
        prefs.getString(KEY, null)?.let(ResetAttemptsCodec::decode).orEmpty()

    /** @throws IOException when there are attempts, and they cannot be read. */
    public fun checkReadable() {
        val text = prefs.getString(KEY, null) ?: return
        if (!ResetAttemptsCodec.canDecode(text)) throw IOException("The attempts are damaged")
    }

    // Written at once: the attempt must be on disk before the reset is sent. The KTX edit() does
    // not
    // say whether that worked, so it cannot be used here.
    @SuppressLint("UseKtx")
    override fun save(attempts: List<ResetAttempt>): Boolean =
        prefs.edit().putString(KEY, ResetAttemptsCodec.encode(attempts)).commit()

    public companion object {
        public const val FILE: String = "reset_attempts"
        public const val KEY: String = "attempts"
    }
}
