package com.apptolast.baselogin.presentation.screens.resetpassword

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.apptolast.baselogin.di.LoginLibraryConfig
import com.apptolast.baselogin.domain.AuthRepository
import com.apptolast.baselogin.domain.model.AuthError
import com.apptolast.baselogin.domain.model.AuthResult
import com.apptolast.baselogin.presentation.util.AuthOperation
import com.apptolast.baselogin.util.ValidationError
import com.apptolast.baselogin.util.Validators
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * ViewModel for the Reset Password screen using MVI pattern.
 * Handles the business logic and exposes state and effects to the UI.
 */
class ResetPasswordViewModel(private val authRepository: AuthRepository, private val config: LoginLibraryConfig) :
    ViewModel() {

    private val _uiState = MutableStateFlow(ResetPasswordUiState())
    val uiState = _uiState.asStateFlow()

    private val _effect = MutableSharedFlow<ResetPasswordEffect>()
    val effect = _effect.asSharedFlow()

    private val operation = AuthOperation(
        scope = viewModelScope,
        setLoading = { loading -> _uiState.update { it.copy(isLoading = loading) } },
        onFailure = { _effect.emit(ResetPasswordEffect.ShowError(AuthError.Unknown())) },
    )

    /**
     * The single entry point for all user actions from the UI.
     */
    fun onAction(action: ResetPasswordAction) {
        when (action) {
            is ResetPasswordAction.NewPasswordChanged -> onNewPasswordChange(action.password)
            is ResetPasswordAction.ConfirmPasswordChanged -> onConfirmPasswordChange(action.confirmPassword)
            is ResetPasswordAction.ResetPasswordClicked -> onResetPasswordClicked()
        }
    }

    /**
     * Sets the password reset code obtained from the navigation arguments.
     * This remains separate as it's a one-time setup event from navigation, not a user action.
     */
    fun setResetCode(code: String) {
        _uiState.update { it.copy(resetCode = code) }
    }

    private fun onNewPasswordChange(password: String) {
        _uiState.update { it.copy(newPassword = password, passwordError = null) }
    }

    private fun onConfirmPasswordChange(confirmPassword: String) {
        _uiState.update { it.copy(confirmPassword = confirmPassword, confirmPasswordError = null) }
    }

    private fun onResetPasswordClicked() {
        val state = _uiState.value
        val (passwordError, confirmPasswordError) = validate(state)

        _uiState.update {
            it.copy(
                passwordError = passwordError,
                confirmPasswordError = confirmPasswordError,
            )
        }

        if (passwordError == null && confirmPasswordError == null) {
            operation.start {
                when (val result = authRepository.confirmPasswordReset(state.toPasswordResetData())) {
                    is AuthResult.PasswordResetSuccess -> {
                        _uiState.update { it.copy(isSuccess = true) }
                        _effect.emit(ResetPasswordEffect.NavigateToLogin)
                    }
                    is AuthResult.Failure -> {
                        _effect.emit(ResetPasswordEffect.ShowError(result.error))
                    }
                    else -> {
                        _effect.emit(ResetPasswordEffect.ShowError(AuthError.Unknown()))
                    }
                }
            }
        }
    }

    private fun validate(state: ResetPasswordUiState): Pair<ValidationError?, ValidationError?> {
        val passwordError: ValidationError? = when {
            state.newPassword.isBlank() -> ValidationError.PasswordEmpty
            !Validators.isValidPassword(
                password = state.newPassword,
                minLength = config.passwordPolicy.minLength,
                rejectBlank = config.passwordPolicy.rejectBlank,
            ) -> ValidationError.PasswordTooShort
            else -> null
        }

        val confirmPasswordError: ValidationError? = when {
            state.confirmPassword.isBlank() -> ValidationError.ConfirmPasswordEmpty
            state.newPassword != state.confirmPassword -> ValidationError.PasswordsDoNotMatch
            else -> null
        }

        return passwordError to confirmPasswordError
    }
}
