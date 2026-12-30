package dev.sebastiano.headroom

import android.app.Application
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.work.Configuration
import dev.sebastiano.headroom.data.DataGraph
import dev.sebastiano.headroom.data.DataGraphOwner
import dev.sebastiano.headroom.island.AndroidIslandEnvironment
import dev.sebastiano.headroom.island.AndroidIslandOverlay
import dev.sebastiano.headroom.island.AppResetIsland
import dev.sebastiano.headroom.island.ForegroundTracker
import dev.sebastiano.headroom.island.IslandHub
import dev.sebastiano.headroom.island.isIslandServiceEnabled
import dev.sebastiano.headroom.island.launchHeadroomIntent
import dev.sebastiano.headroom.island.openHeadroom
import dev.sebastiano.headroom.model.AccountState
import dev.sebastiano.headroom.model.DemoData
import dev.sebastiano.headroom.model.MotionPreference
import dev.sebastiano.headroom.model.QuotaDisplay
import dev.sebastiano.headroom.model.ThemePalette
import dev.sebastiano.headroom.tile.HeadroomTileService
import dev.sebastiano.headroom.tile.TileSettings
import dev.sebastiano.headroom.widget.HeadroomWidgetHost
import dev.sebastiano.headroom.widget.WidgetConfigStore
import dev.sebastiano.headroom.widget.WidgetUpdater
import dev.sebastiano.headroom.widgets.DataStoreWidgetConfigStore
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Owns the process-wide graphs: the data layer (Room, sync, reset alarms), the UI's [AppGraph],
 * WorkManager's worker factory and the widget host. Instrumented tests swap in a graph on fakes.
 */
