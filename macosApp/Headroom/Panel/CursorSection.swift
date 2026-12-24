import HeadroomKit
import SwiftUI

/// Cursor is connected to this Grok account, but its limits did not come in the last time.
struct CursorNotice: View {
    let account: AccountUi
    @Environment(AppModel.self) private var model

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("Cursor").fontWeight(.medium)
            Text("Cursor is connected, but its limits could not be read this time.")
                .font(.system(size: 11))
                .foregroundStyle(.quietInk)
                .fixedSize(horizontal: false, vertical: true)
            Button("Try Again") { model.refresh(accountId: account.id) }
                .buttonStyle(CardButtonStyle())
                .disabled(account.isRefreshing)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// Cursor and Grok Bot draw on the same weekly limit as Grok on some plans, and have none of their own.
struct SharedLimitLine: View {
    let window: WindowUi

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text("Includes Cursor and Grok Bot").fontWeight(.medium)
            Text(Self.detail(window.parts.map { ($0.label, $0.usedPercent) }))
                .font(.system(size: 11).monospacedDigit())
                .foregroundStyle(.quietInk)
                .fixedSize(horizontal: false, vertical: true)
        }
        .accessibilityElement(children: .combine)
    }

    static func detail(_ parts: [(name: String, used: Double)]) -> String {
        let shared = String(localized: "Your plan has one limit for all three.")
        guard !parts.isEmpty else { return shared }
        let used = parts.map { "\($0.name) \(Int($0.used.rounded()))%" }.formatted(.list(type: .and, width: .narrow))
        return shared + " " + String(localized: "Used so far: \(used).")
    }
}
