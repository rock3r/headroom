import SwiftUI

struct PaletteSettings: View {
    @Environment(AppModel.self) private var model
    @Environment(\.quotaPalette) private var palette
    @Environment(\.headroomReduceMotion) private var reduced
    @Namespace private var selection
    @ScaledMetric(relativeTo: .footnote) private var swatchWidth = 102.0

    var body: some View {
        ScrollView {
            if let next = model.overview?.nextReset {
                NextResetCard(next: next, canToggleAlert: false, showsActions: false)
                    .padding(.bottom, 12)
            }
            LazyVGrid(columns: [GridItem(.adaptive(minimum: swatchWidth))], spacing: 12) {
                ForEach(Appearance.palettes) { choice in
                    let selected = choice.id == model.settings?.palette
                    Button {
                        model.headroom.settings.setPalette(id: choice.id)
                    } label: {
                        VStack(spacing: 8) {
                            PolarShape(lobes: 9, depth: selected ? 0.08 : 0)
                                .fill(Appearance.tint(choice.id) ?? QuotaPalette.defaultSeed)
                                .frame(width: 60, height: 60)
                                .overlay {
                                    if selected {
                                        Image(systemName: "checkmark.circle.fill")
                                            .font(.title2)
                                            .foregroundStyle(.white, .black.opacity(0.7))
                                            .matchedGeometryEffect(id: "selection", in: selection)
                                            .transition(.identity)
                                    }
                                }
                            Text(choice.name).alloFont(.footnote, weight: selected ? 700 : 400)
                        }
                        .padding(.vertical, 12)
                        .frame(maxWidth: .infinity)
                        .background(selected ? palette.hero : palette.surface, in: .rect(cornerRadius: 22))
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(Text(choice.name))
                    .accessibilityAddTraits(selected ? .isSelected : [])
                }
            }
            .animation(reduced ? nil : .snappy, value: model.settings?.palette)
        }
        .contentMargins(16, for: .scrollContent)
        .background(palette.canvas)
        .navigationTitle("Colours")
    }
}
