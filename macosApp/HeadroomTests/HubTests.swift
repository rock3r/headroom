import Foundation
@testable import HeadroomApp
import HeadroomKit
import Testing

@MainActor
struct HubTests {
    private let failures = HubFailure.entries.map { HubTrouble.failure($0, hubVersion: "1.0.0", obstacle: nil, canUpdate: true) }

    @Test func aStrangerIsNeitherAskedAgainNorOpened() {
        for obstacle in [HubObstacle?.none, .offline, .denied] {
            for reason in [HubFailure.othercertificate, .otherhub] {
                let trouble = HubTrouble.failure(reason, hubVersion: nil, obstacle: obstacle, canUpdate: true)
                #expect(trouble.tone == .danger)
                #expect(trouble.main == .newLink)
                #expect(trouble.quiet == nil)
            }
            for health in [HubHealth.othercertificate, .otherhub] {
                let trouble = HubTrouble.health(health, hubVersion: "1.0.0", obstacle: obstacle, canUpdate: true)
                #expect(trouble?.tone == .danger)
                #expect(trouble?.main == .newLink)
                #expect(trouble?.quiet == .leave)
            }
        }
    }

    @Test func onlyALinkThatCanStillWorkIsTriedAgain() {
        for (reason, trouble) in zip(HubFailure.entries, failures) {
            #expect([trouble.main, trouble.quiet].contains(.tryAgain) == reason.canTryAgain, "\(reason)")
        }
    }

    @Test func anOldHeadroomOffersItsUpdate() {
        #expect(HubTrouble.failure(.apptooold, hubVersion: nil, obstacle: nil, canUpdate: true).main == .update)
        #expect(HubTrouble.failure(.apptooold, hubVersion: nil, obstacle: nil, canUpdate: false).main == .tryAgain)
    }

    @Test func aHubThatDoesNotAnswerNamesWhatIsInTheWay() {
        let denied = HubTrouble.failure(.unreachable, hubVersion: nil, obstacle: .denied, canUpdate: true)
        #expect(denied.main == .openLocalNetwork)
        #expect(denied.quiet == .tryAgain)
        // System Settings has no link to the Local Network page, so the button names the page it opens.
        #expect(denied.main.title == "Open Privacy & Security")
        #expect(HubTrouble.failure(.unreachable, hubVersion: nil, obstacle: .offline, canUpdate: true).symbol == "wifi.slash")
    }

    @Test func aConnectedMacCanAlwaysLeave() {
        for obstacle in [HubObstacle?.none, .offline, .denied] {
            for health in HubHealth.entries where health != .fine && health != .unknown && health != .removed {
                let trouble = HubTrouble.health(health, hubVersion: "1.0.0", obstacle: obstacle, canUpdate: true)
                #expect(trouble?.quiet == .leave, "\(health)")
            }
        }
    }

    @Test func onlyMovedAccountsAskForACheck() {
        let accounts = Fixtures.typical()
        #expect(Fixtures.model(accounts).uncheckedAccounts.isEmpty)
        let model = Fixtures.onHub(accounts, unchecked: [accounts[1].id, "not in this list"])
        #expect(model.uncheckedAccounts.map(\.id) == [accounts[1].id])
        let (holding, empty) = HubResetsCheck.split([accounts[0], accounts[1]])
        #expect(holding.map(\.id) == [accounts[1].id])
        #expect(empty.map(\.id) == [accounts[0].id])
        #expect(SpareResetTexts.summary(Fixtures.launchResets()) == "1 ready, 3 queued")
    }

    @Test func aHubThatIsFineIsNoTrouble() {
        for health in [HubHealth.fine, .unknown] {
            #expect(HubTrouble.health(health, hubVersion: "1.0.0", obstacle: nil, canUpdate: true) == nil)
        }
        #expect(HubTrouble.health(.removed, hubVersion: "1.0.0", obstacle: nil, canUpdate: true)?.quiet == .forget)
    }

    @Test @MainActor func onlyAHubThatRefusesSendsTheUserToItsDashboard() {
        #expect(Fixtures.model([]).signsInHere)
        #expect(Fixtures.onHub([]).signsInHere)
        #expect(!Fixtures.onHub([], canSignIn: false).signsInHere)
    }

    @Test @MainActor func cursorConnectsToAGrokAccountOnTheHub() {
        #expect(Fixtures.onHub([Fixtures.grok(cursor: "notLinked")]).cursorOffer == .open)
        #expect(Fixtures.onHub([]).cursorOffer == .needsGrok)
    }

