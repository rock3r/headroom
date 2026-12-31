import HeadroomKit
import SwiftUI

/// Connecting this device to a hub of the user's own, one step at a time, and what became of it.
struct HubView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.quotaPalette) private var palette
    @Environment(\.scenePhase) private var scenePhase
    @State private var question: HubQuestion?
    @State private var obstacle: HubObstacle?

    var body: some View {
        Form {
            if let move = model.hubMove { HubMoveStatus(move: move) { question = $0 } }
            // From the first step of a move to its result, there is nothing else to do here.
            if !showsOnlyMove { connection }
        }
        // Each page starts at its top, also when the user had scrolled down to the button of the last one.
        .id(showsOnlyMove)
        .scrollContentBackground(.hidden)
        .background(palette.canvas)
        .modifier(HubQuestions(question: $question))
        .navigationTitle("Headroom Hub")
        .navigationBarTitleDisplayMode(.inline)
        .task(id: silence) {
            guard let silence else { return obstacle = nil }
            let found = await HubObstacle.find(to: silence.address)
            if !Task.isCancelled { obstacle = found }
        }
        .task(id: scenePhase) {
            // The user may come back from the dashboard, or from turning the hub on. The hub can also go
            // away, or somebody can remove this device, while the user looks at this page.
            guard scenePhase == .active else { return }
            repeat { hub.check(quietly: true) } while (try? await Task.sleep(for: .seconds(15))) != nil
        }
    }

    private var showsOnlyMove: Bool { model.hubMove?.fillsPage == true }

    /// A hub that did not answer, and when. The time counts too: after another try with the same result, the
    /// user may have removed what was in the way, and the hub may still be off.
    private struct Silence: Hashable {
        let address: String
        var checkedAt: Int64?
    }

    private var silence: Silence? {
        switch model.hubState {
        case let state as HubStateFailed where state.reason == .unreachable: Silence(address: state.address)
        case let state as HubStateConnected where state.health == .unreachable:
            Silence(address: state.address, checkedAt: state.checkedAt?.int64Value)
        default: nil
        }
    }

    @ViewBuilder
    private var connection: some View {
        switch model.hubState {
        case let state as HubStateNotConnected: HubStart(notice: state.notice, address: state.address, hub: hub)
        case let state as HubStateConfirm: HubConfirmation(addresses: state.addresses, hub: hub)
        case let state as HubStateContacting: HubSearch(address: state.address, hub: hub)
        case let state as HubStateEnterNumber: HubNumber(state: state, hub: hub)
        case let state as HubStateFailed: HubProblem(state: state, hub: hub, obstacle: obstacle)
        case let state as HubStateConnected: HubConnected(state: state, hub: hub, obstacle: obstacle) { question = $0 }
        case is HubStateLeaving: Section { HubWaitingLine(text: "Leaving the hub") }
        default: EmptyView()
        }
    }

    private var hub: HeadroomHub { model.headroom.hub }
}

/// The head of one step: what it is, and what to do.
struct HubStepTitle: View {
    let title: LocalizedStringKey
    let detail: LocalizedStringKey

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title)
                .alloFont(.title3, weight: 700)
                .accessibilityAddTraits(.isHeader)
            Text(detail)
                .alloFont(.subheadline)
                .foregroundStyle(.secondary)
        }
        .padding(.vertical, 4)
    }
}

private struct HubProblem: View {
    let state: HubStateFailed
    let hub: HeadroomHub
    let obstacle: HubObstacle?

    var body: some View {
        HubTroubleSection(trouble: .failure(state.reason, obstacle: obstacle), address: state.address) { action in
            if action == .tryAgain { hub.tryAgain() } else { hub.cancel() }
        }
    }
}
