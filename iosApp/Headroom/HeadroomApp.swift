import SwiftUI
import UIKit

@main
struct HeadroomApp: App {
    @State private var model: AppModel
    @State private var services: AppServices
    @Environment(\.scenePhase) private var scenePhase

    init() {
        Allo.configureControls()
        #if DEBUG
        let model = SampleHeadroom.hubMoment.map(SampleHeadroom.model) ?? AppModel.live()
        #else
        let model = AppModel.live()
        #endif
        _model = State(initialValue: model)
        _services = State(initialValue: AppServices(model: model))
        #if DEBUG
        // UI tests and screenshots open a screen directly: `-openURL headroom://account/<id>`.
        let arguments = ProcessInfo.processInfo.arguments
        if let index = arguments.firstIndex(of: "-openURL"), index + 1 < arguments.count,
           let url = URL(string: arguments[index + 1]) {
            model.open(url)
        }
        #endif
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                .alloFont(.body)
                .environment(model)
                .background {
                    Appearance.WindowStyle(theme: model.settings?.theme)
                        .allowsHitTesting(false)
                        .accessibilityHidden(true)
                }
                .tint(Appearance.tint(model.settings?.palette))
                .transaction { transaction in
                    // "Reduce motion" in Settings turns Headroom's own animations off.
                    if model.settings?.reduceMotion == true { transaction.disablesAnimations = true }
                }
                .onOpenURL { url in model.open(url) }
                .onReceive(NotificationCenter.default.publisher(for: UIAccessibility.boldTextStatusDidChangeNotification)) { _ in
                    Allo.configureControls()
                }
                .task(id: ServicesInput(overview: model.overview, settings: model.settings)) {
                    // Waits for the numbers to settle: a sync changes them several times.
                    try? await Task.sleep(for: .seconds(1))
                    guard !Task.isCancelled else { return }
                    await services.update()
                }
        }
        .onChange(of: scenePhase) { _, phase in
            switch phase {
            case .active:
                // The network can be another one than before.
                model.headroom.hub.wake()
                // Coming back to the app shows fresh numbers, as on Android.
                model.refresh()
            case .background:
                BackgroundRefresh.schedule(minutes: model.settings?.syncMinutes?.intValue)
            default:
                break
            }
        }
        .onChange(of: scenePhase, initial: true) { _, phase in
            // iOS cuts connections in the background, so there Headroom asks the hub only once a sync.
            model.headroom.hub.isFollowed = phase != .background
        }
        .backgroundTask(.appRefresh(BackgroundRefresh.identifier)) {
            await model.refreshAll()
            await services.afterBackgroundSync()
            await BackgroundRefresh.scheduleNext(model)
        }
    }
}
