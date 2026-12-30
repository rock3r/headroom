import HeadroomKit
import SwiftUI

/// "2 (+5)": the resets available now and those queued behind them. A tap explains the count.
struct ResetCount: View {
    let resets: AccountResetsUi
    @State private var explaining = false

    var body: some View {
        Button {
            explaining = true
        } label: {
            Group {
                if resets.queued > 0 {
                    Text("\(resets.availableNow) (+\(resets.queued))")
                } else {
                    Text("\(resets.availableNow)")
                }
            }
            .alloFont(.number, size: 22, relativeTo: .title2)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(description)
        .accessibilityHint("Explain the count")
        .popover(isPresented: $explaining) {
            Text(description)
                .padding()
                .frame(idealWidth: 280)
                .presentationCompactAdaptation(.popover)
        }
    }

    private var description: String {
        let now = resets.availableNow == 1
            ? String(localized: "1 spare reset available now")
            : String(localized: "\(resets.availableNow) spare resets available now")
        guard resets.queued > 0 else { return now }
        let queued = resets.queued == 1
            ? String(localized: "1 more is queued: it should unlock after these are used.")
            : String(localized: "\(resets.queued) more are queued: they should unlock after these are used.")
        return "\(now). \(queued)"
    }
}
