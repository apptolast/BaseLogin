package com.apptolast.baselogin.data.firebase

import dev.gitlive.firebase.Firebase
import dev.gitlive.firebase.FirebaseNetworkException
import dev.gitlive.firebase.FirebaseTooManyRequestsException
import dev.gitlive.firebase.auth.ActionCodeSettings
import dev.gitlive.firebase.auth.AuthCredential
import dev.gitlive.firebase.auth.EmailAuthProvider
import dev.gitlive.firebase.auth.FirebaseAuth
import dev.gitlive.firebase.auth.FirebaseAuthException
import dev.gitlive.firebase.auth.FirebaseUser
import dev.gitlive.firebase.auth.GithubAuthProvider
import dev.gitlive.firebase.auth.GoogleAuthProvider
import dev.gitlive.firebase.auth.OAuthProvider
import dev.gitlive.firebase.auth.auth
import dev.gitlive.firebase.auth.code
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Thin adapter over the GitLive Firebase SDK. The **only** file in `commonMain` allowed to import
 * `dev.gitlive.firebase.auth.*`.
 *
 * Two invariants worth stating, because both have bitten this codebase before:
 *
 * 1. **Lazy resolution.** `Firebase.auth` throws if it is touched before `FirebaseApp` has been
 *    initialised, and Koin constructs this object while building the graph — well before the host
 *    app configures Firebase. Nothing may resolve the SDK in the constructor, hence [auth] being a
 *    getter rather than a field.
 * 2. **Every throwable becomes [FirebaseAuthFailure], carrying the original message and, when the
 *    SDK has one, the error code.** On Android the message is human text without the code, so the
 *    code is what classifies. Catching only `FirebaseAuthException` is not enough:
 *    `FirebaseNetworkException` and `FirebaseTooManyRequestsException` extend `FirebaseException`
 *    and are its *siblings*, not its subclasses, so they carry no code and get a synthetic one.
 */
class GitLiveFirebaseAuthGateway : FirebaseAuthGateway {

    private val auth: FirebaseAuth get() = Firebase.auth

    override val currentUser: FirebaseAuthUser?
        get() = auth.currentUser?.toFirebaseAuthUser()

    override val authStateChanged: Flow<FirebaseAuthUser?>
        get() = auth.authStateChanged.map { it?.toFirebaseAuthUser() }

    override suspend fun signIn(credential: FirebaseAuthCredential): FirebaseAuthUser = runGateway {
        val result = when (credential) {
            is FirebaseAuthCredential.EmailPassword ->
                auth.signInWithEmailAndPassword(credential.email, credential.password)
            else -> auth.signInWithCredential(credential.toSdkCredential())
        }
        result.user.requireUser("No user returned after sign in")
    }

    override suspend fun signUp(email: String, password: String): FirebaseAuthUser = runGateway {
        auth.createUserWithEmailAndPassword(email, password)
            .user
            .requireUser("No user returned after registration")
    }

    override suspend fun signOut() = runGateway { auth.signOut() }

    override suspend fun sendPasswordResetEmail(email: String) = runGateway { auth.sendPasswordResetEmail(email) }

    override suspend fun confirmPasswordReset(code: String, newPassword: String) =
        runGateway { auth.confirmPasswordReset(code, newPassword) }

    override suspend fun sendSignInLinkToEmail(email: String, continueUrl: String, iosBundleId: String?) = runGateway {
        val settings = ActionCodeSettings(url = continueUrl, canHandleCodeInApp = true, iOSBundleId = iosBundleId)
        auth.sendSignInLinkToEmail(email, settings)
    }

    override suspend fun signInWithEmailLink(email: String, link: String): FirebaseAuthUser = runGateway {
        auth.signInWithEmailLink(email, link)
            .user
            .requireUser("No user returned after magic link sign-in")
    }

    // ── Operations on the current user ────────────────────────────────────────

    override suspend fun getIdToken(forceRefresh: Boolean): String? =
        runGateway { auth.currentUser?.getIdToken(forceRefresh) }

    override suspend fun reloadCurrentUser() = runGateway { auth.currentUser?.reload() ?: Unit }

    override suspend fun updateDisplayName(displayName: String) =
        runGateway { requireCurrentUser().updateProfile(displayName = displayName) }

    override suspend fun updateEmail(newEmail: String) =
        runGateway { requireCurrentUser().verifyBeforeUpdateEmail(newEmail) }

