import HeadroomKit
import SwiftUI
import Testing
@testable import HeadroomApp

@MainActor
struct HubTests {
    @Test(arguments: [HubObstacle?.none, .offline, .denied])
    func `a stranger is neither asked again nor opened`(obstacle: HubObstacle?) {
        for reason in [HubFailure.othercertificate, .otherhub] {
            let trouble = HubTrouble.failure(reason, obstacle: obstacle)
            #expect(trouble.tone == .danger)
            #expect(trouble.main == .newLink)
            #expect(trouble.quiet == nil)
        }
        for health in [HubHealth.othercertificate, .otherhub] {
            let trouble = HubTrouble.health(health, hubVersion: "1.0.0", obstacle: obstacle)
            #expect(trouble?.tone == .danger)
            #expect(trouble?.main == .newLink)
            #expect(trouble?.quiet == .leave)
        }
    }

    @Test func `only a link that can still work is tried again`() {
        for reason in HubFailure.entries {
            let trouble = HubTrouble.failure(reason, obstacle: nil)
            #expect([trouble.main, trouble.quiet].contains(.tryAgain) == reason.canTryAgain, "\(reason)")
        }
    }

    @Test func `a hub that does not answer names what is in the way`() {
        #expect(HubTrouble.failure(.unreachable, obstacle: .denied).main == .openAppSettings)
        #expect(HubTrouble.failure(.unreachable, obstacle: .offline).symbol == "wifi.slash")
        #expect(HubTrouble.failure(.unreachable, obstacle: nil).main == .tryAgain)
    }

    @Test func `a connected device can always leave`() {
        for health in HubHealth.entries where ![.fine, .unknown, .removed].contains(health) {
            #expect(HubTrouble.health(health, hubVersion: "1.0.0", obstacle: nil)?.quiet == .leave, "\(health)")
        }
        #expect(HubTrouble.health(.removed, hubVersion: "1.0.0", obstacle: nil)?.quiet == .forget)
        #expect(HubTrouble.health(.fine, hubVersion: "1.0.0", obstacle: nil) == nil)
        #expect(HubTrouble.health(.unknown, hubVersion: "1.0.0", obstacle: nil) == nil)
    }

    @Test func `a hub that is too old offers its update once there is one`() {
        #expect(HubTrouble.health(.hubtooold, hubVersion: "1.0.0", obstacle: nil)?.main == .tryAgain)
        #expect(HubTrouble.health(.hubtooold, hubVersion: "1.0.0", obstacle: nil, newVersion: "1.1.0")?.main == .updateHub)
    }

    @Test func `the number stays as the user types it`() {
        #expect(HubDigits.kept("1234", count: 6) == "1234")
        #expect(HubDigits.kept("12 34x56789", count: 6) == "123456")
        #expect(HubDigits.only("123 456") == "123456")
    }

    @Test func `the accounts on the hub replace the ones on this device`() async throws {
        let model = SampleHeadroom.model(hubMoment: "connected-fine")
        defer { model.headroom.close() }
        #expect(await eventually { model.isHub && model.account(id: "sample-claude") != nil })
        #expect(!(model.overview?.isDemo ?? true))
        #expect(model.hubTrouble == nil)
        #expect(model.hubDashboard?.absoluteString == "https://192.168.1.20:8750/")
        // The sample hub does not say that this device may add accounts.
        #expect(!model.signsInHere)
    }

    @Test func `the overview says that the hub does not answer`() async {
        let model = SampleHeadroom.model(hubMoment: "connected-unreachable")
        defer { model.headroom.close() }
        #expect(await eventually { model.hubTrouble != nil })
    }

    @Test(arguments: SampleHubKt.hubMomentNames)
    func `every moment of the hub page can be drawn`(moment: String) async {
        let model = SampleHeadroom.model(hubMoment: moment)
        defer { model.headroom.close() }
        #expect(await eventually { model.hubState != nil && !(model.hubState is HubStateNotConnected) })
        let host = UIHostingController(rootView: NavigationStack { HubView() }.environment(model))
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = host
        window.makeKeyAndVisible()
        defer {
            window.isHidden = true
            window.rootViewController = nil
        }
        host.view.layoutIfNeeded()
        #expect(host.view.bounds.width == 390)
    }

    private func eventually(_ condition: () -> Bool) async -> Bool {
        let deadline = ContinuousClock.now.advanced(by: .seconds(20))
        while ContinuousClock.now < deadline {
            if condition() { return true }
            try? await Task.sleep(for: .milliseconds(20))
        }
        return condition()
    }
}
