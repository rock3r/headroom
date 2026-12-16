package dev.sebastiano.headroom.ui

import androidx.lifecycle.SavedStateHandle
import dev.sebastiano.headroom.MainDispatcherRule
import dev.sebastiano.headroom.appdata.DemoResetHistory
import dev.sebastiano.headroom.appdata.InMemoryAlertPreferences
import dev.sebastiano.headroom.designsystem.PaceChipState
import dev.sebastiano.headroom.model.DemoData
import dev.sebastiano.headroom.model.FakeQuotaRepository
import dev.sebastiano.headroom.model.InMemorySettingsRepository
import dev.sebastiano.headroom.model.OverviewSort
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.QuotaDisplay
import dev.sebastiano.headroom.model.ResetBurst
import dev.sebastiano.headroom.model.WindowKind
import dev.sebastiano.headroom.ui.home.HomeViewModel
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val now = Instant.parse("2026-09-27T12:32:00Z")
    private val repository = FakeQuotaRepository({ now })
    // Created lazily, after the rule has installed the test Main dispatcher.
    private val viewModel by lazy {
        HomeViewModel(
            repository = repository,
            alertPreferences = InMemoryAlertPreferences(),
            clock = { now },
            isDemo = MutableStateFlow(true),
            accountsLoaded = MutableStateFlow(true),
            resetHistory = DemoResetHistory,
            tickInterval = null,
            savedStateHandle = SavedStateHandle(),
        )
    }

    @Test
    fun `the used or left setting reaches the overview and the detail`() =
        runTest(main.dispatcher) {
            val display = MutableStateFlow(QuotaDisplay.Used)
            val withDisplay =
                HomeViewModel(
                    repository = repository,
                    alertPreferences = InMemoryAlertPreferences(),
                    clock = { now },
                    isDemo = MutableStateFlow(true),
                    accountsLoaded = MutableStateFlow(true),
                    resetHistory = DemoResetHistory,
                    tickInterval = null,
                    savedStateHandle = SavedStateHandle(),
                    quotaDisplay = display,
                )
            backgroundScope.launch { withDisplay.state.collect {} }
            backgroundScope.launch { withDisplay.detail.collect {} }
            runCurrent()
            assertEquals(QuotaDisplay.Used, withDisplay.state.value.display)

            display.value = QuotaDisplay.Left
            runCurrent()

            assertEquals(QuotaDisplay.Left, withDisplay.state.value.display)
            assertEquals(QuotaDisplay.Left, withDisplay.detail.value?.display)
        }

    @Test
    fun `changing the sort reorders the overview's accounts and stores the choice`() =
        runTest(main.dispatcher) {
            val settings = InMemorySettingsRepository()
            val sorted = sortingViewModel(settings)
            backgroundScope.launch { sorted.state.collect {} }
            runCurrent()
            assertEquals(OverviewSort.YourOrder, sorted.state.value.overviewSort)

            sorted.setOverviewSort(OverviewSort.MostUsedFirst)
            runCurrent()

            val state = sorted.state.value
            assertEquals(OverviewSort.MostUsedFirst, state.overviewSort)
            assertEquals(OverviewSort.MostUsedFirst, settings.settings.value.overviewSort)
            assertEquals(
                listOf("demo-grok", "demo-claude", "demo-copilot", "demo-codex"),
                state.accounts.map { it.id },
            )
            // The resets history and the settings keep the repository's order.
            assertEquals(
                listOf("demo-claude", "demo-codex", "demo-grok", "demo-copilot"),
                state.accountsInYourOrder.map { it.id },
            )
        }

    @Test
    fun `a stored sort applies once it is read, and the state says when that is`() =
        runTest(main.dispatcher) {
            val settings =
                InMemorySettingsRepository(
                    dev.sebastiano.headroom.model.AppSettings(
                        overviewSort = OverviewSort.LatestResetFirst,
                    ),
                )
            val sorted = sortingViewModel(settings)
            assertFalse(sorted.state.value.sortLoaded)

            backgroundScope.launch { sorted.state.collect {} }
            runCurrent()

            assertTrue(sorted.state.value.sortLoaded)
            assertEquals(
                listOf("demo-codex", "demo-copilot", "demo-claude", "demo-grok"),
                sorted.state.value.accounts.map { it.id },
            )
        }

    @Test
    fun `sorting keeps the detail on the account it shows`() =
        runTest(main.dispatcher) {
            val sorted = sortingViewModel(InMemorySettingsRepository())
            backgroundScope.launch { sorted.state.collect {} }
            backgroundScope.launch { sorted.detail.collect {} }
            runCurrent()
            assertEquals("demo-claude", sorted.detail.value?.account?.id)

            sorted.setOverviewSort(OverviewSort.MostUsedFirst)
            runCurrent()

            assertEquals("demo-grok", sorted.state.value.accounts.first().id)
            assertEquals("demo-claude", sorted.detail.value?.account?.id)
        }

    @Test
    fun `the demo accounts are listed in order`() =
        runTest(main.dispatcher) {
            observe()
            val state = viewModel.state.value
            assertTrue(state.isDemo)
            assertEquals(
                listOf(Provider.Claude, Provider.Codex, Provider.Grok, Provider.Copilot),
                state.accounts.map { it.provider },
            )
            assertEquals(now, state.lastSyncedAt)
        }

    @Test
    fun `each account says how it compares with even pace`() =
        runTest(main.dispatcher) {
            observe()
            assertEquals(
                listOf(
                    PaceChipState.Over(11),
                    PaceChipState.Under(7),
                    PaceChipState.OnPace,
                    PaceChipState.Under(30),
                ),
                viewModel.state.value.accounts.map { it.pace },
            )
        }

    @Test
    fun `accounts over pace or nearly full need attention`() =
        runTest(main.dispatcher) {
            observe()
            val attention = viewModel.state.value.accounts.map { it.provider to it.needsAttention }
            assertEquals(
                listOf(
                    Provider.Claude to true,
                    Provider.Codex to false,
                    Provider.Grok to true,
                    Provider.Copilot to false,
                ),
                attention,
            )
        }

    @Test
    fun `the card leads with the weekly window and shows the session one`() =
        runTest(main.dispatcher) {
            observe()
            val claude = viewModel.state.value.accounts.first()
            assertEquals(71.0, claude.primary?.usedPercent)
            assertEquals(WindowKind.Weekly, claude.primary?.kind)
            assertEquals(38.0, claude.session?.usedPercent)
            assertEquals("Max 20x", claude.plan)
        }

    @Test
    fun `the next reset is the soonest weekly one`() =
        runTest(main.dispatcher) {
            observe()
            val next = assertNotNull(viewModel.state.value.nextReset)
            assertEquals(Provider.Grok, next.provider)
            assertEquals(now.plus(928.minutes), next.resetsAt)
            assertTrue(next.alertEnabled)
        }

    @Test
    fun `switching an alert off is reflected in the state`() =
        runTest(main.dispatcher) {
            observe()
            viewModel.setAlert("demo-claude", "seven_day", enabled = false)
            runCurrent()
            val windows = viewModel.state.value.accounts.first().windows.associateBy { it.id }
            assertFalse(windows.getValue("seven_day").alertEnabled)
            assertTrue(windows.getValue("seven_day_opus").alertEnabled)
            assertFalse(windows.getValue("five_hour").canAlert)
        }

    @Test
    fun `refreshing shows progress and then the new numbers`() =
        runTest(main.dispatcher) {
            val seen = mutableListOf<Boolean>()
            backgroundScope.launch { viewModel.state.collect { seen += it.isRefreshing } }
            runCurrent()
            viewModel.refresh()
            runCurrent()
            val state = viewModel.state.value
            assertEquals(listOf(false, true, false), seen.distinctConsecutive())
            assertEquals(72.0, state.accounts.first().primary?.usedPercent)
        }

    @Test
    fun `the detail follows the selection and projects the limit`() =
        runTest(main.dispatcher) {
            observe()
            val first = assertNotNull(viewModel.detail.value)
            assertEquals("demo-claude", first.account.id)
            val chart = assertNotNull(first.chart)
            assertTrue(chart.points.isNotEmpty())
            assertEquals(
                now.plus(2488.minutes).epochSeconds / 60,
                chart.projectedLimitAt!!.epochSeconds / 60,
            )

            viewModel.select("demo-codex")
            runCurrent()
            val codex = assertNotNull(viewModel.detail.value)
            assertEquals("demo-codex", codex.account.id)
            assertEquals(null, codex.chart?.projectedLimitAt)
            assertEquals(84, codex.chart?.projectedEndPercent?.roundToInt())
        }

    @Test
    fun `the chart overlays all long windows by default and toggles them while keeping at least one on`() =
        runTest(main.dispatcher) {
            observe()
            val claude = assertNotNull(viewModel.detail.value)
            val history = assertNotNull(claude.history)
            assertEquals(listOf("seven_day", "seven_day_opus"), history.windows.map { it.id })
            assertEquals(setOf("seven_day", "seven_day_opus"), history.selectedWindowIds)
            assertEquals("seven_day", history.primaryShownWindow?.id)

            // Toggling the primary window off leaves only the scoped window on.
            viewModel.toggleChartWindow("seven_day")
            runCurrent()
            val opusOnly = assertNotNull(viewModel.detail.value)
            assertEquals(setOf("seven_day_opus"), opusOnly.history?.selectedWindowIds)
            assertEquals(
                claude.account.windows.first { it.id == "seven_day_opus" }.usedPercent,
                opusOnly.chart?.usedPercent,
            )

            // Toggling the last remaining window off is ignored so at least one stays on.
            viewModel.toggleChartWindow("seven_day_opus")
            runCurrent()
            assertEquals(
                setOf("seven_day_opus"),
                viewModel.detail.value?.history?.selectedWindowIds,
            )

            // Toggling the primary window again turns it back on.
            viewModel.toggleChartWindow("seven_day")
            runCurrent()
            assertEquals(
                setOf("seven_day", "seven_day_opus"),
                viewModel.detail.value?.history?.selectedWindowIds,
            )

            // Another account starts with its own primary window selected.
            viewModel.select("demo-codex")
            runCurrent()
            val codex = assertNotNull(viewModel.detail.value)
            assertEquals(setOf(codex.account.primary!!.id), codex.history?.selectedWindowIds)
        }

    @Test
    fun `the usage at past resets comes with each account`() =
        runTest(main.dispatcher) {
            observe()
            assertEquals(
                listOf(82.0, 95.0, 100.0, 88.0, 100.0),
                viewModel.state.value.accounts.first().pastResets,
            )
        }

    @Test
    fun `the usage at past resets comes with each window`() =
        runTest(main.dispatcher) {
            observe()
            val claude = viewModel.state.value.accounts.first()
            assertEquals(
                listOf(82.0, 95.0, 100.0, 88.0, 100.0),
                claude.windows.first { it.id == "seven_day" }.pastResets,
            )
            assertEquals(
                emptyList(),
                claude.windows.first { it.id == "seven_day_opus" }.pastResets,
            )
        }

    @Test
    fun `the selection survives the view model being recreated`() =
        runTest(main.dispatcher) {
            val saved = SavedStateHandle()
            val first = viewModel(saved)
            first.select("demo-codex")

            val restored = viewModel(saved)
            backgroundScope.launch { restored.detail.collect {} }
            runCurrent()
            assertEquals("demo-codex", restored.detail.value?.account?.id)
        }

    @Test
    fun `a weekly reset while the app is open shows the account as just reset`() =
        runTest(main.dispatcher) {
            observe()
            repository.set(
                repository.accounts.value.map { state ->
                    if (state.account.id != "demo-grok") return@map state
                    val snapshot = requireNotNull(state.snapshot)
                    state.copy(
                        snapshot =
                            snapshot.copy(
                                windows =
                                    snapshot.windows.map {
                                        it.copy(
                                            usedPercent = 1.0,
                                            resetsAt = it.resetsAt?.plus(7.days),
                                        )
                                    },
                            ),
                    )
                },
            )
            runCurrent()
            val grok = viewModel.state.value.accounts.first { it.id == "demo-grok" }
            assertTrue(grok.justReset)
            assertEquals(PaceChipState.JustReset, grok.pace)
            assertFalse(viewModel.state.value.accounts.first().justReset)
        }

    @Test
    fun `a weekly reset while the app is open asks for one confetti burst, until it is shown`() =
        runTest(main.dispatcher) {
            observe()
            assertEquals(emptyList(), viewModel.state.value.resetBursts)

            repository.set(repository.accounts.value.withGrokReset())
            runCurrent()
            assertEquals(
                listOf(ResetBurst("demo-grok", fromNextReset = true, windowId = "weekly")),
                viewModel.state.value.resetBursts,
            )

            viewModel.onResetBurstShown("demo-grok")
            runCurrent()
            assertEquals(emptyList(), viewModel.state.value.resetBursts)
            assertTrue(viewModel.state.value.accounts.first { it.id == "demo-grok" }.justReset)
        }

    @Test
    fun `a reset found on a cold start, from data stored before the app opened, has no confetti`() =
        runTest(main.dispatcher) {
            val stored = FakeQuotaRepository({ now }, DemoData.accounts(now - 3_600.seconds))
            val coldStart =
                HomeViewModel(
                    repository = stored,
                    alertPreferences = InMemoryAlertPreferences(),
                    clock = { now },
                    isDemo = MutableStateFlow(false),
                    accountsLoaded = MutableStateFlow(true),
                    resetHistory = DemoResetHistory,
                    tickInterval = null,
                    savedStateHandle = SavedStateHandle(),
                )
            backgroundScope.launch { coldStart.state.collect {} }
            runCurrent()

            stored.set(DemoData.accounts(now).withGrokReset())
            runCurrent()

            assertTrue(coldStart.state.value.accounts.first { it.id == "demo-grok" }.justReset)
            assertEquals(emptyList(), coldStart.state.value.resetBursts)
        }

    @Test
    fun `the first state agrees with the repository on demo mode and loading`() =
        runTest(main.dispatcher) {
            val loading =
                HomeViewModel(
                    repository = repository,
                    alertPreferences = InMemoryAlertPreferences(),
                    clock = { now },
                    isDemo = MutableStateFlow(true),
                    accountsLoaded = MutableStateFlow(false),
                    resetHistory = DemoResetHistory,
                    tickInterval = null,
                    savedStateHandle = SavedStateHandle(),
                )
            val first = loading.state.value
            assertTrue(first.isDemo)
            assertFalse(first.accountsLoaded)
        }

    private fun viewModel(saved: SavedStateHandle) =
        HomeViewModel(
            repository = repository,
            alertPreferences = InMemoryAlertPreferences(),
            clock = { now },
            isDemo = MutableStateFlow(true),
            accountsLoaded = MutableStateFlow(true),
            resetHistory = DemoResetHistory,
            tickInterval = null,
            savedStateHandle = saved,
        )

    private fun sortingViewModel(settings: InMemorySettingsRepository) =
        HomeViewModel(
            repository = repository,
            alertPreferences = InMemoryAlertPreferences(),
            clock = { now },
            isDemo = MutableStateFlow(true),
            accountsLoaded = MutableStateFlow(true),
            resetHistory = DemoResetHistory,
            tickInterval = null,
            savedStateHandle = SavedStateHandle(),
            overviewSort = settings.settings.map { it.overviewSort },
            saveOverviewSort = settings::setOverviewSort,
        )

    private fun <T> List<T>.distinctConsecutive() = filterIndexed { index, value ->
        index == 0 || this[index - 1] != value
    }

    private fun TestScope.observe() {
        backgroundScope.launch { viewModel.state.collect {} }
        backgroundScope.launch { viewModel.detail.collect {} }
        runCurrent()
    }
}
