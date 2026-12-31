import HeadroomKit
import SwiftUI

/// What the overview says about the user's hub, besides its accounts.
struct HubBanners: View {
    let onOpenHub: () -> Void
    @Environment(AppModel.self) private var model
    @Environment(\.quotaPalette) private var palette
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        if !model.uncheckedAccounts.isEmpty { check(model.uncheckedAccounts.count) }
        if let trouble = model.hubTrouble {
            Button(action: onOpenHub) {
                Label {
                    HStack(spacing: 4) {
                        Text(trouble.title)
                        Image(systemName: "chevron.right").imageScale(.small).accessibilityHidden(true)
                    }
                } icon: {
                    Image(systemName: "exclamationmark.triangle.fill").foregroundStyle(.orange)
                }
                .alloFont(.footnote, weight: 600)
                .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                .contentShape(.rect)
            }
            .buttonStyle(.plain)
            .padding(.horizontal, 8)
        }
        if let live = model.hubLive, !live.unknownAccounts.isEmpty {
            Text(Self.unknown(live.unknownAccounts))
                .alloFont(.footnote)
                .foregroundStyle(.secondary)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 8)
        }
    }

    /// Names the accounts of the hub that only a newer Headroom can show.
    static func unknown(_ accounts: [UnknownAccountUi]) -> String {
        let names = Set(accounts.map(\.providerName)).sorted().formatted(.list(type: .and))
        return String(localized: "Update Headroom to see \(names).")
    }

    private func check(_ count: Int) -> some View {
        let layout = typeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4))
            : AnyLayout(HStackLayout(spacing: 8))
        return layout {
            VStack(alignment: .leading, spacing: 3) {
                Text(HubTexts.moved(count)).alloFont(.subheadline, weight: 700)
                Text(HubTexts.whyCheck(count)).alloFont(.footnote)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            Button(action: onOpenHub) {
                Text("Check now")
                    .alloFont(.footnote, weight: 700)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background(palette.onHighlight.opacity(0.09), in: .capsule)
                    .frame(minHeight: 44)
                    .contentShape(.rect)
            }
            .buttonStyle(.plain)
        }
        .foregroundStyle(palette.onHighlight)
        .padding(.leading, 18)
        .padding(.trailing, 10)
        .padding(.vertical, 10)
        .background(palette.highlight, in: .rect(cornerRadius: 20))
    }
}
