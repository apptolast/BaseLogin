package com.apptolast.baselogin.presentation.util

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class AuthOperationTest {
    @Test
    fun `AUTH-RESILIENCE-001 failure releases loading and permits retry`() = runTest {
        var loading = false
        var errors = 0
        val operation = AuthOperation(this, { loading = it }, { errors++ })
        operation.start { error("private") }
        assertFalse(loading)
        assertEquals(1, errors)
        operation.start { }
        assertFalse(loading)
    }

    @Test
    fun `AUTH-RESILIENCE-001 concurrent attempts are ignored until completion`() = runTest {
        var loading = false
        var calls = 0
        val pending = CompletableDeferred<Unit>()
        val operation = AuthOperation(this, { loading = it }, { error("unexpected failure") })
        operation.start {
            calls++
            pending.await()
        }
        operation.start { calls++ }
        assertTrue(loading)
        assertEquals(1, calls)
        pending.complete(Unit)
        runCurrent()
        assertFalse(loading)
        operation.start { calls++ }
        assertEquals(2, calls)
    }

    @Test
    fun `AUTH-RESILIENCE-001 cancellation releases loading without error`() = runTest {
        var loading = false
        var errors = 0
        val job = Job()
        val operation = AuthOperation(CoroutineScope(coroutineContext + job), { loading = it }, { errors++ })
        operation.start { CompletableDeferred<Unit>().await() }
        assertTrue(loading)
        job.cancel()
        runCurrent()
        assertFalse(loading)
        assertEquals(0, errors)
    }
}
