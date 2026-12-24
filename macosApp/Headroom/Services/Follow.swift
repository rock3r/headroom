import Observation

/// Runs `read` now, and again after every change to the observable state it read. It goes on for
/// the life of the app, so `read` must not keep anything alive that should go before.
@MainActor
func follow(_ read: @escaping @MainActor () -> Void) {
    withObservationTracking {
        read()
    } onChange: {
        Task { @MainActor in follow(read) }
    }
}
