package com.apptolast.baselogin.provider

import android.app.Activity
import android.content.Context
import android.os.Build
import android.view.inspector.WindowInspector
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetCredentialResponse
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.apptolast.baselogin.SocialTokenResult
import com.apptolast.baselogin.config.GoogleSignInConfig
import com.apptolast.baselogin.platform.ActivityHolder
import com.apptolast.baselogin.util.Logger
import com.apptolast.baselogin.util.Watched
import com.apptolast.baselogin.util.awaitShown
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential

/**
 * Android implementation of Google Sign-In using Credential Manager API.
 *
 * With [GoogleSignInConfig.AndroidFlow.BUTTON], open Google Sign-In directly.
 * The default strategy preserves the existing bottom sheet and fallback:
 * 1. Try [GetGoogleIdOption] (bottom-sheet picker) — fast path for accounts already on device.
 * 2. On [NoCredentialException] fall back to [GetSignInWithGoogleOption] — full-screen Google
 *    Sign-In UI that works even when no Google account is configured on the device (emulators,
 *    fresh setups, etc.).
 * 3. If Google's windows cannot open at all, sign in in a browser tab through Firebase
 *    ([GoogleSignInConfig.androidWebFallback], spec 015).
 *
 * Every window is watched ([awaitShown]): on some phones Play Services' account chooser dies while
 * starting and `getCredential` never returns. Without the watch the app would wait forever.
 *
 * @property config The Google Sign-In configuration containing the web client ID.
 * @property context The Android application context.
 */
class GoogleSignInProviderAndroid(private val config: GoogleSignInConfig, private val context: Context) {
    private val credentialManager: CredentialManager by lazy {
        CredentialManager.create(context)
    }

    /**
     * Initiates the Google Sign-In flow and returns the ID token, or null if cancelled/failed.
     *
     * Kept for source compatibility; the library itself uses [signInForToken], which does not
     * collapse a failure into a cancellation.
     */
    suspend fun signIn(): String? = (signInForToken() as? SocialTokenResult.Token)?.value

    /**
     * Same flow as [signIn], but tells a cancellation (`null`) apart from a real failure
     * ([SocialTokenResult.Failed]) so a misconfigured Google sign-in is not silenced.
     *
     * Only [GetCredentialCancellationException] is a cancellation. A [NoCredentialException] is a
     * reason to try the full-screen fallback in the first pass. In the button flow it is returned
     * as a failure because the provider did not return a credential.
     */
    internal suspend fun signInForToken(): SocialTokenResult? {
        val activity = ActivityHolder.getCurrentActivity()
        if (activity == null || activity.isFinishing || activity.isDestroyed) {
            Logger.w("GoogleSignIn", "No active Activity for sign-in")
            return SocialTokenResult.Failed(code = null, message = "No active Activity for Google Sign-In")
        }
        if (config.androidFlow == GoogleSignInConfig.AndroidFlow.BUTTON) {
            Logger.d("GoogleSignIn", "Starting explicit Google button flow")
        } else {
            // Pass 1: bottom-sheet picker (requires an existing Google account on device)
            when (val picker = watched(activity) { tryGetGoogleIdOption(activity) }) {
                Watched.NeverShown -> Logger.w("GoogleSignIn", "Account sheet never showed up, trying the dialog")
                is Watched.Answered -> when (val outcome = picker.value) {
                    PickerOutcome.Cancelled -> return null
                    is PickerOutcome.Token -> return SocialTokenResult.Token(outcome.idToken)
                    PickerOutcome.TryFallback -> Unit
                }
            }
        }

        // Pass 2: full-screen Google Sign-In UI (works on emulators / fresh devices)
        val dialog = when (val answer = watched(activity) { trySignInWithGoogleOption(activity) }) {
            Watched.NeverShown -> {
                Logger.w("GoogleSignIn", "Sign in with Google dialog never showed up")
                SocialTokenResult.Failed(code = GOOGLE_UI_UNAVAILABLE, message = "Google's sign-in window did not open")
            }
            is Watched.Answered -> answer.value
        }
        if (dialog !is SocialTokenResult.Failed || !config.androidWebFallback) return dialog

        // Pass 3: Google's windows cannot open here; Firebase signs in with Google in a browser tab.
        Logger.w("GoogleSignIn", "Google's windows failed (${dialog.code}), signing in through the browser")
        return when (val web = WebOAuthProviderAndroid.signIn(providerId = GOOGLE_PROVIDER_ID)) {
            // The browser could not even start: what the user needs to know is still that Google failed.
            is SocialTokenResult.Failed -> if (web.code == WebOAuthProviderAndroid.NO_ACTIVITY) dialog else web
            else -> web
        }
    }

