package dev.sebastiano.headroom.hub.client

import dev.sebastiano.headroom.hub.protocol.NumberAnswer
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** How the time between the link and the connection ends. */
internal enum class NumberEnd {
    Right,
    Wrong,
    Refused,
}

/** Sends the numbers that the user types to the hub, which knows the right one. */
internal class NumberExchange {
    /** What the user typed and the hub has not seen yet. */
    private val typed = MutableStateFlow<String?>(null)

    fun type(number: String) {
        typed.value = number.mapNotNull { it.digitToIntOrNull() }.joinToString("")
    }

    /**
     * Returns when the hub has accepted or forgotten this app. Until then, [onProblem] says after
     * each number why it was not enough.
     */
    suspend fun run(
        hub: HubConnection,
        token: String,
        onProblem: (NumberProblem) -> Unit,
    ): NumberEnd {
        var end: NumberEnd? = null
        while (end == null) {
            withTimeoutOrNull(pause) { typed.filterNotNull().first() }
            // Not the result of the wait: the user can also type at the moment when it ends.
            val number = typed.value
            typed.value = null
            end = if (number == null) ask(hub, token) else send(hub, token, number, onProblem)
        }
        return end
    }

    /** Notices when the user refuses this app in the dashboard. */
    private suspend fun ask(hub: HubConnection, token: String): NumberEnd? {
        val answer = hub.device(token)
        return when {
            answer == HubAnswer.UnknownDevice -> NumberEnd.Refused
            // The hub took the number, but its answer got lost.
            answer is HubAnswer.Ok && answer.value.paired -> NumberEnd.Right
            // Anything else can pass, such as a Wi-Fi that is away for a moment.
            else -> null
        }
    }

    private suspend fun send(
        hub: HubConnection,
        token: String,
        number: String,
        onProblem: (NumberProblem) -> Unit,
    ): NumberEnd? =
        when (val answer = hub.confirm(token, number)) {
            HubAnswer.UnknownDevice -> NumberEnd.Refused
            is HubAnswer.Ok ->
                answer.value.end().also { if (it == null) onProblem(answer.value.problem()) }
            else -> {
                onProblem(NumberProblem.NoAnswer)
                null
            }
        }

    private fun NumberAnswer.end(): NumberEnd? =
        if (correct) NumberEnd.Right else if (triesLeft <= 0) NumberEnd.Wrong else null

    private fun NumberAnswer.problem(): NumberProblem =
        if (triesLeft == 1) NumberProblem.WrongWithOneTryLeft else NumberProblem.Wrong

    private companion object {
        val pause = 2.seconds
    }
}
