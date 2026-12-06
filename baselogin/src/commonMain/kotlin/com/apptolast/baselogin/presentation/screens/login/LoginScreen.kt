package com.apptolast.baselogin.presentation.screens.login

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.apptolast.baselogin.domain.model.IdentityProvider
import com.apptolast.baselogin.presentation.screens.components.CustomSnackBar
import com.apptolast.baselogin.presentation.screens.components.DefaultAuthContainer
import com.apptolast.baselogin.presentation.slots.LoginScreenSlots
import com.apptolast.baselogin.presentation.slots.defaultslots.DefaultDivider
import com.apptolast.baselogin.presentation.util.toStringRes
import com.apptolast.baselogin.util.toStringRes
import kotlinx.coroutines.flow.collectLatest
import login.baselogin.generated.resources.Res
import login.baselogin.generated.resources.auth_cancel_sign_in
import login.baselogin.generated.resources.divider_or
import login.baselogin.generated.resources.login_screen_sign_in_button
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.ui.tooling.preview.Preview
import org.koin.compose.viewmodel.koinViewModel

/**
 * A composable function that represents the main entry point for the Login screen.
 * It connects the ViewModel to the UI content and handles MVI effects.
 *
 * @param viewModel The [LoginViewModel] instance for this screen.
 * @param loginSlots An instance of [LoginScreenSlots] to customize the UI components.
 * @param onNavigateToHome A callback invoked upon successful authentication.
 * @param onNavigateToRegister A callback to navigate to the registration screen.
 * @param onNavigateToResetPassword A callback to navigate to the reset password screen.
 */
@Composable
fun LoginScreen(
    viewModel: LoginViewModel = koinViewModel(),
    loginSlots: LoginScreenSlots = LoginScreenSlots(),
    onNavigateToHome: () -> Unit,
    onNavigateToRegister: () -> Unit,
    onNavigateToResetPassword: () -> Unit = {},
    onNavigateToPhoneAuth: () -> Unit = {},
    onNavigateToMagicLink: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsState()
    val snackBarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        viewModel.effect.collectLatest { effect ->
            when (effect) {
                is LoginEffect.NavigateToHome -> onNavigateToHome()
                is LoginEffect.NavigateToPhoneAuth -> onNavigateToPhoneAuth()
                is LoginEffect.NavigateToMagicLink -> onNavigateToMagicLink()
                is LoginEffect.ShowError -> {
                    snackBarHostState.showSnackbar(
                        message = getString(effect.error.toStringRes()),
                        withDismissAction = true,
                        duration = SnackbarDuration.Indefinite,
                    )
                }
            }
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = Color.Transparent,
        snackbarHost = {
            SnackbarHost(snackBarHostState) { snackBarData ->
                CustomSnackBar(
                    snackBarText = snackBarData.visuals.message,
                    onDismiss = { snackBarHostState.currentSnackbarData?.dismiss() },
                )
            }
        },
    ) { paddingValues ->
        LoginContent(
            slots = loginSlots,
            state = uiState,
            modifier = Modifier.padding(paddingValues).consumeWindowInsets(paddingValues),
            onAction = viewModel::onAction,
            onCancelSocial = viewModel::cancelSocialSignIn,
            onNavigateToRegister = onNavigateToRegister,
            onNavigateToForgotPassword = onNavigateToResetPassword,
        )
    }
}

/**
 * A private composable that defines the layout and UI of the Login screen.
 * It is stateless regarding business logic and receives all data and callbacks as parameters.
 *
 * @param slots The [LoginScreenSlots] instance defining the UI components.
 * @param state The current [LoginUiState] of the screen.
 * @param onAction A callback to send actions to the ViewModel.
 * @param onNavigateToRegister A callback to navigate to the registration screen.
 * @param onNavigateToForgotPassword A callback to navigate to the reset password screen.
 */
@Composable
private fun LoginContent(
    slots: LoginScreenSlots,
    state: LoginUiState,
    modifier: Modifier = Modifier,
    onAction: (LoginAction) -> Unit = {},
    onCancelSocial: () -> Unit = {},
    onNavigateToRegister: () -> Unit = {},
    onNavigateToForgotPassword: () -> Unit = {},
) {
    DefaultAuthContainer(modifier = modifier, verticalArrangement = slots.layoutVerticalArrangement) {
        slots.header()

        Spacer(modifier = Modifier.height(16.dp))

        slots.emailField(
            state.email,
            { onAction(LoginAction.EmailChanged(it)) },
            state.emailError?.let { stringResource(it.toStringRes()) },
            !state.isLoading,
        )

        Spacer(modifier = Modifier.height(8.dp))

        slots.passwordField(
            state.password,
            { onAction(LoginAction.PasswordChanged(it)) },
            state.passwordError?.let { stringResource(it.toStringRes()) },
            !state.isLoading,
        )

        slots.forgotPasswordLink(onNavigateToForgotPassword)

        Spacer(modifier = Modifier.height(16.dp))

        val isFormValid = state.email.isNotBlank() && state.password.isNotBlank()

        slots.submitButton(
            { onAction(LoginAction.SignInClicked) },
            state.isLoading,
            isFormValid && !state.isLoading,
            stringResource(Res.string.login_screen_sign_in_button),
        )

        if (slots.socialProviders != null && state.availableProviders.isNotEmpty()) {
            DefaultDivider(stringResource(Res.string.divider_or))
            slots.socialProviders.invoke(state.availableProviders, state.loadingProvider) { provider ->
                onAction(LoginAction.SocialSignInClicked(provider))
            }
            Spacer(Modifier.height(8.dp))
        }

        if (state.loadingProvider != null) {
            TextButton(onClick = onCancelSocial) { Text(stringResource(Res.string.auth_cancel_sign_in)) }
        }

        slots.registerLink(onNavigateToRegister)
    }
}

@Preview
@Composable
private fun LoginScreenPreview() {
    LoginContent(
        slots = LoginScreenSlots(),
        state = LoginUiState(
            email = "test@apptolast.com",
            password = "Password123",
            isLoading = false,
        ),
    )
}

@Preview
@Composable
private fun LoginScreenLoadingPreview() {
    LoginContent(
        slots = LoginScreenSlots(),
        state = LoginUiState(
            email = "test@apptolast.com",
            password = "Password123",
            isLoading = true,
        ),
    )
}

@Preview
@Composable
private fun LoginScreenSocialLoadingPreview() {
    LoginContent(
        slots = LoginScreenSlots(),
        state = LoginUiState(
            email = "test@apptolast.com",
            password = "Password123",
            loadingProvider = IdentityProvider.Google,
        ),
    )
}
