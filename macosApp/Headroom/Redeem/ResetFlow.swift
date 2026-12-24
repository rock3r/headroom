import Foundation
import Observation

/// Whose reset the panel is working with. HeadroomKit has one redeem at a time and its steps do not
/// name the account, so this does. The steps themselves are HeadroomKit's alone.
@MainActor
@Observable
final class ResetFlow {
    var accountId: String?
    /// The flow asks the provider for another reset, rather than using one.
    var askForMore = false
    /// ZCode no longer accepts the sign-in, so the flow signs in there again first.
    var isRenewingZCode = false
    /// The user already chose to sign in to ZCode, so its page opens without another question.
    var startsSignIn = false
    /// The account syncs, to see whether the reset that was offered still helps.
    var isCheckingOffer = false
    static let settlingLimit = Duration.seconds(30)
    /// The account a reset was just used for, and when its numbers were from. Until new ones are in,
    /// they still show the old use and the reset that is gone.
    var settling: (accountId: String, numbersFrom: Int64)?

    func begin(accountId: String, askForMore: Bool) {
        self.accountId = accountId
        self.askForMore = askForMore
        isRenewingZCode = false
        startsSignIn = false
    }

    func end() {
        accountId = nil
        askForMore = false
        isRenewingZCode = false
        startsSignIn = false
    }
}
