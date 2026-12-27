package com.apptolast.baselogin.presentation.util

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

/** Serializes screen operations and always releases their loading state. */
internal class AuthOperation(
    private val scope: CoroutineScope,
    private val setLoading: (Boolean) -> Unit,
    private val onFailure: suspend () -> Unit,
) {
    private var active: Any? = null

    fun start(block: suspend () -> Unit) {
        if (active != null) return
        val attempt = Any()
        active = attempt
        setLoading(true)
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onFailure()
            } finally {
                if (active === attempt) {
                    active = null
                    setLoading(false)
                }
            }
        }.invokeOnCompletion {
            // A scope cancelled before launch may never enter the coroutine body.
            if (active === attempt) {
                active = null
                setLoading(false)
            }
        }
    }
}
