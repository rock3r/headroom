import Foundation

/// How Headroom was started. `HeadroomApp` reads the command line once, here, and the rest of the
/// app gets the `Surroundings` that follow from it.
enum LaunchMode: Equatable {
    case normal
    #if DEBUG
    /// `--critique`: for a design critique by software that presses everything while the user goes
    /// on using the Mac. See `Critique`.
    case critique
    #endif

    init(arguments: [String]) {
        self = .normal
        #if DEBUG
        if arguments.dropFirst().contains("--critique") { self = .critique }
        #endif
    }

    @MainActor
    var surroundings: Surroundings {
        switch self {
        case .normal: Surroundings()
        #if DEBUG
        case .critique: Critique.surroundings()
        #endif
        }
    }
}
