package com.apptolast.baselogin.data

import com.apptolast.baselogin.util.SHOW_UP_MS
import com.apptolast.baselogin.util.Watched
import com.apptolast.baselogin.util.awaitShown
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class ShownWatchTest {

    @Test
    fun `015 a window that never takes the focus is given up after the wait`() = runTest {
        var cancelled = false
        val pending = async {
            awaitShown(appHasFocus = { true }) {
                try {
                    awaitCancellation()
                } finally {
                    cancelled = true
                }
            }
        }
        advanceTimeBy(SHOW_UP_MS - 1)
        runCurrent()
        assertTrue(pending.isActive)
        advanceTimeBy(2)
        runCurrent()
        assertEquals(Watched.NeverShown, pending.await())
        assertTrue(cancelled)
    }

    @Test
    fun `015 once the window has the focus the user may take as long as they like`() = runTest {
        var focus = true
        val answer = CompletableDeferred<String>()
        val pending = async { awaitShown(appHasFocus = { focus }) { answer.await() } }
        advanceTimeBy(600)
        focus = false
        advanceTimeBy(600)
        focus = true // back to the app: the account was chosen, the token is on its way
        advanceTimeBy(SHOW_UP_MS * 10)
        runCurrent()
        assertTrue(pending.isActive)
        answer.complete("token")
        assertEquals(Watched.Answered("token"), pending.await())
    }

    @Test
    fun `015 a quick answer is passed through untouched`() = runTest {
        assertEquals(
            Watched.Answered(7),
            awaitShown(appHasFocus = { true }) {
                delay(300)
                7
            },
        )
    }

    @Test
    fun `015 a failure of the request is not hidden`() = runTest {
        assertFailsWith<IllegalStateException> { awaitShown(appHasFocus = { true }) { error("boom") } }
    }
}
