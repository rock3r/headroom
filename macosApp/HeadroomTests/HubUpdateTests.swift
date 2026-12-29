import Foundation
import HeadroomKit
@testable import HeadroomApp
import Testing

@MainActor
struct HubUpdateTests {
    @Test func aReadyVersionIsOffered() {
        #expect(HubUpdateStage(Fixtures.hub(.idle)) == .ready("1.9.0"))
        #expect(HubUpdateStage(Fixtures.hub(.idle, to: nil)) == .none)
        #expect(HubUpdateStage(Fixtures.hub(.failed, message: "Why")) == .failed("1.9.0", "Why"))
        // A later hub can have more steps.
        #expect(HubUpdateStage(Fixtures.hub(.unknown)).isRunning)
    }

    @Test func thePanelOffersOnlyWhatIsReady() {
        let model = Fixtures.onHub(Fixtures.typical())
        #expect(model.newHubVersion == nil)
        model.hubState = Fixtures.hub(.idle)
        #expect(model.newHubVersion == "1.9.0")
        for state in [ProtocolHubUpdateState.downloading, .waiting, .restarting, .failed] {
            model.hubState = Fixtures.hub(state)
            #expect(model.newHubVersion == nil, "\(state)")
        }
    }

    @Test func aHubThatRestartsForAnUpdateIsNotInTrouble() {
        let model = Fixtures.onHub(Fixtures.typical())
        model.hubState = Fixtures.hub(.restarting, health: .unreachable)
        #expect(model.hubTrouble == nil)
        // Another certificate is a danger at any time.
        model.hubState = Fixtures.hub(.restarting, health: .othercertificate)
        #expect(model.hubTrouble != nil)
        model.hubState = Fixtures.hub(.failed, health: .unreachable)
        #expect(model.hubTrouble != nil)
    }

    @Test func aHubThatIsTooOldCanBeUpdatedFromHere() {
        func action(_ version: String?) -> HubAction? {
            HubTrouble.health(.hubtooold, hubVersion: "0.9.0", obstacle: nil, canUpdate: false, newVersion: version)?.main
        }
        #expect(action("1.9.0") == .updateHub)
        #expect(action(nil) == .tryAgain)
    }
}