    private suspend fun <T> watched(activity: Activity, request: suspend () -> T): Watched<T> =
        awaitShown(appHasFocus = { appHasFocus(activity) }, request = request)

    /** Whether a window of this app (the activity, or a dialog or sheet of its own) has the focus. */
    private fun appHasFocus(activity: Activity): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            WindowInspector.getGlobalWindowViews().any { it.hasWindowFocus() }
        } else {
            activity.hasWindowFocus()
        }

    private suspend fun tryGetGoogleIdOption(activity: android.app.Activity): PickerOutcome = try {
        val option = GetGoogleIdOption.Builder()
            .setServerClientId(config.webClientId)
            .setFilterByAuthorizedAccounts(false)
            .setAutoSelectEnabled(false)
            .build()

        val request = GetCredentialRequest.Builder()
            .addCredentialOption(option)
            .build()

        val result = credentialManager.getCredential(context = activity, request = request)
        handleSignInResult(result)?.let { PickerOutcome.Token(it) } ?: PickerOutcome.TryFallback
    } catch (e: GetCredentialCancellationException) {
        Logger.d("GoogleSignIn", "Sign-In cancelled by user")
        PickerOutcome.Cancelled
    } catch (e: NoCredentialException) {
        Logger.w("GoogleSignIn", "No credentials for GetGoogleIdOption, trying fallback")
        PickerOutcome.TryFallback
    } catch (e: GetCredentialException) {
        Logger.w("GoogleSignIn", "GetGoogleIdOption failed, trying fallback: ${e::class.simpleName}")
        PickerOutcome.TryFallback
    }

    private suspend fun trySignInWithGoogleOption(activity: android.app.Activity): SocialTokenResult? = try {
        val option = GetSignInWithGoogleOption.Builder(config.webClientId).build()

        val request = GetCredentialRequest.Builder()
            .addCredentialOption(option)
            .build()

        val result = credentialManager.getCredential(context = activity, request = request)
        handleSignInResult(result)?.let { SocialTokenResult.Token(it) }
            ?: SocialTokenResult.Failed(code = null, message = "Google Sign-In returned no ID token")
    } catch (e: GetCredentialCancellationException) {
        Logger.d("GoogleSignIn", "Sign-In cancelled by user")
        null
    } catch (e: GetCredentialException) {
        // Includes NoCredentialException: after the full-screen fallback it is not a cancellation.
        Logger.w("GoogleSignIn", "Sign-In failed: ${e::class.simpleName}")
        SocialTokenResult.Failed(code = e.type, message = e.message ?: "Google Sign-In failed")
    } catch (e: IllegalStateException) {
        Logger.w("GoogleSignIn", "Sign-In failed: ${e::class.simpleName}")
        SocialTokenResult.Failed(code = null, message = e.message ?: "Google Sign-In failed")
    }

    private fun handleSignInResult(result: GetCredentialResponse): String? {
        val credential = result.credential
        return when (credential) {
            is CustomCredential -> {
                if (credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    GoogleIdTokenCredential.createFrom(credential.data).idToken
                } else {
                    Logger.w("GoogleSignIn", "Unexpected credential type: ${credential.type}")
                    null
                }
            }
            else -> {
                Logger.w("GoogleSignIn", "Unexpected credential class: ${credential.javaClass.name}")
                null
            }
        }
    }

    private companion object {
        const val GOOGLE_PROVIDER_ID = "google.com"

        /** Google's windows never opened, or failed to: classified by the common mapper. */
        const val GOOGLE_UI_UNAVAILABLE = "GOOGLE_UI_UNAVAILABLE"
    }

    /** What the first pass (bottom-sheet picker) leaves for the flow to do next. */
    private sealed interface PickerOutcome {
        data class Token(val idToken: String) : PickerOutcome
        data object Cancelled : PickerOutcome
        data object TryFallback : PickerOutcome
    }
}
