import SwiftUI

extension Licences {
    /// The libraries of HeadroomKit, and Sparkle, which only the Mac app has.
    static func forTheMac(bundle: Bundle = .main) -> Licences? {
        guard let shared = load(bundle: bundle),
              let url = bundle.url(forResource: "Sparkle-LICENSE", withExtension: "txt"),
              let text = try? String(contentsOf: url, encoding: .utf8)
        else { return nil }
        let sparkle = Library(
            uniqueId: "sparkle", name: "Sparkle", artifactVersion: nil, description: "Updates for Mac apps.",
            website: "https://sparkle-project.org", licenses: ["Sparkle"]
        )
        var licenses = shared.licenses
        licenses["Sparkle"] = License(name: "MIT License and others", url: nil, content: text)
        return Licences(libraries: shared.libraries + [sparkle], licenses: licenses)
    }
}

/// Every library Headroom is built with, and the text of its licence.
struct LicencesView: View {
    static let size = CGSize(width: 680, height: 440)

    @State private var licences = Licences.forTheMac()
    @State private var selection: Licences.Library.ID?

    var body: some View {
        if let licences {
            let libraries = licences.libraries.sorted { $0.name.localizedStandardCompare($1.name) == .orderedAscending }
            NavigationSplitView {
                List(libraries, selection: $selection) { library in
                    VStack(alignment: .leading, spacing: 1) {
                        Text(library.name).lineLimit(1)
                        Text([library.artifactVersion, library.licenses.compactMap { licences.licenses[$0]?.name }.first]
                            .compactMap { $0 }.joined(separator: " · "))
                            .font(.callout)
                            .foregroundStyle(.quietInk)
                            .lineLimit(1)
                    }
                    .padding(.vertical, 2)
                }
                .navigationSplitViewColumnWidth(min: 200, ideal: 240)
            } detail: {
                if let library = libraries.first(where: { $0.id == selection }) {
                    LicenceDetail(library: library, licences: licences).id(library.id)
                } else {
                    Text("Choose a library").foregroundStyle(.quietInk)
                }
            }
            .onAppear { selection = selection ?? libraries.first?.id }
        } else {
            ContentUnavailableView("No licences", systemImage: "doc.text")
        }
    }
}

private struct LicenceDetail: View {
    let library: Licences.Library
    let licences: Licences

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                Text(library.name).font(.title2.bold())
                if let description = library.description, !description.isEmpty { Text(description) }
                if let website = library.website, let url = URL(string: website) { Link(destination: url) { Text(website).multilineTextAlignment(.leading) } }
                ForEach(library.licenses, id: \.self) { id in
                    if let licence = licences.licenses[id] {
                        Text(licence.name).font(.headline)
                        Text(licence.content ?? licence.url ?? "")
                            .font(.callout.monospaced())
                            .textSelection(.enabled)
                    }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(20)
        }
    }
}
