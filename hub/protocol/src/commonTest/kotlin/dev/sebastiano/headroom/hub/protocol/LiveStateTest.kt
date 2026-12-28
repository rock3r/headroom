package dev.sebastiano.headroom.hub.protocol

import kotlin.test.Test
import kotlin.test.assertEquals

/** Like [SavedMessagesTest]: never change the messages here. */
class LiveStateTest {
    @Test
    fun `state of protocol 1 point 0`() {
        val state =
            LiveState(
                number = 7,
                accounts = listOf(account),
                settings = LiveSettings(syncMinutes = 15, keepLongHistory = true),
                can = setOf("refresh"),
            )
        assertEquals(state, HubJson.decodeFromString<LiveState>(SAVED))
        // Later steps of the hub added more. A hub from before does not send it.
        val accountEnd = """"can":["refresh","rename"]"""
        val sent =
            SAVED.replace(accountEnd, """$accountEnd,"attempts":[],"needsCheck":false""")
                .replace(
                    """"keepLongHistory":true""",
                    """"keepLongHistory":true,"useResetsMinutes":0""",
                )
                .removeSuffix("}") + ""","lastNotice":0}"""
        assertEquals(sent, HubJson.encodeToString(state))
    }

    @Test
    fun `an older app reads what it does not know as the careful value`() {
        val window = """{"id":"w","label":"W","kind":"yearly","usedPercent":1,"new":true}"""
        assertEquals(LiveWindowKind.Other, HubJson.decodeFromString<LiveWindow>(window).kind)

        val pool = """{"id":"p","label":"P","available":1,"status":"new","timing":"new"}"""
        val read = HubJson.decodeFromString<LiveResetPool>(pool)
        assertEquals(LiveResetStatus.NotUsableYet, read.status)
        assertEquals(LiveResetTiming.Unknown, read.timing)

        val broken =
            """{"id":"a","provider":"new","providerName":"New","label":"x","error":"new"}"""
        assertEquals(LiveError.Unknown, HubJson.decodeFromString<LiveAccount>(broken).error)
    }

    @Test
    fun `a change says only what changes`() {
        assertEquals("""{"syncMinutes":0}""", HubJson.encodeToString(SettingsChange(0)))
        assertEquals("""{"nickname":""}""", HubJson.encodeToString(AccountChange("")))
        assertEquals("{}", HubJson.encodeToString(RefreshRequest()))
    }

    private val account =
        LiveAccount(
            id = "a1",
            provider = "zai",
            providerName = "Z.AI",
            label = "somebody@example.com",
            nickname = "Work",
            quota =
                LiveQuota(
                    fetchedAt = 1000,
                    windows =
                        listOf(
                            LiveWindow(
                                id = "w",
                                label = "Weekly",
                                kind = LiveWindowKind.Weekly,
                                usedPercent = 40.5,
                                resetsAt = 2000,
                                lengthSeconds = 604_800,
                            ),
                        ),
                    resets =
                        LiveResets(
                            listOf(
                                LiveResetPool(
                                    id = "p",
                                    label = "Weekly",
                                    available = 2,
                                    status = LiveResetStatus.Ready,
                                    timing = LiveResetTiming.AnyTime,
                                    coversKinds = setOf(LiveWindowKind.Weekly),
                                    expiries = listOf(3000),
                                ),
                            ),
                        ),
                ),
            error = LiveError.Network,
            can = setOf("refresh", "rename"),
        )

    private companion object {
        const val SAVED =
            """{"number":7,"accounts":[{"id":"a1","provider":"zai","providerName":"Z.AI",""" +
                """"label":"somebody@example.com","nickname":"Work","quota":{"fetchedAt":1000,""" +
                """"windows":[{"id":"w","label":"Weekly","kind":"weekly","usedPercent":40.5,""" +
                """"resetsAt":2000,"lengthSeconds":604800,"isUnlimited":false,""" +
                """"isRecognised":true,"isSecondary":false,"parts":[]}],""" +
                """"resets":{"pools":[{"id":"p","label":"Weekly","available":2,""" +
                """"status":"ready","timing":"anyTime","coversKinds":["weekly"],""" +
                """"coversWindows":[],"expiries":[3000]}],"requiresSignIn":false,""" +
                """"canAskForMore":false},"resetsReadFailed":false,"cursorLinked":false,""" +
                """"cursorReadFailed":false,"sharesCursorPool":false},"error":"network",""" +
                """"isKeyExpired":false,"wasInterrupted":false,"isUnsure":false,""" +
                """"isRefreshing":false,"can":["refresh","rename"]}],""" +
                """"settings":{"syncMinutes":15,"keepLongHistory":true},"can":["refresh"]}"""
    }
}
