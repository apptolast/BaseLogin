package com.apptolast.baselogin.presentation.screens.forgotpassword

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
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
import kotlinx.coroutines.launch

/**
 * ViewModel for the Forgot Password screen using MVI pattern.
 * Handles business logic and exposes state and effects to the UI.
 */
class ForgotPasswordViewModel(private val authRepository: AuthRepository) : ViewModel() {

    private val _uiState = MutableStateFlow(ForgotPasswordUiState())
    val uiState = _uiState.asStateFlow()

    private val _effect = MutableSharedFlow<ForgotPasswordEffect>()
    val effect = _effect.asSharedFlow()

    private val operation = AuthOperation(
        scope = viewModelScope,
        setLoading = { loading -> _uiState.update { it.copy(isLoading = loading) } },
        onFailure = { _effect.emit(ForgotPasswordEffect.ShowError(AuthError.Unknown())) },
    )

    /**
     * The single entry point for all user actions from the UI.
     */
    fun onAction(action: ForgotPasswordAction) {
        when (action) {
            is ForgotPasswordAction.EmailChanged -> onEmailChange(action.email)
            is ForgotPasswordAction.SendResetEmailClicked -> onSendResetEmailClicked()
            is ForgotPasswordAction.SuccessDismissed -> viewModelScope.launch {
                _effect.emit(ForgotPasswordEffect.NavigateBack)
            }
        }
    }

    private fun onEmailChange(email: String) {
        _uiState.update { it.copy(email = email, emailError = null) }
    }

    private fun onSendResetEmailClicked() {
        val state = _uiState.value
        val emailError = validate(state)

        _uiState.update { it.copy(emailError = emailError) }

        if (emailError == null) {
            operation.start {
                when (val result = authRepository.sendPasswordResetEmail(state.email)) {
                    is AuthResult.PasswordResetSent -> {
                        _uiState.update { it.copy(isSuccess = true) }
                    }
                    is AuthResult.Failure -> {
                        _effect.emit(ForgotPasswordEffect.ShowError(result.error))
                    }
                    else -> {
                        _effect.emit(ForgotPasswordEffect.ShowError(AuthError.Unknown()))
                    }
                }
            }
        }
    }

    private fun validate(state: ForgotPasswordUiState): ValidationError? = when {
        state.email.isBlank() -> ValidationError.EmailEmpty
        !Validators.isValidEmail(state.email) -> ValidationError.EmailInvalid
        else -> null
    }
}
