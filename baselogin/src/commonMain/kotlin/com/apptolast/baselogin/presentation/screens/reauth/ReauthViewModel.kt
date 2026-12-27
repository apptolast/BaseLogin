package com.apptolast.baselogin.presentation.screens.reauth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.apptolast.baselogin.domain.AuthRepository
import com.apptolast.baselogin.domain.model.AuthError
import com.apptolast.baselogin.domain.model.AuthResult
import com.apptolast.baselogin.domain.model.Credentials
import com.apptolast.baselogin.domain.model.IdentityProvider
import com.apptolast.baselogin.presentation.util.isUserCancellation
import com.apptolast.baselogin.util.ValidationError
import com.apptolast.baselogin.util.Validators
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * ViewModel for the Re-authentication screen using MVI pattern.
 * Used before sensitive account operations (delete account, update email/password, etc.).
 */
class ReauthViewModel(private val authRepository: AuthRepository) : ViewModel() {

    private var authInProgress = false
    private var socialAttempt = 0
    private var socialJob: Job? = null

    /** Abandons an outstanding social request so the user can choose another method. */
    fun cancelSocialSignIn() {
        if (_uiState.value.loadingProvider == null) return
        socialAttempt++
        val job = socialJob
        socialJob = null
        authInProgress = false
        _uiState.update { it.copy(loadingProvider = null) }
        job?.cancel()
    }
    private val _uiState = MutableStateFlow(ReauthUiState())
    val uiState = _uiState.asStateFlow()

    private val _effect = MutableSharedFlow<ReauthEffect>()
    val effect = _effect.asSharedFlow()

    init {
        // Exclude Phone and MagicLink — not valid for reauthentication
        val oauthProviders = authRepository.getAvailableProviders().filter { provider ->
            provider !is IdentityProvider.Phone && provider !is IdentityProvider.MagicLink
        }
        _uiState.update { it.copy(availableProviders = oauthProviders) }
    }

    fun onAction(action: ReauthAction) {
        when (action) {
            is ReauthAction.EmailChanged -> _uiState.update { it.copy(email = action.email, emailError = null) }
            is ReauthAction.PasswordChanged -> _uiState.update {
                it.copy(password = action.password, passwordError = null)
            }
            is ReauthAction.SubmitEmailPassword -> onSubmitEmailPassword()
            is ReauthAction.SubmitOAuth -> onSubmitOAuth(action.provider)
        }
    }

    private fun onSubmitEmailPassword() {
        if (authInProgress) return
        val state = _uiState.value
        val emailError: ValidationError? = when {
            state.email.isBlank() -> ValidationError.EmailEmpty
            !Validators.isValidEmail(state.email) -> ValidationError.EmailInvalid
            else -> null
        }
        val passwordError: ValidationError? = when {
            state.password.isBlank() -> ValidationError.PasswordEmpty
            else -> null
        }

        _uiState.update { it.copy(emailError = emailError, passwordError = passwordError, authError = null) }

        if (emailError != null || passwordError != null) return

        authInProgress = true
        _uiState.update { it.copy(isLoading = true) }
        viewModelScope.launch {
            try {
                val credentials = Credentials.EmailPassword(state.email, state.password)
                when (val result = authRepository.reauthenticate(credentials)) {
                    is AuthResult.Success -> _effect.emit(ReauthEffect.Success)
                    is AuthResult.Failure -> _uiState.update { it.copy(authError = result.error) }
                    else -> _effect.emit(ReauthEffect.ShowError(AuthError.Unknown()))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(authError = AuthError.Unknown()) }
            } finally {
                _uiState.update { it.copy(isLoading = false) }
                authInProgress = false
            }
        }
    }

    private fun onSubmitOAuth(provider: IdentityProvider) {
        if (authInProgress) return
        authInProgress = true
        _uiState.update { it.copy(loadingProvider = provider, authError = null) }
        val attempt = ++socialAttempt
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                val credentials = Credentials.OAuthToken(provider = provider)
                val result = authRepository.reauthenticate(credentials)
                currentCoroutineContext().ensureActive()
                when (result) {
                    is AuthResult.Success -> _effect.emit(ReauthEffect.Success)
                    is AuthResult.Failure -> _uiState.update {
                        it.copy(authError = result.error.takeUnless { error -> error.isUserCancellation })
                    }
                    else -> _effect.emit(ReauthEffect.ShowError(AuthError.Unknown()))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                _uiState.update { it.copy(authError = AuthError.Unknown()) }
            } finally {
                if (socialAttempt == attempt) {
                    _uiState.update { it.copy(loadingProvider = null) }
                    authInProgress = false
                    socialJob = null
                }
            }
        }
        socialJob = job
        job.start()
    }
}
