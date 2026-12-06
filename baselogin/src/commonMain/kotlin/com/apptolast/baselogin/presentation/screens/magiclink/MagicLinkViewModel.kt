package com.apptolast.baselogin.presentation.screens.magiclink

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

class MagicLinkViewModel(private val authRepository: AuthRepository) : ViewModel() {

    private val _uiState = MutableStateFlow(MagicLinkUiState())
    val uiState = _uiState.asStateFlow()

    private val _effect = MutableSharedFlow<MagicLinkEffect>()
    val effect = _effect.asSharedFlow()

    private val operation = AuthOperation(
        scope = viewModelScope,
        setLoading = { loading -> _uiState.update { it.copy(isLoading = loading) } },
        onFailure = { _effect.emit(MagicLinkEffect.ShowError(AuthError.Unknown())) },
    )

    fun onAction(action: MagicLinkAction) {
        when (action) {
            is MagicLinkAction.EmailChanged -> _uiState.update {
                it.copy(email = action.email, emailError = null)
            }
            is MagicLinkAction.SendLinkClicked -> onSendLink()
        }
    }

    private fun onSendLink() {
        val email = _uiState.value.email.trim()

        val emailError: ValidationError? = when {
            email.isBlank() -> ValidationError.EmailEmpty
            !Validators.isValidEmail(email) -> ValidationError.EmailInvalid
            else -> null
        }

        if (emailError != null) {
            _uiState.update { it.copy(emailError = emailError) }
            return
        }

        operation.start {
            when (val result = authRepository.sendMagicLink(email)) {
                is AuthResult.MagicLinkSent -> {
                    _uiState.update { it.copy(isLinkSent = true) }
                }
                is AuthResult.Failure -> {
                    _effect.emit(MagicLinkEffect.ShowError(result.error))
                }
                else -> {
                    _effect.emit(MagicLinkEffect.ShowError(AuthError.Unknown()))
                }
            }
        }
    }
}
