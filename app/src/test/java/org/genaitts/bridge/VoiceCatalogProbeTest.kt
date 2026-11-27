/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCatalogProbeTest {
  @Test fun closesConnectionAfterSuccessfulInspection() = runTest {
    val expected = EngineCatalog("INITIALIZED", voices = emptyList())
    val probe = FakeProbe { expected }
    assertSame(expected, collectVoiceCatalog(probe))
    assertTrue(probe.closed)
  }

  @Test fun exceptionsProduceTextFreeFailureStatusAndCloseConnection() = runTest {
    val probe = FakeProbe { throw IllegalStateException("private provider exception message") }
    val result = collectVoiceCatalog(probe)
    assertEquals("PROBE_FAILED_IllegalStateException", result.status)
    assertFalse(result.toString().contains("private provider exception message"))
    assertTrue(probe.closed)
  }

  @Test fun initializationTimeoutClosesConnectionAndLeavesCatalogUnknown() = runTest {
    val probe = FakeProbe { awaitCancellation() }
    val result = collectVoiceCatalog(probe, timeoutMillis = 100)
    assertEquals("TIMED_OUT", result.status)
    assertNull(result.voices)
    assertTrue(probe.closed)
  }

  @Test fun cancellationClosesConnectionAndDoesNotReturnAReport() = runTest {
    val started = CompletableDeferred<Unit>()
    val probe = FakeProbe {
      started.complete(Unit)
      awaitCancellation()
    }
    val pending = async { collectVoiceCatalog(probe) }
    started.await()
    pending.cancelAndJoin()
    assertTrue(pending.isCancelled)
    assertTrue(probe.closed)
  }

  @Test fun callersShorterTimeoutIsNotMistakenForProbeTimeout() = runTest {
    val probe = FakeProbe { awaitCancellation() }
    val result = withTimeoutOrNull(10) { collectVoiceCatalog(probe, timeoutMillis = 100) }
    assertNull(result)
    assertTrue(probe.closed)
  }

  @Test(expected = IOException::class)
  fun closeFailurePropagatesInsteadOfClaimingSuccessfulCleanup() = runTest {
    collectVoiceCatalog(object : VoiceCatalogProbe {
      override suspend fun read() = EngineCatalog("INITIALIZED", voices = emptyList())
      override fun close() { throw IOException("close failed") }
    })
  }

  private class FakeProbe(private val reader: suspend () -> EngineCatalog) : VoiceCatalogProbe {
    var closed = false
    override suspend fun read(): EngineCatalog = reader()
    override fun close() { closed = true }
  }
}
