package dev.sebastiano.headroom

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.sebastiano.headroom.appdata.DemoAwareResetEvents
import dev.sebastiano.headroom.appdata.DemoAwareResetHistory
import dev.sebastiano.headroom.appdata.DemoAwareUsageHistory
import dev.sebastiano.headroom.appdata.DemoModeQuotaRepository
import dev.sebastiano.headroom.appdata.DemoResetEvents
import dev.sebastiano.headroom.appdata.DemoResetHistory
import dev.sebastiano.headroom.appdata.DemoUsageHistory
import dev.sebastiano.headroom.appdata.HistoryResetHistory
import dev.sebastiano.headroom.appdata.InMemoryAlertPreferences
import dev.sebastiano.headroom.appdata.RealOrDemoResetProvider
import dev.sebastiano.headroom.appdata.RepositoryUsageHistory
import dev.sebastiano.headroom.appdata.ResetCenter
import dev.sebastiano.headroom.appdata.ResetHistory
import dev.sebastiano.headroom.appdata.UsageHistory
import dev.sebastiano.headroom.auth.TokenSet
import dev.sebastiano.headroom.data.DataGraph
import dev.sebastiano.headroom.data.reset.AndroidResetLog
import dev.sebastiano.headroom.hub.accounts.AuthRemoteSignInSteps
import dev.sebastiano.headroom.hub.accounts.HubMoves
import dev.sebastiano.headroom.hub.accounts.HubTasks
import dev.sebastiano.headroom.hub.accounts.LinkedServiceOnHub
import dev.sebastiano.headroom.hub.accounts.tasks
import dev.sebastiano.headroom.hub.client.HubController
import dev.sebastiano.headroom.island.ResetIslandAccess
import dev.sebastiano.headroom.model.AlertPreferences
import dev.sebastiano.headroom.model.FakeQuotaRepository
import dev.sebastiano.headroom.model.InMemorySettingsRepository
import dev.sebastiano.headroom.model.NoResets
import dev.sebastiano.headroom.model.PromptDismissals
import dev.sebastiano.headroom.model.QuotaRepository
import dev.sebastiano.headroom.model.ResetEventLog
import dev.sebastiano.headroom.model.ResetProvider
import dev.sebastiano.headroom.model.SettingsRepository
import dev.sebastiano.headroom.prototype.PrototypeTools
import dev.sebastiano.headroom.prototype.prototypeTools
import dev.sebastiano.headroom.signin.AuthSignInSteps
import dev.sebastiano.headroom.signin.DeviceSession
import dev.sebastiano.headroom.signin.FakeSignInController
import dev.sebastiano.headroom.signin.LinkedSignIn
import dev.sebastiano.headroom.signin.RealSignInController
import dev.sebastiano.headroom.signin.ServiceSignIn
import dev.sebastiano.headroom.signin.SignInController
import dev.sebastiano.headroom.signin.SignInError
import dev.sebastiano.headroom.tile.StatusBarTileAdder
import dev.sebastiano.headroom.tile.TileAdder
import dev.sebastiano.headroom.tile.TileSettings
import dev.sebastiano.headroom.ui.accounts.AccountsViewModel
import dev.sebastiano.headroom.ui.home.HomeViewModel
import dev.sebastiano.headroom.ui.settings.SettingsViewModel
import dev.sebastiano.headroom.ui.stats.StatsViewModel
import dev.sebastiano.headroom.widget.HeadroomWidgetProvider
import dev.sebastiano.headroom.widgets.AppWidgetManagerPinner
import dev.sebastiano.headroom.widgets.WidgetPinner
import dev.sebastiano.headroom.widgets.WidgetStyle
import java.time.ZoneId
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * The app's object graph, built once by [HeadroomApplication]. There is no DI framework: every
 * dependency is passed by constructor from here.
 *
 * The seams the other layers fill:
 * - [quotaRepository]: shows the real accounts, or demo data while there are none. [create] puts an
 *   empty repository where the data layer's Room-backed repository goes.
 * - [alertPreferences]: in memory for now; the data layer's DataStore implementation goes here.
 * - [signInController]: the auth layer's controller replaces [FakeSignInController].
 * - [widgetPinner]: the widget module supplies the `AppWidgetProvider` for each style.
 * - [resetHistory]: the data layer answers it from the Room history.
 * - [usageHistory]: the Room history of each window, or demo history in demo mode, for the stats.
 * - [resetEvents]: the resets used and expired, from Room, or demo events in demo mode.
 * - [settings]: the data layer's DataStore settings, or settings in memory without it.
 * - [resetIsland]: whether the reset island's accessibility service is ready, and a way to show it.
 * - [resetProvider]: reads and redeems usage limit resets. Prototype: fake data in debug builds,
 *   none in release builds, until the per-provider clients exist.
 * - [tileAdder]: asks the system to add the Quick Settings tile.
 */
