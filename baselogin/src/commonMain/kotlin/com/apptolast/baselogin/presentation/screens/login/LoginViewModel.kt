package com.apptolast.baselogin.presentation.screens.login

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
 * ViewModel for the Login screen using MVI pattern.
 * Handles business logic and exposes state and effects to the UI.
 */
class LoginViewModel(private val authRepository: AuthRepository) : ViewModel() {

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
    private val _uiState = MutableStateFlow(LoginUiState())
    val uiState = _uiState.asStateFlow()

    init {
        _uiState.update { it.copy(availableProviders = authRepository.getAvailableProviders()) }
    }

    private val _effect = MutableSharedFlow<LoginEffect>()
    val effect = _effect.asSharedFlow()

    /**
     * The single entry point for all user actions from the UI.
     */
    fun onAction(action: LoginAction) {
        when (action) {
            is LoginAction.EmailChanged -> onEmailChange(action.email)
            is LoginAction.PasswordChanged -> onPasswordChange(action.password)
            is LoginAction.SocialSignInClicked -> onSocialSignIn(action.provider)
            is LoginAction.SignInClicked -> onSignInClicked()
        }
    }

    private fun onEmailChange(email: String) {
        _uiState.update { it.copy(email = email, emailError = null) }
    }

    private fun onPasswordChange(password: String) {
        _uiState.update { it.copy(password = password, passwordError = null) }
    }

    private fun onSocialSignIn(provider: IdentityProvider) {
        if (authInProgress) return
        if (provider == IdentityProvider.Phone) {
            viewModelScope.launch { _effect.emit(LoginEffect.NavigateToPhoneAuth) }
            return
        }
        if (provider == IdentityProvider.MagicLink) {
            viewModelScope.launch { _effect.emit(LoginEffect.NavigateToMagicLink) }
            return
        }
        authInProgress = true
        _uiState.update { it.copy(loadingProvider = provider) }
        val attempt = ++socialAttempt
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                val credentials = Credentials.OAuthToken(provider = provider)
                val result = authRepository.signIn(credentials)
                currentCoroutineContext().ensureActive()
                when (result) {
                    is AuthResult.Success -> _effect.emit(LoginEffect.NavigateToHome)
                    is AuthResult.Failure -> {
                        if (!result.error.isUserCancellation) _effect.emit(LoginEffect.ShowError(result.error))
                    }
                    else -> _effect.emit(LoginEffect.ShowError(AuthError.Unknown()))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                _effect.emit(LoginEffect.ShowError(AuthError.Unknown()))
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

    private fun onSignInClicked() {
        val state = _uiState.value
        if (authInProgress) return
        val (emailError, passwordError) = validate(state)

        _uiState.update {
            it.copy(
                emailError = emailError,
                passwordError = passwordError,
            )
        }

        if (emailError == null && passwordError == null) {
            authInProgress = true
            _uiState.update { it.copy(isLoading = true) }
            viewModelScope.launch {
                try {
                    when (val result = authRepository.signIn(state.toEmailPasswordCredentials())) {
                        is AuthResult.Success -> _effect.emit(LoginEffect.NavigateToHome)
                        is AuthResult.Failure -> _effect.emit(LoginEffect.ShowError(result.error))
                        else -> _effect.emit(LoginEffect.ShowError(AuthError.Unknown()))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _effect.emit(LoginEffect.ShowError(AuthError.Unknown()))
                } finally {
                    _uiState.update { it.copy(isLoading = false) }
                    authInProgress = false
                }
            }
        }
    }

    private fun validate(state: LoginUiState): Pair<ValidationError?, ValidationError?> {
        val emailError: ValidationError? = when {
            state.email.isBlank() -> ValidationError.EmailEmpty
            !Validators.isValidEmail(state.email) -> ValidationError.EmailInvalid
            else -> null
        }

        val passwordError: ValidationError? = when {
            state.password.isBlank() -> ValidationError.PasswordEmpty
            else -> null
        }

        return emailError to passwordError
    }
}
