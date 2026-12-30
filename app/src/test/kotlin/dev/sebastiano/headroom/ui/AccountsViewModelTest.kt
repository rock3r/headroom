package dev.sebastiano.headroom.ui

import dev.sebastiano.headroom.MainDispatcherRule
import dev.sebastiano.headroom.model.FakeQuotaRepository
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.signin.FakeSignInController
import dev.sebastiano.headroom.signin.SignInState
import dev.sebastiano.headroom.ui.accounts.AccountsStep
import dev.sebastiano.headroom.ui.accounts.AccountsViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule

@OptIn(ExperimentalCoroutinesApi::class)
class AccountsViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val now = Instant.parse("2026-09-27T12:32:00Z")
    private val signIn = FakeSignInController()

    // Created lazily, after the rule has installed the test Main dispatcher.
    private val viewModel by lazy {
        AccountsViewModel(
            repository = FakeQuotaRepository({ now }),
            signInController = signIn,
            isDemo = MutableStateFlow(true),
        )
    }

    @Test
    fun `it lists the accounts and says when they are demo data`() =
        runTest(main.dispatcher) {
            observe()
            val state = viewModel.state.value
            assertTrue(state.isDemo)
            assertEquals(4, state.accounts.size)
            assertEquals(AccountsStep.List, state.step)
        }

    @Test
    fun `renaming an account passes the new name to storage`() =
        runTest(main.dispatcher) {
            val renames = mutableListOf<Pair<String, String?>>()
            val named =
                AccountsViewModel(
                    repository = FakeQuotaRepository({ now }),
                    signInController = signIn,
                    isDemo = MutableStateFlow(false),
                    renameAccount = { id, name -> renames += id to name },
                )

            named.rename("demo-claude", "Work")
            runCurrent()

            assertEquals(listOf<Pair<String, String?>>("demo-claude" to "Work"), renames)
        }

    @Test
    fun `removing an account signs it out`() =
        runTest(main.dispatcher) {
            val removed = mutableListOf<String>()
            val viewModel =
                AccountsViewModel(
                    repository = FakeQuotaRepository({ now }),
                    signInController = signIn,
                    isDemo = MutableStateFlow(false),
                    removeAccount = { id -> removed += id },
                )

            viewModel.remove("demo-claude")
            runCurrent()

            assertEquals(listOf("demo-claude"), removed)
        }

    @Test
    fun `reordering the accounts passes the new order to storage`() =
        runTest(main.dispatcher) {
            val orders = mutableListOf<List<String>>()
            val viewModel =
                AccountsViewModel(
                    repository = FakeQuotaRepository({ now }),
                    signInController = signIn,
                    isDemo = MutableStateFlow(false),
                    reorderAccounts = { ids -> orders += ids },
                )

            viewModel.reorder(listOf("demo-codex", "demo-claude"))
            runCurrent()

            assertEquals(listOf(listOf("demo-codex", "demo-claude")), orders)
        }

    @Test
    fun `demo accounts are not reordered`() =
        runTest(main.dispatcher) {
            val orders = mutableListOf<List<String>>()
            val viewModel =
                AccountsViewModel(
                    repository = FakeQuotaRepository({ now }),
                    signInController = signIn,
                    isDemo = MutableStateFlow(true),
                    reorderAccounts = { ids -> orders += ids },
                )

            viewModel.reorder(listOf("demo-codex", "demo-claude"))
            runCurrent()

            assertEquals(emptyList(), orders)
        }

    @Test
    fun `it says that the hub keeps the accounts, also without any`() =
        runTest(main.dispatcher) {
            val isOnHub = MutableStateFlow(true)
            val onHub =
                AccountsViewModel(
                    repository = FakeQuotaRepository({ now }, initial = emptyList()),
                    signInController = signIn,
                    isDemo = MutableStateFlow(false),
                    isOnHub = isOnHub,
                )
            backgroundScope.launch { onHub.state.collect {} }
            runCurrent()
            assertTrue(onHub.state.value.isOnHub)
            isOnHub.value = false
            runCurrent()
            assertFalse(onHub.state.value.isOnHub)
        }

    @Test
    fun `adding an account goes through the provider picker to sign-in`() =
        runTest(main.dispatcher) {
            observe()
            viewModel.addAccount()
            runCurrent()
            assertEquals(AccountsStep.PickProvider, viewModel.state.value.step)

            viewModel.pickProvider(Provider.Claude)
            runCurrent()
            val step = assertIs<AccountsStep.SignIn>(viewModel.state.value.step)
            assertIs<SignInState.Browser>(step.state)
        }

    @Test
    fun `back leaves sign-in for the picker, then the picker for the list`() =
        runTest(main.dispatcher) {
            observe()
            viewModel.addAccount()
            viewModel.pickProvider(Provider.ZAi)
            runCurrent()

            viewModel.back()
            runCurrent()
            assertEquals(AccountsStep.PickProvider, viewModel.state.value.step)
            assertEquals(SignInState.Idle, signIn.state.value)

            viewModel.back()
            runCurrent()
            assertEquals(AccountsStep.List, viewModel.state.value.step)
        }

    @Test
    fun `finishing a sign-in returns to the list`() =
        runTest(main.dispatcher) {
            observe()
            viewModel.addAccount()
            viewModel.pickProvider(Provider.ZAi)
            viewModel.submitApiKey("zai-0123456789abcdef")
            runCurrent()
            val step = assertIs<AccountsStep.SignIn>(viewModel.state.value.step)
            assertIs<SignInState.Success>(step.state)

            viewModel.finish()
            runCurrent()
            assertEquals(AccountsStep.List, viewModel.state.value.step)
        }

    private fun TestScope.observe() {
        backgroundScope.launch { viewModel.state.collect {} }
        runCurrent()
    }
}
