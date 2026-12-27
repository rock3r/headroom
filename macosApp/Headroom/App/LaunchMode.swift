import Foundation
import HeadroomKit

/// How Headroom was started. `HeadroomApp` reads the command line once, here, and the rest of the
/// app gets the `Surroundings` that follow from it.
enum LaunchMode: Equatable {
    case normal
    #if DEBUG
    /// `--critique`: for a design critique by software that presses everything while the user goes
    /// on using the Mac. See `Critique`.
    /// `--critique --hub=<moment>` opens the Hub page with something that went wrong there.
    case critique(hubMoment: String?)

    private static let hub = "--hub="
    #endif

    init(arguments: [String]) {
        self = .normal
        #if DEBUG
        guard arguments.dropFirst().contains("--critique") else { return }
        let moment = arguments.dropFirst().last { $0.hasPrefix(Self.hub) }?.dropFirst(Self.hub.count)
        // A name that is wrong must not look like a review of that moment.
        if let moment, !SampleHubKt.hubMomentNames.contains(String(moment)) {
            fatalError("--hub= takes one of: \(SampleHubKt.hubMomentNames.joined(separator: ", "))")
        }
        self = .critique(hubMoment: moment.map(String.init))
        #endif
    }

    @MainActor
    var surroundings: Surroundings {
        switch self {
        case .normal: Surroundings()
        #if DEBUG
        case let .critique(moment): Critique.surroundings(hubMoment: moment)
        #endif
        }
    }
}
