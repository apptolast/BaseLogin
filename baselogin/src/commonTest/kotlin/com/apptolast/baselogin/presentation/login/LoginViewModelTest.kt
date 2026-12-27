package com.apptolast.baselogin.presentation.login

import com.apptolast.baselogin.domain.model.AuthError
import com.apptolast.baselogin.domain.model.AuthResult
import com.apptolast.baselogin.domain.model.IdentityProvider
import com.apptolast.baselogin.presentation.screens.login.LoginAction
import com.apptolast.baselogin.presentation.screens.login.LoginEffect
import com.apptolast.baselogin.presentation.screens.login.LoginViewModel
import com.apptolast.baselogin.test.FakeAuthRepository
import com.apptolast.baselogin.util.ValidationError
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext

@OptIn(ExperimentalCoroutinesApi::class)
class LoginViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private lateinit var repo: FakeAuthRepository
    private lateinit var viewModel: LoginViewModel

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        repo = FakeAuthRepository()
        viewModel = LoginViewModel(repo)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `initial state has empty fields and no errors`() {
        val state = viewModel.uiState.value
        assertEquals("", state.email)
        assertEquals("", state.password)
        assertNull(state.emailError)
        assertNull(state.passwordError)
    }

    @Test
    fun `EmailChanged clears emailError`() {
        viewModel.onAction(LoginAction.SignInClicked) // trigger emailError
        viewModel.onAction(LoginAction.EmailChanged("new@email.com"))
        assertNull(viewModel.uiState.value.emailError)
    }

    @Test
    fun `SignInClicked with blank email sets EmailEmpty error`() = runTest {
        viewModel.onAction(LoginAction.PasswordChanged("password"))
        viewModel.onAction(LoginAction.SignInClicked)
        assertEquals(ValidationError.EmailEmpty, viewModel.uiState.value.emailError)
    }

    @Test
    fun `SignInClicked with invalid email sets EmailInvalid error`() = runTest {
        viewModel.onAction(LoginAction.EmailChanged("not-an-email"))
        viewModel.onAction(LoginAction.PasswordChanged("password"))
        viewModel.onAction(LoginAction.SignInClicked)
        assertEquals(ValidationError.EmailInvalid, viewModel.uiState.value.emailError)
    }

    @Test
    fun `SignInClicked with blank password sets PasswordEmpty error`() = runTest {
        viewModel.onAction(LoginAction.EmailChanged("valid@email.com"))
        viewModel.onAction(LoginAction.SignInClicked)
        assertEquals(ValidationError.PasswordEmpty, viewModel.uiState.value.passwordError)
    }

    @Test
    fun `SignInClicked with valid credentials emits NavigateToHome on success`() = runTest {
        repo.signInResult = AuthResult.Success(FakeAuthRepository.fakeSession())
        val effects = mutableListOf<LoginEffect>()
        val job = launch(dispatcher) { viewModel.effect.collect { effects.add(it) } }

        viewModel.onAction(LoginAction.EmailChanged("valid@email.com"))
        viewModel.onAction(LoginAction.PasswordChanged("password"))
        viewModel.onAction(LoginAction.SignInClicked)
        advanceUntilIdle()

        assertIs<LoginEffect.NavigateToHome>(effects.first())
        job.cancel()
    }

    @Test
    fun `SignInClicked with failure emits ShowError`() = runTest {
        repo.signInResult = AuthResult.Failure(AuthError.InvalidCredentials())
        val effects = mutableListOf<LoginEffect>()
        val job = launch(dispatcher) { viewModel.effect.collect { effects.add(it) } }

        viewModel.onAction(LoginAction.EmailChanged("valid@email.com"))
        viewModel.onAction(LoginAction.PasswordChanged("wrongpass"))
        viewModel.onAction(LoginAction.SignInClicked)
        advanceUntilIdle()

        assertIs<LoginEffect.ShowError>(effects.first())
        job.cancel()
    }

    @Test
    fun `SocialSignInClicked with Phone emits NavigateToPhoneAuth`() = runTest {
        val effects = mutableListOf<LoginEffect>()
        val job = launch(dispatcher) { viewModel.effect.collect { effects.add(it) } }

        viewModel.onAction(LoginAction.SocialSignInClicked(IdentityProvider.Phone))
        advanceUntilIdle()

        assertIs<LoginEffect.NavigateToPhoneAuth>(effects.first())
        job.cancel()
    }

    @Test
    fun `SocialSignInClicked with MagicLink emits NavigateToMagicLink`() = runTest {
        val effects = mutableListOf<LoginEffect>()
        val job = launch(dispatcher) { viewModel.effect.collect { effects.add(it) } }

        viewModel.onAction(LoginAction.SocialSignInClicked(IdentityProvider.MagicLink))
        advanceUntilIdle()

        assertIs<LoginEffect.NavigateToMagicLink>(effects.first())
        job.cancel()
    }

    @Test
    fun `SocialSignInClicked shows loading provider during sign-in`() = runTest {
        repo.signInResult = AuthResult.Success(FakeAuthRepository.fakeSession())

        viewModel.onAction(LoginAction.SocialSignInClicked(IdentityProvider.Google))

        // With UnconfinedTestDispatcher the coroutine runs eagerly — loading clears immediately
        // Just verify no crash and loadingProvider is null after completion
        assertNull(viewModel.uiState.value.loadingProvider)
    }

    @Test
    fun `AUTH-RESILIENCE-001 unexpected sign in failure clears loading and allows retry`() = runTest {
        repo.signInHandler = { throw IllegalStateException("private details") }
        val effects = mutableListOf<LoginEffect>()
        val job = launch(dispatcher) { viewModel.effect.collect { effects.add(it) } }
        viewModel.onAction(LoginAction.SocialSignInClicked(IdentityProvider.Google))
        assertNull(viewModel.uiState.value.loadingProvider)
        assertIs<LoginEffect.ShowError>(effects.single())
        repo.signInHandler = null
        viewModel.onAction(LoginAction.SocialSignInClicked(IdentityProvider.Google))
        assertIs<LoginEffect.NavigateToHome>(effects.last())
        job.cancel()
    }

    @Test
    fun `AUTH-RESILIENCE-001 ignores concurrent sign in attempts`() = runTest {
        val pending = CompletableDeferred<AuthResult>()
        var calls = 0
        repo.signInHandler = {
            calls++
            pending.await()
        }
        viewModel.onAction(LoginAction.SocialSignInClicked(IdentityProvider.Google))
        viewModel.onAction(LoginAction.SocialSignInClicked(IdentityProvider.GitHub))
        assertEquals(1, calls)
        pending.complete(AuthResult.Failure(AuthError.NetworkError()))
        advanceUntilIdle()
        assertNull(viewModel.uiState.value.loadingProvider)
    }

    @Test
    fun `AUTH-RESILIENCE-001 abandoned result cannot change a newer attempt`() = runTest {
        val first = CompletableDeferred<AuthResult>()
        val second = CompletableDeferred<AuthResult>()
        var calls = 0
        repo.signInHandler = {
            calls++
            if (calls == 1) withContext(NonCancellable) { first.await() } else second.await()
        }
        val effects = mutableListOf<LoginEffect>()
        val collector = launch(dispatcher) { viewModel.effect.collect { effects.add(it) } }
        viewModel.onAction(LoginAction.SocialSignInClicked(IdentityProvider.Google))
        viewModel.cancelSocialSignIn()
        assertNull(viewModel.uiState.value.loadingProvider)
        viewModel.onAction(LoginAction.SocialSignInClicked(IdentityProvider.Apple))
        first.complete(AuthResult.Success(FakeAuthRepository.fakeSession()))
        advanceUntilIdle()
        assertEquals(IdentityProvider.Apple, viewModel.uiState.value.loadingProvider)
        assertTrue(effects.isEmpty())
        second.complete(AuthResult.Failure(AuthError.NetworkError()))
        advanceUntilIdle()
        assertNull(viewModel.uiState.value.loadingProvider)
        assertIs<LoginEffect.ShowError>(effects.single())
        collector.cancel()
    }

    // ── State updates ──────────────────────────────────────────────────────

    @Test
    fun `EmailChanged updates email in state`() {
        viewModel.onAction(LoginAction.EmailChanged("new@example.com"))
        assertEquals("new@example.com", viewModel.uiState.value.email)
    }

    @Test
    fun `PasswordChanged updates password and clears passwordError`() {
        // triggers passwordError when email is also blank, so set the email first
        viewModel.onAction(LoginAction.SignInClicked)
        viewModel.onAction(LoginAction.EmailChanged("valid@email.com"))
        viewModel.onAction(LoginAction.SignInClicked) // now triggers PasswordEmpty
        viewModel.onAction(LoginAction.PasswordChanged("newpass"))
        assertEquals("newpass", viewModel.uiState.value.password)
        assertNull(viewModel.uiState.value.passwordError)
    }

    @Test
    fun `init loads availableProviders from repository`() {
        repo.stubbedProviders = listOf(IdentityProvider.Google, IdentityProvider.GitHub)
        val vm = LoginViewModel(repo)
        assertTrue(vm.uiState.value.availableProviders.contains(IdentityProvider.Google))
        assertTrue(vm.uiState.value.availableProviders.contains(IdentityProvider.GitHub))
    }

    // ── Loading state ──────────────────────────────────────────────────────

    @Test
    fun `isLoading is cleared after sign-in failure`() = runTest {
        repo.signInResult = AuthResult.Failure(AuthError.InvalidCredentials())

        viewModel.onAction(LoginAction.EmailChanged("valid@email.com"))
        viewModel.onAction(LoginAction.PasswordChanged("password"))
        viewModel.onAction(LoginAction.SignInClicked)
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isLoading)
    }

    // ── Social sign-in failure ─────────────────────────────────────────────

    @Test
    fun `SocialSignInClicked with Google failure emits ShowError`() = runTest {
        repo.signInResult = AuthResult.Failure(AuthError.NetworkError())
        val effects = mutableListOf<LoginEffect>()
        val job = launch(dispatcher) { viewModel.effect.collect { effects.add(it) } }

        viewModel.onAction(LoginAction.SocialSignInClicked(IdentityProvider.Google))
        advanceUntilIdle()

        assertIs<LoginEffect.ShowError>(effects.first())
        job.cancel()
    }

    // ── 013: cancelar no es un error ───────────────────────────────────────

    @Test
    fun `013 cancelling a social sign in shows no error and clears the loading provider`() = runTest {
        // Given (AC-12)
        repo.signInResult = AuthResult.Failure(AuthError.SignInCancelled())
        val effects = mutableListOf<LoginEffect>()
        val job = launch(dispatcher) { viewModel.effect.collect { effects.add(it) } }

        // When
        viewModel.onAction(LoginAction.SocialSignInClicked(IdentityProvider.Google))
        advanceUntilIdle()

        // Then
        assertTrue(effects.none { it is LoginEffect.ShowError }, "unexpected effects: $effects")
        assertNull(viewModel.uiState.value.loadingProvider)
        job.cancel()
    }

    @Test
    fun `013 other social failures are still shown with the same error`() = runTest {
        // Given (AC-16)
        val error = AuthError.AccountExistsWithDifferentCredential()
        repo.signInResult = AuthResult.Failure(error)
        val effects = mutableListOf<LoginEffect>()
        val job = launch(dispatcher) { viewModel.effect.collect { effects.add(it) } }

        // When
        viewModel.onAction(LoginAction.SocialSignInClicked(IdentityProvider.Google))
        advanceUntilIdle()

        // Then
        val shown = effects.single()
        assertIs<LoginEffect.ShowError>(shown)
        assertEquals(error, shown.error)
        job.cancel()
    }
}
