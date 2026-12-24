import Foundation
import Observation

/// The celebration that is playing, if any.
@MainActor
@Observable
final class DelightCenter {
    struct Burst: Identifiable, Equatable {
        let id = UUID()
        let accountId: String
    }

    private(set) var burst: Burst?

    func burst(accountId: String, reduced: Bool) {
        guard !reduced else { return }
        burst = Burst(accountId: accountId)
    }

    func finish(_ burst: Burst) {
        if self.burst == burst { self.burst = nil }
    }
}
