package com.popcorntime.android.data.api

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondError
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class ServerRotationTest {

    private val rotation = ServerRotation(listOf("a", "b", "c"))

    /** The queue order, seen by failing everywhere; that leaves the order as it was. */
    private suspend fun order(): List<String> {
        val seen = mutableListOf<String>()
        runCatching { rotation.withRotation<Unit> { seen += it; throw IOException() } }
        return seen
    }

    @Test
    fun `a failed server goes to the back and the working one to the front`() = runTest {
        val (first, second, third) = order()
        rotation.withRotation { if (it == first) throw IOException() }
        assertEquals(listOf(second, third, first), order())
    }

    @Test
    fun `cancelling is not a server failure`() = runTest {
        val (first, second, third) = order()
        val reachedSecond = CompletableDeferred<Unit>()
        val tried = mutableListOf<String>()
        val job = launch {
            rotation.withRotation<Unit> {
                tried += it
                if (it == first) throw IOException()
                reachedSecond.complete(Unit)
                awaitCancellation()
            }
        }
        reachedSecond.await()
        job.cancel()
        job.join()

        assertTrue(job.isCancelled)
        assertEquals(listOf(first, second), tried)
        assertEquals(listOf(second, third, first), order())
    }

    @Test
    fun `a timeout inside the request moves on to the next server`() = runTest {
        val (first, second) = order()
        val answeredBy = rotation.withRotation { base ->
            if (base == first) withTimeout(100) { awaitCancellation() }
            base
        }
        assertEquals(second, answeredBy)
        assertEquals(first, order().last())
    }

    @Test
    fun `timeouts everywhere are an ordinary failure, not a cancellation`() = runTest {
        val error = runCatching {
            rotation.withRotation<Unit> { withTimeout(100) { awaitCancellation() } }
        }.exceptionOrNull()
        assertTrue("$error", error is IOException)
    }

    private suspend fun notFound() = ClientRequestException(
        HttpClient(MockEngine { respondError(HttpStatusCode.NotFound) }).get("http://mirror/"), "",
    )

    @Test
    fun `another server's 404 does not hide that the working one is down`() = runTest {
        rotation.withRotation { if (it != "a") throw IOException() }
        val notFound = notFound()
        val error = runCatching {
            rotation.withRotation<Unit> { throw if (it == "a") IOException("down") else notFound }
        }.exceptionOrNull()
        assertEquals("down", error?.message)
    }

    @Test
    fun `a 404 from the server that last worked is reported`() = runTest {
        rotation.withRotation { if (it != "b") throw IOException() }
        val notFound = notFound()
        val error = runCatching {
            rotation.withRotation<Unit> { throw if (it == "b") notFound else IOException("down") }
        }.exceptionOrNull()
        assertEquals(true, error?.isNotFound())
    }
}
