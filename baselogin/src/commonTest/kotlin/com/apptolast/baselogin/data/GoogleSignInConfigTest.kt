package com.apptolast.baselogin.data

import com.apptolast.baselogin.config.GoogleSignInConfig
import kotlin.test.Test
import kotlin.test.assertEquals

class GoogleSignInConfigTest {
    @Test
    fun `existing callers retain the bottom sheet flow`() {
        val config = GoogleSignInConfig(webClientId = "test-client")
        assertEquals(GoogleSignInConfig.AndroidFlow.BOTTOM_SHEET_FIRST, config.androidFlow)
    }

    @Test
    fun `copying an opted-in config preserves the button flow`() {
        val config = GoogleSignInConfig("test-client", null, GoogleSignInConfig.AndroidFlow.BUTTON)
        assertEquals(GoogleSignInConfig.AndroidFlow.BUTTON, config.copy(iosClientId = "test-ios").androidFlow)
    }
}
