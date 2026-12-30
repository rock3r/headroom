import HeadroomKit
import SwiftUI

/// What the page of the hub asks before it does something that the user cannot take back.
enum HubQuestion {
    case leave, move, giveUp, isOffForGood
}

/// The dialogs belong to the whole page. SwiftUI gives a modifier of a section to each of its rows, and
/// then several copies of one dialog get in each other's way.
struct HubQuestions: ViewModifier {
    @Binding var question: HubQuestion?
    @Environment(AppModel.self) private var model

    func body(content: Content) -> some View {
        content
            .sheet(isPresented: asks(.move)) { HubMoveChoice(accounts: waiting) }
            .confirmationDialog("Leave the hub?", isPresented: asks(.leave), titleVisibility: .visible) {
                Button("Leave hub", role: .destructive, action: model.headroom.hub.leave)
            } message: {
                Text(waiting.isEmpty
                    ? "No accounts are left on this device, so you must sign in to them again. To use the hub again, you must connect this device again."
                    : "Headroom then shows the accounts on this device again. To use the hub again, you must connect this device again.")
            }
            .confirmationDialog("Stop waiting for the hub?", isPresented: asks(.giveUp), titleVisibility: .visible) {
                Button("Remove from this device", role: .destructive, action: model.headroom.moves.giveUp)
                Button("Keep waiting", role: .cancel) {}
            } message: {
                Text("Your hub may have the accounts already, so Headroom cannot use them here any more. It removes them from this device, and you must sign in to them again.")
            }
            .confirmationDialog("Is the hub off for good?", isPresented: asks(.isOffForGood), titleVisibility: .visible) {
                Button("It is off for good", role: .destructive, action: model.headroom.moves.confirmHubIsOff)
            } message: {
                Text("If that hub runs again with your accounts, it and this device can both use a spare reset, and you lose one.")
            }
    }

    private var waiting: [WaitingAccountUi] { model.hubMove?.waiting ?? [] }

    private func asks(_ one: HubQuestion) -> Binding<Bool> {
        Binding { question == one } set: { if !$0, question == one { question = nil } }
    }
}
