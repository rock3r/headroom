import SwiftUI

/// The hub does not let this device sign in to accounts.
struct SignInElsewhere: View {
    let dashboard: URL?
    @Environment(\.openURL) private var openURL

    var body: some View {
        ContentUnavailableView {
            Label("Sign in on your hub", systemImage: "server.rack")
        } description: {
            Text("Your hub does not let this device sign in to accounts. Use its dashboard, or another device that is connected to it.")
        } actions: {
            if let dashboard {
                Button("Open dashboard") { openURL(dashboard) }
                    .buttonStyle(.borderedProminent)
            }
        }
    }
}
