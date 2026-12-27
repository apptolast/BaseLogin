package com.apptolast.baselogin.presentation.screens.register

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.apptolast.baselogin.di.LoginLibraryConfig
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
 * ViewModel for the Register screen using MVI pattern.
 * Handles business logic and exposes state and effects to the UI.
 */
class RegisterViewModel(private val authRepository: AuthRepository, private val config: LoginLibraryConfig) :
    ViewModel() {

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
    private val _uiState = MutableStateFlow(RegisterUiState())
    val uiState = _uiState.asStateFlow()

    init {
        _uiState.update { it.copy(availableProviders = authRepository.getAvailableProviders()) }
    }

    private val _effect = MutableSharedFlow<RegisterEffect>()
    val effect = _effect.asSharedFlow()

    /**
     * The single entry point for all user actions from the UI.
     */
    fun onAction(action: RegisterAction) {
        when (action) {
            is RegisterAction.FullNameChanged -> onFullNameChange(action.name)
            is RegisterAction.EmailChanged -> onEmailChange(action.email)
            is RegisterAction.PasswordChanged -> onPasswordChange(action.password)
            is RegisterAction.ConfirmPasswordChanged -> onConfirmPasswordChange(action.confirmPassword)
            is RegisterAction.TermsAcceptedChanged -> onTermsAcceptedChange(action.accepted)
            is RegisterAction.SignUpClicked -> onSignUpClicked()
            is RegisterAction.SignUpWithOAuth -> onSocialSignUp(action.provider)
        }
    }

    private fun onFullNameChange(name: String) {
        _uiState.update { it.copy(fullName = name, fullNameError = null) }
    }

    private fun onEmailChange(email: String) {
        _uiState.update { it.copy(email = email, emailError = null) }
    }

    private fun onPasswordChange(password: String) {
        _uiState.update { it.copy(password = password, passwordError = null) }
    }

    private fun onConfirmPasswordChange(confirmPassword: String) {
        _uiState.update { it.copy(confirmPassword = confirmPassword, confirmPasswordError = null) }
    }

    private fun onTermsAcceptedChange(accepted: Boolean) {
        _uiState.update { it.copy(termsAccepted = accepted) }
    }

    private fun onSocialSignUp(provider: IdentityProvider) {
        if (authInProgress) return
        if (provider == IdentityProvider.Phone) {
            viewModelScope.launch { _effect.emit(RegisterEffect.NavigateToPhoneAuth) }
            return
        }
        if (provider == IdentityProvider.MagicLink) {
            viewModelScope.launch { _effect.emit(RegisterEffect.NavigateToMagicLink) }
            return
        }
        authInProgress = true
        _uiState.update { it.copy(loadingProvider = provider) }
        val attempt = ++socialAttempt
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                val result = authRepository.signIn(Credentials.OAuthToken(provider = provider))
                currentCoroutineContext().ensureActive()
                when (result) {
                    is AuthResult.Success -> _effect.emit(RegisterEffect.NavigateToHome)
                    is AuthResult.Failure -> {
                        if (!result.error.isUserCancellation) _effect.emit(RegisterEffect.ShowError(result.error))
                    }
                    else -> _effect.emit(RegisterEffect.ShowError(AuthError.Unknown()))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                _effect.emit(RegisterEffect.ShowError(AuthError.Unknown()))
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

    private fun onSignUpClicked() {
        if (authInProgress) return
        val state = _uiState.value
        val validationErrors = validate(state)

        _uiState.update {
            it.copy(
                fullNameError = validationErrors.fullNameError,
                emailError = validationErrors.emailError,
                passwordError = validationErrors.passwordError,
                confirmPasswordError = validationErrors.confirmPasswordError,
            )
        }

        if (validationErrors.isValid) {
            authInProgress = true
            _uiState.update { it.copy(isLoading = true) }
            viewModelScope.launch {
                try {
                    when (val result = authRepository.signUp(state.toSignUpData())) {
                        is AuthResult.Success -> _effect.emit(RegisterEffect.NavigateToHome)
                        is AuthResult.Failure -> _effect.emit(RegisterEffect.ShowError(result.error))
                        is AuthResult.RequiresEmailVerification ->
                            _effect.emit(RegisterEffect.EmailVerificationRequired)
                        else -> _effect.emit(RegisterEffect.ShowError(AuthError.Unknown()))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _effect.emit(RegisterEffect.ShowError(AuthError.Unknown()))
                } finally {
                    _uiState.update { it.copy(isLoading = false) }
                    authInProgress = false
                }
            }
        }
    }

    private fun validate(state: RegisterUiState): ValidationErrors {
        val fullNameError: ValidationError? = when {
            state.fullName.isBlank() -> ValidationError.NameRequired
            else -> null
        }
        val emailError: ValidationError? = when {
            state.email.isBlank() -> ValidationError.EmailEmpty
            !Validators.isValidEmail(state.email) -> ValidationError.EmailInvalid
            else -> null
        }
        val passwordError: ValidationError? = when {
            !Validators.isValidPassword(
                password = state.password,
                minLength = config.passwordPolicy.minLength,
                rejectBlank = config.passwordPolicy.rejectBlank,
            ) -> ValidationError.PasswordTooShort
            else -> null
        }
        val confirmPasswordError: ValidationError? = when {
            state.confirmPassword.isBlank() -> ValidationError.ConfirmPasswordEmpty
            state.password != state.confirmPassword -> ValidationError.PasswordsDoNotMatch
            else -> null
        }
        return ValidationErrors(
            fullNameError = fullNameError,
            emailError = emailError,
            passwordError = passwordError,
            confirmPasswordError = confirmPasswordError,
        )
    }

    private data class ValidationErrors(
        val fullNameError: ValidationError?,
        val emailError: ValidationError?,
        val passwordError: ValidationError?,
        val confirmPasswordError: ValidationError?,
    ) {
        val isValid: Boolean
            get() = fullNameError == null && emailError == null && passwordError == null && confirmPasswordError == null
    }
}
