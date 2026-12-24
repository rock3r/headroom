import Foundation

/// What a sign-in is for.
enum SignInMode: Hashable {
    case add
    /// The account keeps its history and its name.
    case again(accountId: String, providerId: String, title: String)

    var title: String {
        switch self {
        case .add: String(localized: "Add Account")
        case let .again(_, _, title): String(localized: "Sign In to \(title)")
        }
    }
}
