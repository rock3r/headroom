import HeadroomKit

/// ZCode credentials are separate from Z.AI's API key; other providers renew the account sign-in.
enum ResetReauthentication {
    case zCode, account

    static func resumeAsk(after result: String, originalAskForMore: Bool) -> Bool {
        result == "signInAgain" && originalAskForMore
    }

    static func target(providerId: String, result: String) -> Self? {
        guard result == "signInAgain" else { return nil }
        return providerId == "zai" ? .zCode : .account
    }
}

extension AccountUi {
    /// The account is on a hub that does not let this device renew its sign-in to ZCode.
    var signsInToZCodeElsewhere: Bool { providerId == "zai" && resets?.canSignIn == false }
}
