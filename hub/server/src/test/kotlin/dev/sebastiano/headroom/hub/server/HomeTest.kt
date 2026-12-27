package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.model.QuotaErrorKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.time.Duration

class HomeTest {
    private val fine = HubAccount(state())
    private val new = HubAccount(state(fetchedAt = null))
    private val expired = HubAccount(state(lastError = QuotaErrorKind.Auth))
    private val offline = HubAccount(state(lastError = QuotaErrorKind.Network))
    private val mac = device(number = null)
    private val waiting = device(number = "123456")

    @Test
    fun `the first thing is what the user must do`() {
        assertEquals("Add your first account", verdict(devices = listOf(mac)))
        assertEquals("Claude needs a new sign-in", verdict(fine, expired))
        assertEquals("Two accounts need a new sign-in", verdict(expired, expired))
        assertEquals("Connect your first Mac", verdict(offline, devices = emptyList()))
        assertEquals("A device is waiting", verdict(fine, devices = listOf(waiting)))
        assertEquals("One account has old numbers", verdict(fine, offline))
        assertEquals("The hub reads your quotas", verdict(fine, new))
        assertEquals("Your account is up to date", verdict(fine))
        assertEquals("Both accounts are up to date", verdict(fine, fine))
    }

    @Test
    fun `the page changes with an account and not with its age`() {
        val before = home(listOf(fine), listOf(mac), age = 0)
        assertEquals(before.key, home(listOf(fine), listOf(mac), age = 90).key)
        listOf(new, expired, HubAccount(state(), isUnsure = true)).forEach {
            assertNotEquals(before.key, home(listOf(it), listOf(mac), age = 0).key)
        }
    }

    @Test
    fun `the page changes with the name of an account`() {
        fun named(name: String) =
            HubAccount(fine.state.copy(account = fine.state.account.copy(nickname = name)))
        val keys =
            listOf(fine, named("Work"), named("Home\nand work")).map {
                home(listOf(it), listOf(mac), age = 0).key
            }
        assertEquals(keys.size, keys.toSet().size)
        // The key is the first line of what the page asks for.
        assertEquals(emptyList(), keys.filter { '\n' in it })
    }

    private fun verdict(vararg accounts: HubAccount, devices: List<DeviceEntity> = listOf(mac)) =
        home(accounts.toList(), devices, age = 0).verdict

    private fun home(accounts: List<HubAccount>, devices: List<DeviceEntity>, age: Int) =
        Home(accounts, DeviceList(devices, open = null) { Duration.parse("${age}s") })

    private fun device(number: String?) = DeviceEntity("d", "Studio", "hash", number, 0, 0)
}