class AppGraph(
    val quotaRepository: QuotaRepository,
    val isDemo: StateFlow<Boolean>,
    /** True once the stored accounts have been read, so an empty list really means none. */
    val accountsLoaded: StateFlow<Boolean>,
    val alertPreferences: AlertPreferences,
    val clock: () -> Instant,
    val zone: ZoneId,
    val signInController: SignInController,
    val widgetPinner: WidgetPinner,
    val resetHistory: ResetHistory,
    /** Stores the name the user gives an account. Does nothing without the data layer. */
    val renameAccount: suspend (accountId: String, name: String?) -> Unit = { _, _ -> },
    /** Signs an account out and forgets it. Does nothing without the data layer. */
    val removeAccount: suspend (accountId: String) -> Unit = {},
    /** Stores the order the user put the accounts in. Does nothing without the data layer. */
    val reorderAccounts: suspend (orderedIds: List<String>) -> Unit = {},
    /** How often countdowns re-read the clock. Null turns it off, for tests with a fixed clock. */
    val tickInterval: Duration? = 1.minutes,
    /** Used or left, how often to sync in the background, and how the overview sorts accounts. */
    val settings: SettingsRepository = InMemorySettingsRepository(),
    /** The version name the settings screen shows. */
    val appVersion: String = "",
    /** The usage history the Stats tab is computed from. */
    val usageHistory: UsageHistory = RepositoryUsageHistory(quotaRepository),
    /** Where the stats are computed: off the main thread, as they read weeks of history. */
    val statsDispatcher: CoroutineDispatcher = Dispatchers.Default,
    /** The reset island: its accessibility service's state, and the Try button. */
    val resetIsland: ResetIslandAccess = ResetIslandAccess.Unavailable,
    resetProvider: ResetProvider = NoResets,
    /** Where the resets are read in the background. */
    resetScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    val tileAdder: TileAdder = TileAdder.Unavailable,
    /** What the tile's subtitle shows, or null without a tile (tests). */
    val tileSettings: TileSettings? = null,
    /** Debug builds' prototype tools; null in release builds. */
    val prototypes: PrototypeTools? = null,
    /** The demo accounts, so debug tools can show a scenario such as an expired sign-in. */
    val demoAccounts: FakeQuotaRepository? = null,
    /** The ZCode sign-in that Z.AI resets need; null without the data layer. */
    val zCodeSignIn: LinkedSignIn? = null,
    /** The Cursor sign-in that Grok accounts' Cursor windows need; null without a data layer. */
    val cursorSignIn: LinkedSignIn? = null,
    /** The prompts the user dismissed, one per account. */
    val promptDismissals: PromptDismissals = PromptDismissals.None,
    /** The resets used and expired, for the Stats tab; redeems in Headroom are recorded here. */
    val resetEvents: ResetEventLog = ResetEventLog.None,
    /** Connects to the user's own hub; null without the data layer. */
    val hub: HubController? = null,
    /** Gives the accounts of this app to the hub; null without the data layer. */
    val hubMoves: HubMoves? = null,
    /** What the user's hub needs from the user; nothing without the data layer. */
    val hubTasks: Flow<HubTasks> = flowOf(HubTasks()),
    /** Tells the hub that the user has looked at the resets of these accounts. */
    val confirmResets: (accountIds: List<String>) -> Unit = {},
    /** Starts an update of the hub to its newest version. */
    val updateHub: () -> Unit = {},
    /** Whether the accounts are on the user's hub, for all their devices. */
    private val isOnHub: Flow<Boolean> = flowOf(false),
) {
    /** The resets of every account, read through the reset provider. */
    val resets: ResetCenter =
        ResetCenter(
            provider = resetProvider,
            accounts = quotaRepository.accounts,
            scope = resetScope,
            refreshUsage = { accountId -> quotaRepository.refresh(accountId) },
            clock = clock,
            recordRedeem = resetEvents::redeemed,
        )

    val homeViewModelFactory: ViewModelProvider.Factory = viewModelFactory {
        initializer {
            HomeViewModel(
                repository = quotaRepository,
                alertPreferences = alertPreferences,
                clock = clock,
                isDemo = isDemo,
                accountsLoaded = accountsLoaded,
                resetHistory = resetHistory,
                tickInterval = tickInterval,
                savedStateHandle = createSavedStateHandle(),
                quotaDisplay = settings.settings.map { it.quotaDisplay }.distinctUntilChanged(),
                overviewSort = settings.settings.map { it.overviewSort }.distinctUntilChanged(),
                saveOverviewSort = settings::setOverviewSort,
                usageHistory = usageHistory,
                keepLongHistory =
                    settings.settings.map { it.keepLongHistory }.distinctUntilChanged(),
                promptDismissals = promptDismissals,
            )
        }
    }

    val statsViewModelFactory: ViewModelProvider.Factory = viewModelFactory {
        initializer {
            StatsViewModel(
                repository = quotaRepository,
                history = usageHistory,
                isDemo = isDemo,
                clock = clock,
                zone = zone,
                computeDispatcher = statsDispatcher,
                resetEvents = resetEvents,
            )
        }
    }

    val settingsViewModelFactory: ViewModelProvider.Factory = viewModelFactory {
        initializer { SettingsViewModel(settings = settings, appVersion = appVersion) }
    }

    val accountsViewModelFactory: ViewModelProvider.Factory = viewModelFactory {
        initializer {
            AccountsViewModel(
                repository = quotaRepository,
                signInController = signInController,
                isDemo = isDemo,
                renameAccount = renameAccount,
                removeAccount = removeAccount,
                reorderAccounts = reorderAccounts,
                isOnHub = isOnHub,
            )
        }
    }

    companion object {
        /**
         * Builds the graph. With a [data] graph the app shows the signed-in accounts from the data
         * layer, and demo data only while there are none. Without one (instrumented tests,
         * previews) it runs on fakes.
         */
        /** The recorded reset history, or demo events while the demo accounts show. */
        private fun resetEvents(
            isDemo: StateFlow<Boolean>,
            data: DataGraph?,
            clock: () -> Instant,
        ): ResetEventLog =
            DemoAwareResetEvents(
                isDemo = isDemo,
                real = data?.resetEvents ?: ResetEventLog.None,
                demo = DemoResetEvents(clock),
            )

        fun create(
            context: Context,
            clock: () -> Instant = Clock.System::now,
            zone: ZoneId = ZoneId.systemDefault(),
            scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            demoLatency: Duration = DEMO_LATENCY_MILLIS.milliseconds,
            tickInterval: Duration? = 1.minutes,
            data: DataGraph? = null,
            resetIsland: ResetIslandAccess = ResetIslandAccess.Unavailable,
            tileSettings: TileSettings? = null,
        ): AppGraph {
            val realAccounts: QuotaRepository =
                data?.repository ?: FakeQuotaRepository(clock, initial = emptyList())
            val demoAccounts = FakeQuotaRepository(clock)
            val isOnHub = data?.hub?.accounts?.isOnFlow ?: flowOf(false)
            val repository =
                DemoModeQuotaRepository(
                    real = realAccounts,
                    demo = demoAccounts,
                    scope = scope,
                    simulatedLatency = demoLatency,
                    hasHub = { data?.hub?.accounts?.isOn == true },
                    hubChanges = isOnHub,
                )
            // The app's task is under the browser tab, so this start is allowed; MainActivity is
            // singleTask, so it clears the tab above it.
            val bringAppToFront = {
                context.startActivity(
                    Intent(context, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
            val steps = data?.let {
                AuthSignInSteps(it.authMethods, bringAppToFront = bringAppToFront)
            }
            val signInController =
                if (data == null || steps == null) {
                    FakeSignInController()
                } else {
                    val own =
                        RealSignInController(
                            steps,
                            scope,
                            completeAgain = { accountId, tokens ->
                                data.saveSignIn { reauthenticate(accountId, tokens) }
                            },
                        ) { tokens ->
                            data.saveSignIn { complete(tokens) }
                        }
                    data.hub.signIn(remoteSteps(data, bringAppToFront), own)
                }
            val settings = data?.settings ?: InMemorySettingsRepository()
            val (zCodeSignIn, cursorSignIn) = secondSignIns(data, steps, scope, bringAppToFront)
            return AppGraph(
                quotaRepository = repository,
                isDemo = repository.isDemo,
                accountsLoaded = repository.isLoaded,
                alertPreferences = data?.alertPreferences ?: InMemoryAlertPreferences(),
                clock = clock,
                zone = zone,
                signInController = signInController,
                widgetPinner = widgetPinner(context),
                resetHistory =
                    DemoAwareResetHistory(
                        isDemo = repository.isDemo,
                        real = HistoryResetHistory(realAccounts),
                        demo = DemoResetHistory,
                    ),
                tickInterval = tickInterval,
                renameAccount = { id, name -> data?.repository?.renameAccount(id, name) },
                removeAccount = { id -> data?.removeAccount(id) },
                reorderAccounts = { ids -> data?.repository?.reorderAccounts(ids) },
                settings = settings,
                appVersion = versionName(context),
                usageHistory =
                    DemoAwareUsageHistory(
                        isDemo = repository.isDemo,
                        real = RepositoryUsageHistory(realAccounts),
                        demo = DemoUsageHistory(DemoResetHistory, clock, zone, settings),
                    ),
                resetIsland = resetIsland,
                resetProvider =
                    RealOrDemoResetProvider(
                        isReal = { account ->
                            realAccounts.accounts.value.any { it.account.id == account.id }
                        },
                        real = data?.resetProvider ?: NoResets,
                        // Debug builds give the demo accounts fake resets; release builds, none.
                        demo =
                            prototypeTools?.resetProvider(clock(), demoAccounts::resetOnServer)
                                ?: NoResets,
                    ),
                resetScope = scope,
                tileAdder = StatusBarTileAdder(context.applicationContext),
                tileSettings = tileSettings,
                prototypes = prototypeTools,
                demoAccounts = demoAccounts,
                resetEvents = resetEvents(repository.isDemo, data, clock),
                zCodeSignIn = zCodeSignIn,
                cursorSignIn = cursorSignIn,
                promptDismissals = data?.promptDismissals ?: PromptDismissals.None,
                hub = data?.hub?.link?.controller,
                hubMoves = data?.accountMoves,
                hubTasks = data?.hub?.link?.live?.tasks ?: flowOf(HubTasks()),
                confirmResets = { ids -> data?.hub?.confirmResets(ids) },
                updateHub = { data?.hub?.link?.updating?.start() },
                isOnHub = isOnHub,
            )
        }

        /**
         * The second sign-ins of an account: ZCode, which a Z.AI account's resets need, and Cursor,
         * which a Grok account's Cursor windows need. Both are null when there is no data layer to
         * save them in, as in the demo.
         */
        private fun secondSignIns(
            data: DataGraph?,
            steps: AuthSignInSteps?,
            scope: CoroutineScope,
            bringAppToFront: () -> Unit,
        ): Pair<LinkedSignIn?, LinkedSignIn?> {
            if (data == null || steps == null) return null to null
            // Only a hub that lets nobody sign in here comes this far. Such a sign-in is of no use
            // to it.
            val refusal = { SignInError.OnHub.takeIf { data.hub.accounts.isOn } }
            val zCode =
                serviceSignIn(
                    "ZCode",
                    steps::startZCode,
                    { id, tokens -> data.saveSignIn { signInToZCode(id, tokens) } },
                    scope,
                    bringAppToFront,
                    refusal,
                )
            val cursor =
                serviceSignIn(
                    "Cursor",
                    steps::startCursor,
                    { id, tokens -> data.saveSignIn { signInToCursor(id, tokens) } },
                    scope,
                    bringAppToFront,
                    refusal,
                )
            val remote = remoteSteps(data, bringAppToFront)
            return data.hub.signInTo(LinkedServiceOnHub.ZCode, remote, zCode) to
                data.hub.signInTo(LinkedServiceOnHub.Cursor, remote, cursor)
        }

        /** What this device does for a sign-in that runs on the hub. */
        private fun remoteSteps(data: DataGraph, bringAppToFront: () -> Unit) =
            AuthRemoteSignInSteps(data.authMethods, toFront = bringAppToFront)

        /**
         * One of an account's second sign-ins: ZCode, which a Z.AI account's resets need, or
         * Cursor, which a Grok account's Cursor windows need. ZCode is null in the demo too.
         */
        private fun serviceSignIn(
            label: String,
            start: suspend () -> DeviceSession,
            save: suspend (accountId: String, tokens: TokenSet) -> Unit,
            scope: CoroutineScope,
            bringAppToFront: () -> Unit,
            refusal: () -> SignInError?,
        ): ServiceSignIn =
            ServiceSignIn(
                label = label,
                start = start,
                save = save,
                scope = scope,
                returnToApp = bringAppToFront,
                refusal = refusal,
                log = AndroidResetLog::debug,
            )

        private fun widgetPinner(context: Context): WidgetPinner =
            AppWidgetManagerPinner(context.applicationContext) { style ->
                ComponentName(context, HeadroomWidgetProvider.classFor(style.toWidgetStyle()))
            }

        private fun WidgetStyle.toWidgetStyle(): dev.sebastiano.headroom.widget.WidgetStyle =
            when (this) {
                WidgetStyle.Rings -> dev.sebastiano.headroom.widget.WidgetStyle.Rings
                WidgetStyle.Bars -> dev.sebastiano.headroom.widget.WidgetStyle.Bars
                WidgetStyle.Shape -> dev.sebastiano.headroom.widget.WidgetStyle.Shape
                WidgetStyle.Countdown -> dev.sebastiano.headroom.widget.WidgetStyle.Countdown
            }

        private fun versionName(context: Context): String =
            context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()

        private const val DEMO_LATENCY_MILLIS = 900L
    }
}