open class HeadroomApplication :
    Application(), DataGraphOwner, HeadroomWidgetHost, Configuration.Provider {
    private val appScope = processScope()

    /** Tells when the user can see the app, so the reset island stays out of its way. */
    private val foreground = ForegroundTracker()

    /** True when the user turned motion off in Headroom's settings. The overlay island reads it. */
    @Volatile private var reduceMotion = false

    /**
     * The in-process signal between the reset checker and the island's windows: the accessibility
     * service, or, without it, the overlay window that Display over other apps allows. The settings
     * screen reads it too, to show whether the island is ready.
     */
    val islandHub: IslandHub by lazy {
        IslandHub(
            readEnabled = { isIslandServiceEnabled(this) },
            overlay =
                AndroidIslandOverlay(
                    context = this,
                    reduceMotion = { reduceMotion },
                    openApp = { openHeadroom(launchHeadroomIntent(this), ::startActivity) },
                ),
        )
    }

    override val dataGraph: DataGraph by lazy {
        DataGraph(
            this,
            appScope,
            isVisible = foreground.isVisible,
            resetIsland =
                AppResetIsland(
                    hub = islandHub,
                    isEnabled = { dataGraph.settings.settings.first().resetIsland },
                    environment = AndroidIslandEnvironment(this, foreground),
                    mainContext = Dispatchers.Main.immediate,
                ),
            onNewAccountIds = { widgetConfigs.replaceAccounts(it) },
        )
    }

    val graph: AppGraph by lazy { createGraph() }

    /** What the Quick Settings tile's subtitle shows. The tile service reads it. */
    val tileSettings: TileSettings by lazy { TileSettings(this) }

    /** False in instrumented tests, which run on fakes and must not start background work. */
    protected open val usesDataLayer: Boolean = true

    protected open fun createGraph(): AppGraph =
        AppGraph.create(
            this,
            scope = appScope,
            data = dataGraph,
            resetIsland = islandHub,
            tileSettings = tileSettings,
        )

    override val widgetConfigStore: WidgetConfigStore
        get() = widgetConfigs

    private val widgetConfigs by lazy {
        DataStoreWidgetConfigStore(
            PreferenceDataStoreFactory.create(scope = appScope) {
                preferencesDataStoreFile(WIDGETS_STORE)
            },
        )
    }

    private val widgetUpdater by lazy { WidgetUpdater(widgetConfigStore) }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(dataGraph.workerFactory).build()

    @OptIn(FlowPreview::class)
    override fun onCreate() {
        super.onCreate()
        if (!usesDataLayer) return
        registerActivityLifecycleCallbacks(foreground)
        dataGraph.start()
        appScope.launch {
            dataGraph.settings.settings
                .map { it.motion == MotionPreference.Reduced }
                .distinctUntilChanged()
                .collect { reduceMotion = it }
        }
        // Widgets redraw whenever the stored data, the used or left setting or the colour palette
        // changes; they never fetch on their own.
        appScope.launch {
            combine(dataGraph.repository.accounts, widgetLook()) { accounts, look ->
                    accounts to look
                }
                .debounce(WIDGET_UPDATE_DEBOUNCE_MS)
                .collect { (accounts, look) -> updateWidgets(accounts, look) }
        }
        // The tile only redraws when asked: ask whenever what its subtitle shows may change.
        appScope.launch {
            combine(graph.quotaRepository.accounts, tileSettings.subtitle, widgetLook()) { _, _, _
                    ->
                    Unit
                }
                .debounce(WIDGET_UPDATE_DEBOUNCE_MS)
                .collect { HeadroomTileService.requestUpdate(this@HeadroomApplication) }
        }
    }

    override fun onWidgetRefreshRequested(appWidgetIds: IntArray) {
        if (!usesDataLayer) return
        appScope.launch {
            dataGraph.repository.refresh()
            updateWidgets(dataGraph.repository.current(), widgetLook().first())
        }
    }

    override fun onWidgetUpdateRequested(appWidgetIds: IntArray) {
        if (!usesDataLayer) return
        appScope.launch { updateWidgets(dataGraph.repository.current(), widgetLook().first()) }
    }

    internal suspend fun onRestoreFinished() {
        if (!usesDataLayer) return
        dataGraph.onRestoreFinished()
        updateWidgets(dataGraph.repository.current(), widgetLook().first())
    }

    internal suspend fun reconcileRestoreCredentials() {
        if (!usesDataLayer) return
        dataGraph.reconcileRestoreCredentials()
    }

    /** The settings the widgets show: used or left, and the colour palette. */
    private fun widgetLook() =
        dataGraph.settings.settings
            .map { WidgetLook(it.quotaDisplay, it.palette) }
            .distinctUntilChanged()

    /**
     * Draws every placed widget from the demo accounts. Only the debug build's
     * `DemoWidgetsReceiver` calls it, to check widgets on a device without signing in.
     */
    internal fun drawWidgetsWithDemoData() {
        appScope.launch {
            val now = Clock.System.now()
            widgetUpdater.updateAll(this@HeadroomApplication, DemoData.accounts(now), now)
        }
    }

    /**
     * Previews an expired sign-in with the demo accounts. Only the debug build's
     * `DemoSignInExpiredReceiver` calls it. Claude's sign-in expires, its warning is posted, and
     * the widgets redraw. With [clear], the demo accounts and the widgets go back to normal and the
     * warning goes away.
     */
    internal fun previewExpiredSignIn(clear: Boolean) {
        val now = Clock.System.now()
        val accounts =
            if (clear) DemoData.accounts(now) else DemoData.accountsWithExpiredSignIn(now)
        graph.demoAccounts?.set(accounts)
        val claude = accounts.first()
        val notifier = dataGraph.signInNotifier
        if (clear) {
            notifier.cancel(claude.account.id)
        } else {
            notifier.notifyExpired(claude, showAccountName = false)
        }
        appScope.launch { widgetUpdater.updateAll(this@HeadroomApplication, accounts, now) }
    }

    private suspend fun updateWidgets(accounts: List<AccountState>, look: WidgetLook) {
        widgetUpdater.updateAll(this, accounts, Clock.System.now(), look.display, look.palette)
    }

    private data class WidgetLook(val display: QuotaDisplay, val palette: ThemePalette)

    private companion object {
        /** The process-wide scope; the dispatcher is a parameter so tests could replace it. */
        fun processScope(dispatcher: CoroutineDispatcher = Dispatchers.Default): CoroutineScope =
            CoroutineScope(SupervisorJob() + dispatcher)

        const val WIDGETS_STORE = "widgets"
        const val WIDGET_UPDATE_DEBOUNCE_MS = 300L
    }
}
