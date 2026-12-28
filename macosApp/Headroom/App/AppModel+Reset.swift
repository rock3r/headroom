import AppKit
import HeadroomKit

/// Using a usage-limit reset, or asking for one. Every step comes from HeadroomKit, as on iOS and
/// Android, so no path can use two resets for one try.
extension AppModel {
    /// The account whose reset flow is open, if any.
    var resetAccountId: String? {
        let isOpen = !(redeemStep is RedeemUiIdle) || resetFlow.isRenewingZCode || resetFlow.isCheckingOffer
        return isOpen ? resetFlow.accountId : nil
    }

    /// A reset flow is open. Escape goes back in it before it does anything else.
    var isUsingReset: Bool { resetAccountId != nil }

    /// The provider is working. The flow must stay: closing it would leave the user not knowing
    /// whether the reset worked.
    var isResetBusy: Bool {
        redeemStep is RedeemUiResetting || redeemStep is RedeemUiChecking || redeemStep is RedeemUiAsking
    }

    /// The user is in the browser, signing in to ZCode, or the hub reads the limits after that. The flow goes on when they are done.
    private var isSigningInToZCode: Bool {
        resetAccountId != nil && (zCodeStep is ServiceSignInUiStarting || zCodeStep is ServiceSignInUiWaiting || zCodeStep is ServiceSignInUiReading)
    }

    /// A reset worked, and the numbers from after it are not in yet.
    func isSettling(_ account: AccountUi) -> Bool {
        guard let settling = resetFlow.settling, settling.accountId == account.id else { return false }
        return (account.updatedAtEpochSeconds?.int64Value ?? 0) <= settling.numbersFrom
    }

    /// The flow ended in a way that the user can still act on, so it must not be lost by accident.
    private var isUnfinished: Bool {
        guard let finished = redeemStep as? RedeemUiFinished else { return false }
        return finished.canCheckAgain || finished.canTryAgain || finished.canUseAnother
    }

    func startReset(accountId: String, askForMore: Bool) {
        guard canStartReset(accountId) else { return }
        headroom.resets.zCode.cancel()
        // Or the last result would show under this account for a moment.
        redeemStep = RedeemUiIdle.shared
        resetFlow.begin(accountId: accountId, askForMore: askForMore)
        headroom.resets.redeem.start(accountId: accountId, askForMore: askForMore)
    }

    /// Goes to the confirmation of the reset that a notification offered, if it still helps.
    func startOfferedReset(accountId: String) async {
        // The user may already be at it.
        guard canStartReset(accountId), resetAccountId != accountId else { return }
        headroom.resets.zCode.cancel()
        headroom.resets.redeem.close()
        redeemStep = RedeemUiIdle.shared
        resetFlow.begin(accountId: accountId, askForMore: false)
        resetFlow.isCheckingOffer = true
        let holds = (try? await headroom.resets.redeem.startOffered(accountId: accountId))?.boolValue ?? false
        resetFlow.isCheckingOffer = false
        if !holds, resetFlow.accountId == accountId { resetFlow.end() }
    }

    private func canStartReset(_ accountId: String) -> Bool {
        !isResetBusy && !resetFlow.isCheckingOffer && automaticResetAccountId != accountId
    }

    /// Ends the flow, unless the provider is working.
    func closeReset() {
        guard !isResetBusy, !resetFlow.isCheckingOffer, !headroom.resets.redeem.isBusy else { return }
        headroom.resets.redeem.close()
        headroom.resets.zCode.cancel()
        resetFlow.end()
    }

    /// The panel closed. The flow ends too, except while something is still on its way: then it is
    /// there, with its result, when the panel opens again.
    func leaveReset() {
        guard !isSigningInToZCode, !isUnfinished else { return }
        closeReset()
    }

    /// One step back, for Escape. False when there is none: the provider is working, or the result
    /// needs an answer.
    @discardableResult func stepBackInReset() -> Bool {
        guard !isResetBusy, !resetFlow.isCheckingOffer, !isUnfinished else { return false }
        if !resetFlow.isRenewingZCode, let confirm = redeemStep as? RedeemUiConfirm, confirm.canGoBack {
            headroom.resets.redeem.back()
        } else {
            closeReset()
        }
        return true
    }

    /// Remembers that a reset worked, from the moment it did.
    func redeemStepChanged(from before: any RedeemUi) {
        if redeemStep is RedeemUiSignInRequired, resetFlow.startsSignIn {
            resetFlow.startsSignIn = false
            startZCodeSignIn()
        }
        guard (redeemStep as? RedeemUiFinished)?.outcome == "success",
              (before as? RedeemUiFinished)?.outcome != "success",
              let id = resetFlow.accountId
        else { return }
        resetWorked(accountId: id)
    }

    /// The numbers shown are from before the reset, until the sync that follows it. If that sync
    /// fails, one more is tried, and the row does not wait for it.
    func resetWorked(accountId: String) {
        let from = account(id: accountId)?.updatedAtEpochSeconds?.int64Value ?? 0
        resetFlow.settling = (accountId, from)
        Task { [weak self] in
            try? await Task.sleep(for: ResetFlow.settlingLimit)
            guard let self, let settling = resetFlow.settling, settling == (accountId, from) else { return }
            let isLate = account(id: accountId).map(isSettling) ?? false
            resetFlow.settling = nil
            if isLate { refresh(accountId: accountId) }
        }
    }

    /// Opens the sign-in that an account's resets need, in one go.
    func signInForResets(accountId: String) {
        startReset(accountId: accountId, askForMore: false)
        if resetFlow.accountId == accountId { resetFlow.startsSignIn = true }
    }

    // MARK: ZCode

    func startZCodeSignIn() {
        guard let accountId = resetFlow.accountId else { return }
        headroom.resets.zCode.start(accountId: accountId)
    }

    /// A provider's resets said "sign in again", and its resets have a sign-in of their own.
    func renewZCodeSignIn(askForMore: Bool) {
        headroom.resets.zCode.cancel()
        resetFlow.askForMore = askForMore
        resetFlow.isRenewingZCode = true
    }

    /// Goes on with the reset after the sign-in to ZCode, whose page `BrowserPages` opens. It is
    /// here, not in a view, since the panel is closed while the user is in the browser. It waits for
    /// the panel to open, so nothing goes on out of sight.
    func continueAfterZCode() {
        guard isPanelOpen, zCodeStep is ServiceSignInUiDone, let accountId = resetFlow.accountId,
              resetFlow.isRenewingZCode || redeemStep is RedeemUiSignInRequired
        else { return }
        resetFlow.isRenewingZCode = false
        headroom.resets.redeem.start(accountId: accountId, askForMore: resetFlow.askForMore)
        // This sign-in is dealt with. Left as it is, it would answer the next one too.
        headroom.resets.zCode.cancel()
    }
}
