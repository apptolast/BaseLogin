package com.apptolast.baselogin.util

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What happened to a request whose window had to show up (spec 015). */
internal sealed interface Watched<out T> {
    data class Answered<T>(val value: T) : Watched<T>

    /** The window never took the focus: on some phones Play Services' chooser dies as it opens. */
    data object NeverShown : Watched<Nothing>
}

/**
 * Runs [request], which must open a window of another app (Google's account sheet or dialog), and
 * gives up on it if that window never shows up.
 *
 * Measured on a Xiaomi with Android 17 and 12 Google accounts: `CredentialChooserActivity` dies while
 * starting, `getCredential` never returns, and the focus never leaves the app. A window that is alive
 * takes the focus, so "the app still has the focus after [showUpMs]" means nobody will answer.
 * Once the focus has left, the request is never cut: the user may take as long as they like.
 *
 * @param appHasFocus whether a window of the app has the input focus right now.
 */
internal suspend fun <T> awaitShown(
    appHasFocus: () -> Boolean,
    showUpMs: Long = SHOW_UP_MS,
    pollMs: Long = POLL_MS,
    request: suspend () -> T,
): Watched<T> = coroutineScope {
    var gaveUp = false
    val work = async { request() }
    val watch = launch {
        var waited = 0L
        while (waited < showUpMs) {
            delay(pollMs)
            waited += pollMs
            if (!appHasFocus()) return@launch
        }
        gaveUp = true
        work.cancel()
    }
    try {
        Watched.Answered(work.await())
    } catch (e: CancellationException) {
        if (gaveUp) Watched.NeverShown else throw e
    } finally {
        watch.cancel()
    }
}

/** A slow Play Services answers in well under a second; a cold one, in two or three. */
internal const val SHOW_UP_MS = 5_000L
private const val POLL_MS = 250L
