package com.apptolast.baselogin.provider

import com.apptolast.baselogin.SocialTokenResult
import com.apptolast.baselogin.data.firebase.firebaseErrorCode
import com.apptolast.baselogin.platform.ActivityHolder
import com.apptolast.baselogin.util.Logger
import com.google.firebase.Firebase
import com.google.firebase.auth.OAuthProvider
import com.google.firebase.auth.auth
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Handles any Firebase OAuthProvider-based web sign-in flow on Android.
 *
 * Used for providers that don't have a native Android SDK (Apple, GitHub, Microsoft).
 * Firebase opens the OAuth page in a Chrome Custom Tab and handles the redirect.
 *
 * On success, the user is already signed in via Firebase. The function returns
 * [SocialTokenResult.PlatformHandled] so [FirebaseAuthProvider] knows to call refreshSession()
 * instead of creating a new credential.
 *
 * ## Required Firebase console setup
 * - Enable the provider (Apple / GitHub / Microsoft) in Firebase Auth.
 * - Add the SHA-1 / SHA-256 fingerprints for your Android app.
 * - For Apple: configure a Services ID and redirect URI in Apple Developer portal.
 * - For GitHub/Microsoft: add the OAuth app redirect URI from Firebase console.
 */
object WebOAuthProviderAndroid {

    /** The flow could not start because there is no Activity to open the browser from. */
    internal const val NO_ACTIVITY = "NO_ACTIVITY"

    suspend fun signIn(
        providerId: String,
        scopes: List<String> = emptyList(),
        customParams: Map<String, String> = emptyMap(),
    ): SocialTokenResult? {
        val activity = try {
            ActivityHolder.requireActivity()
        } catch (e: IllegalStateException) {
            Logger.w("WebOAuth", "Activity not available for $providerId OAuth flow.")
            // Not a cancellation: returning null here made the app look like the user had backed out.
            return SocialTokenResult.Failed(NO_ACTIVITY, "No active Activity for $providerId sign-in")
        }

        val provider = OAuthProvider.newBuilder(providerId).apply {
            setScopes(scopes)
            customParams.forEach { (key, value) -> addCustomParameter(key, value) }
        }.build()

        return suspendCancellableCoroutine { cont ->
            Firebase.auth
                .startActivityForSignInWithProvider(activity, provider)
                .addOnSuccessListener {
                    if (cont.isActive) cont.resume(SocialTokenResult.PlatformHandled)
                }
                .addOnFailureListener { e ->
                    val code = e.firebaseErrorCode()
                    Logger.w("WebOAuth", "$providerId sign-in failed: code=$code exception=${e::class.simpleName}")
                    // A real failure, not a cancellation: the user cancelling the Custom Tab also lands
                    // here (ERROR_WEB_CONTEXT_CANCELED) and the common mapper turns it into SignInCancelled.
                    if (cont.isActive) {
                        cont.resume(
                            SocialTokenResult.Failed(
                                code,
                                e.message ?: "$providerId sign-in failed",
                            ),
                        )
                    }
                }
                .addOnCanceledListener {
                    if (cont.isActive) cont.resume(null)
                }
        }
    }
}
