package com.apptolast.baselogin.config

/**
 * Configuration for Google Sign-In.
 *
 * @property webClientId The OAuth 2.0 Web Client ID from Firebase/Google Cloud Console.
 *                       This is required for both Android and iOS to get an ID token.
 * @property iosClientId The iOS Client ID from Firebase/Google Cloud Console.
 *                       Only required for iOS platform.
 */
data class GoogleSignInConfig(val webClientId: String, val iosClientId: String?, val androidFlow: AndroidFlow) {
    constructor(webClientId: String, iosClientId: String? = null) :
        this(webClientId, iosClientId, AndroidFlow.BOTTOM_SHEET_FIRST)

    fun copy(webClientId: String = this.webClientId, iosClientId: String? = this.iosClientId): GoogleSignInConfig =
        GoogleSignInConfig(webClientId, iosClientId, androidFlow)

    /** Select [BUTTON] for an explicit Android Google sign-in button. iOS ignores this option. */
    enum class AndroidFlow {
        BOTTOM_SHEET_FIRST,
        BUTTON,
    }
}
