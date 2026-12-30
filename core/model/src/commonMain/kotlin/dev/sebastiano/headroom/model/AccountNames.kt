package dev.sebastiano.headroom.model

/** "Claude", or "Claude · sam@example.com" when the user has several Claude accounts. */
public fun AccountState.displayName(accounts: List<AccountState>): String =
    if (accounts.hasSeveral(this)) "${account.name} · ${account.label}" else account.name

/** Whether there is more than one account of the provider of [state]. */
public fun List<AccountState>.hasSeveral(state: AccountState): Boolean =
    count { it.account.provider == state.account.provider } > 1
