package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.HubJson
import dev.sebastiano.headroom.hub.protocol.HubLivePaths
import dev.sebastiano.headroom.hub.protocol.LiveAccount
import dev.sebastiano.headroom.hub.protocol.LiveCapability
import dev.sebastiano.headroom.hub.protocol.LiveSettings
import dev.sebastiano.headroom.hub.protocol.LiveState
import java.time.InstantSource
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.takeWhile

/** The accounts and settings at one moment. */
private class Moment(
    val number: Long,
    val accounts: List<HubAccount>,
    val settings: LiveSettings,
    val lastNotice: Long,
)

/** Gives each paired device the state of the hub, and each change of it. */
internal class LiveFeed(
    accounts: Flow<List<HubAccount>>,
    settings: StateFlow<LiveSettings>,
    lastNotice: Flow<Long>,
    private val devices: KnownDevices,
    firstNumber: Long,
    context: CoroutineContext = Dispatchers.Default,
) : AutoCloseable {
    private val work = CoroutineScope(context + SupervisorJob())

    private val moments: StateFlow<Moment?> =
        combine(accounts, settings, lastNotice, ::Triple)
            .distinctUntilChanged()
            .runningFold(null as Moment?) { last, (all, set, notice) ->
                Moment(last?.number?.plus(1) ?: firstNumber, all, set, notice)
            }
            .stateIn(work, SharingStarted.Eagerly, null)

    /** What the stream of this device sends. It ends when the hub forgets the device. */
    fun events(deviceId: String): Flow<String> {
        val states =
            combine(moments.filterNotNull(), devices.isReadOnly(deviceId)) { moment, readOnly ->
                    readOnly?.let { moment.toState(readOnly = it) }
                }
                .distinctUntilChanged()
                .conflate()
        return eventText(states)
    }

    /** Close this before the database. The server ends the streams when it stops. */
    override fun close() {
        work.cancel()
    }

    private fun Moment.toState(readOnly: Boolean) =
        LiveState(
            number = number,
            accounts =
                accounts.map { account ->
                    val message = account.toMessage(account.capabilities)
                    if (readOnly) message.withoutActions() else message
                },
            settings = settings,
            can = if (readOnly) emptySet() else hubCapabilities,
            lastNotice = lastNotice,
        )

    private fun LiveAccount.withoutActions(): LiveAccount =
        copy(
            can = emptySet(),
            attempts = attempts.map { it.copy(can = emptySet()) },
            // It has no accounts that it could give to the hub.
            mark = null,
        )

    companion object {
        private val HubAccount.capabilities: Set<String>
            get() = buildSet {
                addAll(accountCapabilities)
                if (!canUseResets) remove(LiveCapability.USE_RESET)
                val canAsk = state.snapshot?.resets?.canAskForMore == true
                if (!canUseResets || !canAsk) remove(LiveCapability.ASK_FOR_RESET)
                if (!canCheckResets) remove(LiveCapability.CONFIRM_RESETS)
                LinkedService.of(state.account.provider)?.let { add(it.capability) }
            }

        val accountCapabilities: Set<String> =
            setOf(
                LiveCapability.REFRESH,
                LiveCapability.RENAME,
                LiveCapability.REMOVE,
                LiveCapability.SIGN_IN_AGAIN,
                LiveCapability.USE_RESET,
                LiveCapability.ASK_FOR_RESET,
                LiveCapability.CONFIRM_RESETS,
            )
        val hubCapabilities: Set<String> =
            setOf(
                LiveCapability.REFRESH,
                LiveCapability.SORT_ACCOUNTS,
                LiveCapability.CHANGE_SETTINGS,
                LiveCapability.ADD_ACCOUNT,
                LiveCapability.MOVE_ACCOUNTS,
            )
    }
}

/** Server-sent events with these [states], and signs of life between them. Null is the end. */
internal fun eventText(states: Flow<LiveState?>): Flow<String> {
    val signs = flow {
        while (true) {
            delay(HubLivePaths.SECONDS_BETWEEN_SIGNS.seconds)
            emit(": \n\n")
        }
    }
    val events = states.map { state -> state?.let { "data: ${HubJson.encodeToString(it)}\n\n" } }
    return merge(events, signs).takeWhile { it != null }.filterNotNull()
}

/**
 * The number for the first state after a start. It is higher than every number before, because the
 * hub saves it, and one start does not make [NUMBERS_PER_START] states in a second. The clock makes
 * it higher also after somebody has put back an old copy of the database.
 */
internal suspend fun firstStateNumber(dao: HubDao, clock: InstantSource): Long {
    val last = dao.value(START)?.toLongOrNull() ?: 0
    val start = maxOf(last + 1, clock.instant().epochSecond)
    dao.upsertValues(listOf(HubValueEntity(START, start.toString())))
    return start * NUMBERS_PER_START
}

private const val START = "stateStart"
internal const val NUMBERS_PER_START = 1_000_000L
