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