    override suspend fun updatePassword(newPassword: String) =
        runGateway { requireCurrentUser().updatePassword(newPassword) }

    override suspend fun sendEmailVerification() = runGateway { requireCurrentUser().sendEmailVerification() }

    override suspend fun deleteCurrentUser() = runGateway { requireCurrentUser().delete() }

    override suspend fun reauthenticate(credential: FirebaseAuthCredential) =
        runGateway { requireCurrentUser().reauthenticate(credential.toSdkCredential()) }

    // ── Mapping ───────────────────────────────────────────────────────────────

    private fun FirebaseUser.toFirebaseAuthUser() = FirebaseAuthUser(
        uid = uid,
        email = email,
        displayName = displayName,
        photoUrl = freshestPhotoUrl(),
        isEmailVerified = isEmailVerified,
        providerIds = providerData.map { it.providerId },
    )

    /**
     * The photo the identity provider says TODAY, not the copy Firebase froze at account creation.
     *
     * Firebase seeds the top-level `photoURL` from the provider **once** and never follows later
     * changes (a new Google profile picture, for instance); `providerData` *is* refreshed on every
     * credential sign-in and on `reload()`. The synthetic `"firebase"` entry mirrors the frozen
     * top-level value, so only real provider entries count. Top-level stays as fallback — it is the
     * only source for email/password accounts, and the one `updateProfile` writes to.
     *
     * `displayName` deliberately keeps top-level precedence: [updateDisplayName] exists, so the
     * top-level name is user-managed and must not be clobbered by the provider's.
     */
    private fun FirebaseUser.freshestPhotoUrl(): String? = providerData.firstNotNullOfOrNull { info ->
        info.photoURL?.takeIf { info.providerId != AGGREGATE_PROVIDER_ID }
    } ?: photoURL

    private fun FirebaseUser?.requireUser(message: String): FirebaseAuthUser =
        this?.toFirebaseAuthUser() ?: throw FirebaseAuthFailure(message)

    private fun requireCurrentUser(): FirebaseUser =
        auth.currentUser ?: throw FirebaseAuthFailure("No authenticated user")

    private fun FirebaseAuthCredential.toSdkCredential(): AuthCredential = when (this) {
        is FirebaseAuthCredential.EmailPassword -> EmailAuthProvider.credential(email, password)
        is FirebaseAuthCredential.Google -> GoogleAuthProvider.credential(idToken, accessToken)
        is FirebaseAuthCredential.GitHub -> GithubAuthProvider.credential(token)
        is FirebaseAuthCredential.OAuth -> OAuthProvider.credential(
            providerId = providerId,
            accessToken = accessToken,
            idToken = idToken,
            rawNonce = rawNonce,
        )
    }

    /**
     * Funnels every SDK throwable into [FirebaseAuthFailure] **without touching the message**, and
     * with the error code the SDK knows: `FirebaseAuthException.code` (`ERROR_*` on Android, the
     * `FIRAuthErrorCode` number on iOS) or a synthetic one for the two sibling exceptions.
     */
    private inline fun <T> runGateway(block: () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: FirebaseAuthFailure) {
        throw e
    } catch (e: FirebaseAuthException) {
        throw FirebaseAuthFailure(e.message ?: DEFAULT_MESSAGE, e, e.code)
    } catch (e: FirebaseNetworkException) {
        throw FirebaseAuthFailure(e.message ?: DEFAULT_MESSAGE, e, NETWORK_REQUEST_FAILED)
    } catch (e: FirebaseTooManyRequestsException) {
        throw FirebaseAuthFailure(e.message ?: DEFAULT_MESSAGE, e, TOO_MANY_REQUESTS)
    } catch (e: Exception) {
        throw FirebaseAuthFailure(e.message ?: DEFAULT_MESSAGE, e, null)
    }

    private companion object {
        /** The synthetic aggregate entry Firebase adds to `providerData` — it mirrors the frozen
         *  top-level profile, so it never counts as a fresh provider source. */
        const val AGGREGATE_PROVIDER_ID = "firebase"

        const val DEFAULT_MESSAGE = "Authentication error"

        /** Synthetic codes for the exceptions that are siblings of `FirebaseAuthException`. */
        const val NETWORK_REQUEST_FAILED = "ERROR_NETWORK_REQUEST_FAILED"
        const val TOO_MANY_REQUESTS = "ERROR_TOO_MANY_REQUESTS"
    }
}
