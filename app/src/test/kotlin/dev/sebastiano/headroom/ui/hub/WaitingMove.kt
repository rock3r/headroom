package dev.sebastiano.headroom.ui.hub

import dev.sebastiano.headroom.hub.client.HubMoveStep
import dev.sebastiano.headroom.hub.client.HubMoveUi
import dev.sebastiano.headroom.hub.client.WaitingAccountUi

/** Three accounts on this device that could go to the hub. */
internal val waitingMove =
    HubMoveUi(
        step = HubMoveStep.None,
        canStart = true,
        waiting =
            listOf(
                WaitingAccountUi("a", "claude", "Claude"),
                WaitingAccountUi("b", "grok", "Grok"),
                WaitingAccountUi("c", "zai", "Z.AI"),
            ),
        problem = null,
        problemAccount = null,
        moved = emptyList(),
        lostProviders = emptyList(),
    )