    @Test func onlyAHubsOwnSignInErrorsHaveItsWords() {
        for error in ["hub", "hubNetwork", "unsafePage", "notSaved", "notRead"] { #expect(HubTexts.signInError(error) != nil) }
        for error in ["network", "expired", "differentAccount", "unknown"] { #expect(HubTexts.signInError(error) == nil) }
    }

    @Test func theWindowComesBackWhenTheHubHasTheCursorSignIn() {
        let none = SignInUiIdle.shared
        #expect(SignInWindow.isInBrowser(none, cursor: ServiceSignInUiWaiting(url: "https://example.com", opened: 1)))
        let answers: [any ServiceSignInUi] = [
            ServiceSignInUiReading.shared, ServiceSignInUiDone.shared,
            ServiceSignInUiFailed(error: "notRead", otherAccount: nil, expectedAccount: nil),
        ]
        for answer in answers {
            #expect(!SignInWindow.isInBrowser(none, cursor: answer))
            #expect(SignInWindow.hasAnswer(none, cursor: answer))
        }
        #expect(!SignInWindow.hasAnswer(none, cursor: ServiceSignInUiStarting.shared))
    }

    @Test func theNumberStaysAsTheUserTypesIt() {
        #expect(HubDigits.kept("742", count: 6) == "742")
        #expect(HubDigits.kept("7422", count: 6) == "7422")
        #expect(HubDigits.kept("742 208", count: 6) == "742 208")
        #expect(HubDigits.kept("742-2089", count: 6) == "742208")
        #expect(HubDigits.only("742 208") == "742208")
    }

    @Test func timesReadAsWords() {
        #expect(HubTexts.left(seconds: 540) == "9 minutes left")
        #expect(HubTexts.left(seconds: 61) == "2 minutes left")
        #expect(HubTexts.left(seconds: 60) == "60 seconds left")
        #expect(HubTexts.left(seconds: 1) == "1 second left")
        let now = Date.now
        #expect(HubTexts.checked(nil, now: now) == "Not checked yet")
        #expect(HubTexts.checked(now, now: now) == "Checked just now")
        #expect(HubTexts.checked(now - 180, now: now) == "Checked 3 min ago")
    }

    @Test func anAddressLeadsToTheHub() throws {
        #expect(HubTexts.dashboard("[fd00::1]:8750")?.absoluteString == "https://[fd00::1]:8750/")
        let (host, port) = try #require(HubObstacle.endpoint("[fd00::1]:8750"))
        #expect("\(host)" == "fd00::1")
        #expect(port == 8750)
        #expect(HubObstacle.endpoint("hub.local") == nil)
    }

    @Test func onlyAMacWithAHubAddsAccountsInItsDashboard() {
        #expect(Fixtures.onHub(Fixtures.typical()).hubDashboard?.absoluteString == "https://192.168.1.20:8750/")
        let model = Fixtures.model(Fixtures.typical())
        #expect(model.hubDashboard == nil)
        model.hubState = HubStateConnected(address: "192.168.1.20:8750", version: "1.8.0", health: .fine, checkedAt: nil, isChecking: false, notice: nil, update: nil, outside: nil, publicName: nil)
        #expect(!model.isHub)
        #expect(model.hubDashboard == nil)
    }

    @Test func theDashboardDoesNotOpenAwayFromHome() {
        let hub = HubStateConnected(address: "192.168.1.20:8750", version: "1.8.0", health: .fine, checkedAt: nil, isChecking: false, notice: nil, update: nil, outside: "hub.example.com", publicName: nil)
        #expect(hub.dashboard == nil)
        #expect(hub.usedAddress == "hub.example.com")
    }

    @Test func thePanelWarnsOnlyWhenTheHubIsInTrouble() {
        for health in HubHealth.entries {
            let isWell = health == .fine || health == .unknown
            #expect((Fixtures.onHub(Fixtures.typical(), health: health).hubTrouble == nil) == isWell, "\(health)")
        }
        #expect(Fixtures.model(Fixtures.typical()).hubTrouble == nil)
    }

    @Test func aHubWithNothingToShowSaysWhy() {
        func phrase(hasState: Bool = true, unknown: [UnknownAccountUi] = []) -> String {
            PanelState(model: Fixtures.onHub([], hasState: hasState, unknown: unknown)).headline(now: .now).phrase
        }
        #expect(phrase(hasState: false) == "Waiting for your hub")
        #expect(phrase() == "No accounts on your hub")
        #expect(phrase(unknown: [Fixtures.stranger]) == "Headroom needs an update")
        #expect(Words.unknown([Fixtures.stranger, Fixtures.stranger]) == "Update Headroom to see Tomorrow AI.")
    }
}
