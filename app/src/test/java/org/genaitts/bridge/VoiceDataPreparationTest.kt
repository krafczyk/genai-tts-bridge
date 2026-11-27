/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceDataPreparationTest {
  private val target = DiagnosticVoice("en-us-x-star02-local", "en-US", false, true)
  private val ready = target.copy(notInstalled = false)

  @Test fun selectsExactOfflineVoiceOnceAndWaitsForItsDataFlagToClear() = runTest {
    var reads = 0
    val installer = FakeInstaller {
      catalog(if (++reads < 3) target else ready)
    }
    assertEquals("READY", prepareVoiceData(installer, "en-us-x-star02", "en-US", pollMillis = 10))
    assertEquals(listOf(target), installer.requests)
    assertEquals(3, reads)
    assertTrue(installer.closed)
  }

  @Test fun alreadyInstalledVoiceDoesNotTriggerAnotherLoad() = runTest {
    val installer = FakeInstaller { catalog(ready) }
    assertEquals("ALREADY_READY", prepareVoiceData(installer, "en-us-x-star02", "en-US"))
    assertTrue(installer.requests.isEmpty())
    assertTrue(installer.closed)
  }

  @Test fun missingRequestedVoiceCannotSubstituteAnInstalledOrdinaryVoice() = runTest {
    val installer = FakeInstaller { catalog(ready.copy(name = "en-us-x-iob-local")) }
    assertEquals("VOICE_NOT_FOUND", prepareVoiceData(installer, "en-us-x-star02", "en-US"))
    assertTrue(installer.requests.isEmpty())
    assertTrue(installer.closed)
  }

  @Test fun networkOrDifferentLocaleCandidatesCannotBeChosen() = runTest {
    val installer = FakeInstaller {
      catalog(target.copy(networkRequired = true), target.copy(locale = "en-GB"))
    }
    assertEquals("VOICE_NOT_FOUND", prepareVoiceData(installer, "en-us-x-star02", "en-US"))
    assertTrue(installer.requests.isEmpty())
  }

  @Test fun ambiguousOfflineMatchesAreRefusedInsteadOfTakingTheFirst() = runTest {
    val installer = FakeInstaller { catalog(target, target.copy(name = "en-us-x-star02")) }
    assertEquals("AMBIGUOUS_VOICE", prepareVoiceData(installer, "en-us-x-star02", "en-US"))
    assertTrue(installer.requests.isEmpty())
  }

  @Test fun selectionRejectionDoesNotWaitOrClaimInstallation() = runTest {
    val installer = FakeInstaller(acceptSelection = false) { catalog(target) }
    assertEquals("SELECTION_REJECTED", prepareVoiceData(installer, "en-us-x-star02", "en-US"))
    assertEquals(listOf(target), installer.requests)
    assertTrue(installer.closed)
  }

  @Test fun availableDefaultVoiceCannotMaskPendingTargetUntilTimeout() = runTest {
    val installer = FakeInstaller { catalog(target, ready.copy(name = "en-us-x-iob-local")) }
    assertEquals("TIMED_OUT", prepareVoiceData(
      installer, "en-us-x-star02", "en-US", timeoutMillis = 100, pollMillis = 10,
    ))
    assertEquals(listOf(target), installer.requests)
    assertTrue(installer.closed)
  }

  @Test fun changedVoiceDuringLoadingCannotBeReportedAsReady() = runTest {
    var reads = 0
    val installer = FakeInstaller {
      catalog(if (++reads == 1) target else ready.copy(name = "en-us-x-star04-local"))
    }
    assertEquals("VOICE_CHANGED_OR_MISSING", prepareVoiceData(
      installer, "en-us-x-star02", "en-US", pollMillis = 10,
    ))
    assertTrue(installer.closed)
  }

  @Test fun unreadableCatalogCannotBecomeAnInstallationSuccess() = runTest {
    val installer = FakeInstaller { EngineCatalog("INITIALIZATION_FAILED_-1") }
    assertEquals("CATALOG_UNAVAILABLE", prepareVoiceData(installer, "en-us-x-star02", "en-US"))
    assertTrue(installer.requests.isEmpty())
    assertTrue(installer.closed)
  }

  @Test fun providerExceptionMessageIsExcludedAndConnectionIsClosed() = runTest {
    val installer = FakeInstaller { throw IllegalStateException("private provider message") }
    val result = prepareVoiceData(installer, "en-us-x-star02", "en-US")
    assertEquals("PREPARATION_FAILED_IllegalStateException", result)
    assertFalse(result.contains("private provider message"))
    assertTrue(installer.closed)
  }

  @Test fun cancellationClosesConnectionWithoutClaimingReadiness() = runTest {
    val requested = CompletableDeferred<Unit>()
    val installer = FakeInstaller(onRequest = { requested.complete(Unit) }) { catalog(target) }
    val pending = async { prepareVoiceData(installer, "en-us-x-star02", "en-US") }
    requested.await()
    pending.cancelAndJoin()
    assertTrue(pending.isCancelled)
    assertTrue(installer.closed)
  }

  @Test fun callersTimeoutPropagatesAndClosesConnection() = runTest {
    val installer = FakeInstaller { catalog(target) }
    assertNull(withTimeoutOrNull(10) {
      prepareVoiceData(installer, "en-us-x-star02", "en-US", timeoutMillis = 100, pollMillis = 20)
    })
    assertTrue(installer.closed)
  }

  private fun catalog(vararg voices: DiagnosticVoice) = EngineCatalog("INITIALIZED", voices = voices.toList())

  private class FakeInstaller(
    private val acceptSelection: Boolean = true,
    private val onRequest: () -> Unit = {},
    private val reader: () -> EngineCatalog,
  ) : VoiceDataInstaller {
    val requests = mutableListOf<DiagnosticVoice>()
    var closed = false
    override suspend fun read(): EngineCatalog = reader()
    override suspend fun requestVoice(voice: DiagnosticVoice): Boolean {
      requests.add(voice)
      onRequest()
      return acceptSelection
    }
    override fun close() { closed = true }
  }
}
