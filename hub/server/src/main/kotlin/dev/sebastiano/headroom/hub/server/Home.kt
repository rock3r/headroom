package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.model.QuotaErrorKind

/** What the hub's first page shows. */
internal class Home(
    val accounts: List<HubAccount>,
    val devices: DeviceList,
    val update: UpdateStatus,
) {
    /** Changes exactly when the page must change. */
    val key: String =
        accounts.joinToString(",", postfix = ";") {
            val state = it.state
            // As digits, because an app can put any character in a name.
            val name = state.account.nickname?.encodeToByteArray()?.toHexString()
            "${state.account.id} $name ${state.snapshot?.fetchedAt?.toEpochMilliseconds()} " +
                "${state.lastError} ${it.isUnsure} ${it.needsCheck} ${it.wasInterrupted} " +
                "${it.linkOffer?.service} ${state.cursorPrompt}"
        } + devices.all.listKey(isWaiting = devices.open != null) + "; ${update.key}"

    /** The [key], and then how many seconds ago the hub heard from each device and account. */
    val state: String
        get() {
            val seen =
                devices.all.map { it.id to it.seenAt } +
                    accounts.mapNotNull { account ->
                        account.state.snapshot?.let {
                            account.state.account.id to it.fetchedAt.toEpochMilliseconds()
                        }
                    }
            val ages = seen.map { (id, at) -> "$id ${devices.age(at).inWholeSeconds}" }
            return (listOf(key) + ages).joinToString("\n")
        }

    /** How things stand, in a few words. Starts with what the user must do. */
    val verdict: String
        get() {
            val expired = accounts.filter { it.state.isSignInExpired }
            val failed = accounts.count { it.state.lastError != null }
            val waits = accounts.any { it.state.lastError == null && it.state.snapshot == null }
            return when {
                accounts.isEmpty() -> "Add your first account"
                expired.size == 1 -> "${expired.single().name} needs a new sign-in"
                expired.isNotEmpty() -> "${count(expired.size)} accounts need a new sign-in"
                devices.all.isEmpty() -> "Connect your first device"
                devices.all.none { it.number == null } -> "A device is waiting"
                failed == 1 -> "One account has old numbers"
                failed > 1 -> "${count(failed)} accounts have old numbers"
                waits -> "The hub reads your quotas"
                accounts.size == 1 -> "Your account is up to date"
                else ->
                    if (accounts.size == 2) "Both accounts are up to date"
                    else "All ${count(accounts.size).lowercase()} accounts are up to date"
            }
        }

    private fun count(number: Int): String = numbers.getOrNull(number) ?: number.toString()

    private companion object {
        val numbers =
            listOf(
                "No",
                "One",
                "Two",
                "Three",
                "Four",
                "Five",
                "Six",
                "Seven",
                "Eight",
                "Nine",
                "Ten",
            )
    }
}

internal val HubAccount.name: String
    get() = state.account.nickname ?: state.account.provider.displayName

/** What went wrong in the last sync, and what happens now. Null when nothing did. */
internal val HubAccount.problem: String?
    get() {
        val provider = state.account.provider
        val name = provider.displayName
        return when (state.lastError) {
            null -> null
            QuotaErrorKind.Auth ->
                when {
                    provider.usesApiKey -> "$name does not accept this API key any more."
                    wasInterrupted ->
                        "The hub was interrupted while it renewed this sign-in, and $name does " +
                            "not accept the old one any more."
                    else -> "$name does not accept this sign-in any more."
                }
            QuotaErrorKind.Access -> "$name does not give the quota of this account."
            QuotaErrorKind.RateLimited -> "$name asked the hub to wait. It tries again by itself."
            QuotaErrorKind.Network -> "The hub cannot reach $name. It tries again by itself."
            QuotaErrorKind.Parse,
            QuotaErrorKind.Unknown -> "The hub does not understand the answer of $name."
        }
    }
