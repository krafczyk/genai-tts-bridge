/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GenAIBackendTest {
  @get:Rule val temporary = TemporaryFolder()
  private val voice = DiagnosticVoice("en-us-x-star02-local", "en-US", false, false)
  private val format = CaptureAudioFormat(24_000, 1, "pcm_s16le")

  @Test fun discoveryIsDynamicExactOfflineUsOnlyAndRejectsAmbiguity() {
    val voices = listOf(
      voice, voice.copy(name = "en-us-x-star99-local", notInstalled = true),
      voice.copy(name = "en-us-x-iob-local"), voice.copy(locale = "en-GB"),
      voice.copy(name = "en-us-x-star04-local", networkRequired = true),
      voice.copy(name = "en-us-x-star05-local"), voice.copy(name = "en-us-x-star05"),
    )
    assertEquals(listOf(BridgeVoice("en-us-x-star02"), BridgeVoice("en-us-x-star99", true)),
      bridgeVoices(EngineCatalog("INITIALIZED", voices = voices)))
    assertThrows(FileSynthesisFailure::class.java) { bridgeVoices(EngineCatalog("FAILED")) }
    assertThrows(FileSynthesisFailure::class.java) { bridgeVoices(EngineCatalog("INITIALIZED")) }
  }

  @Test fun googleBindingGuardRefusesBridgeDefaultOtherEnginesAndImplicitIntents() {
    val bridge = "org.genaitts.bridge"
    assertTrue(isGoogleTtsBinding(GOOGLE_TTS_PACKAGE, null))
    assertTrue(isGoogleTtsBinding(null, GOOGLE_TTS_PACKAGE))
    assertTrue(isGoogleTtsBinding(GOOGLE_TTS_PACKAGE, GOOGLE_TTS_PACKAGE))
    assertFalse(isGoogleTtsBinding(null, null))
    assertFalse(isGoogleTtsBinding(bridge, null))
    assertFalse(isGoogleTtsBinding(null, bridge))
    assertFalse(isGoogleTtsBinding(GOOGLE_TTS_PACKAGE, bridge))
    assertFalse(isGoogleTtsBinding(bridge, GOOGLE_TTS_PACKAGE))
    assertFalse(isGoogleTtsBinding("samsung.tts", null))
  }

  @Test fun completedStreamUsesExactVoiceAndRateAndDeletesItsTemporaryFile() = runBlocking {
    val folder = temporary.newFolder()
    val engine = FakeEngine()
    val backend = GenAIBackend({ engine }, folder)
    val events = backend.synthesize("private reader text", "en-us-x-star02", 1.6f).toList()
    assertEquals(listOf(voice), engine.selected)
    assertEquals(listOf(1.6f), engine.rates)
    assertEquals(FileSynthesisEvent.Done, events.last())
    assertTrue(engine.closed)
    assertTrue(folder.listFiles().orEmpty().isEmpty())
    assertFalse(folder.walkTopDown().any { it.name == "metadata.properties" })
  }

  @Test fun catalogAndRepeatedRequestsOwnIndependentConnections() = runBlocking {
    val engines = mutableListOf<FakeEngine>()
    val backend = GenAIBackend({ FakeEngine().also { engines.add(it) } }, temporary.newFolder())
    assertEquals(listOf(BridgeVoice("en-us-x-star02")), backend.voices())
    repeat(2) { backend.synthesize("test", "en-us-x-star02", 1f).toList() }
    assertEquals(3, engines.size)
    assertTrue(engines.all { it.closed })
    assertTrue(engines[0].selected.isEmpty())
  }

  @Test fun cancellationDeletesPartialProviderOutputAndClosesTheOwnedConnection() = runBlocking {
    for (failClose in listOf(false, true)) {
      val folder = temporary.newFolder()
      val entered = CompletableDeferred<Unit>()
      val engine = FakeEngine(waitForever = true, entered = entered, failClose = failClose)
      val backend = GenAIBackend({ engine }, folder)
      val job = launch { backend.synthesize("test", "en-us-x-star02", 1f).toList() }
      entered.await()
      assertTrue(folder.listFiles().orEmpty().any { it.name.startsWith("reader-") })
      job.cancelAndJoin()
      assertTrue(job.isCancelled)
      assertTrue(engine.closed)
      assertTrue(folder.listFiles().orEmpty().isEmpty())
    }
  }

  @Test fun rejectedRateNeverQueuesAndStillClosesTheConnection() = runBlocking {
    val folder = temporary.newFolder()
    val engine = FakeEngine(acceptRate = false)
    try {
      GenAIBackend({ engine }, folder).synthesize("test", "en-us-x-star02", 2f).toList()
      error("Expected rejection")
    } catch (error: FileSynthesisFailure) {
      assertEquals("speech_rate_rejected", error.result)
    }
    assertTrue(engine.closed)
    assertFalse(engine.queued)
    assertTrue(folder.listFiles().orEmpty().isEmpty())
  }

  @Test fun providerExceptionDeletesPartialOutput() = runBlocking {
    val folder = temporary.newFolder()
    val engine = FakeEngine(failStream = true, failClose = true)
    try {
      GenAIBackend({ engine }, folder).synthesize("test", "en-us-x-star02", 1f).toList()
      error("Expected failure")
    } catch (error: IllegalStateException) {
      assertEquals("private provider message", error.message)
      assertTrue(error.suppressed.single() is IOException)
      assertTrue(engine.closed)
      assertTrue(folder.listFiles().orEmpty().isEmpty())
    }
  }

  @Test fun missingProviderFileDoesNotCompleteAndOrphanCleanupIsScoped() = runBlocking {
    val folder = temporary.newFolder()
    val backend = GenAIBackend({ FakeEngine(emptyFile = true) }, folder)
    try {
      backend.synthesize("test", "en-us-x-star02", 1f).toList()
      error("Expected missing file failure")
    } catch (error: FileSynthesisFailure) {
      assertEquals("incomplete_file_synthesis", error.result)
    }
    File(folder, "reader-old.wav").writeBytes(byteArrayOf(1))
    File(folder, "reader-buffer-old.pcm").writeBytes(byteArrayOf(1))
    val other = File(folder, "other.wav").apply { writeBytes(byteArrayOf(1)) }
    val otherPcm = File(folder, "other.pcm").apply { writeBytes(byteArrayOf(1)) }
    backend.clearOrphans()
    assertFalse(File(folder, "reader-old.wav").exists())
    assertFalse(File(folder, "reader-buffer-old.pcm").exists())
    assertTrue(other.exists())
    assertTrue(otherPcm.exists())
  }

  @Test fun unavailableStorageClosesProviderWithoutQueuing() = runBlocking {
    val file = temporary.newFile()
    val engine = FakeEngine()
    try {
      GenAIBackend({ engine }, file).synthesize("test", "en-us-x-star02", 1f).toList()
      error("Expected storage failure")
    } catch (_: IOException) {
      assertTrue(engine.closed)
      assertFalse(engine.queued)
    }
  }

  private inner class FakeEngine(
    private val acceptRate: Boolean = true,
    private val waitForever: Boolean = false,
    private val entered: CompletableDeferred<Unit>? = null,
    private val failStream: Boolean = false,
    private val emptyFile: Boolean = false,
    private val failClose: Boolean = false,
  ) : FileSynthesisEngine {
    val selected = mutableListOf<DiagnosticVoice>()
    val rates = mutableListOf<Float>()
    var closed = false
    var queued = false
    override suspend fun read() = EngineCatalog("INITIALIZED", voices = listOf(voice))
    override suspend fun requestVoice(voice: DiagnosticVoice): Boolean { selected.add(voice); return true }
    override suspend fun requestSpeechRate(rate: Float): Boolean { rates.add(rate); return acceptRate }
    override fun synthesizeToFile(text: String, destination: File) = flow {
      queued = true
      if (!emptyFile) destination.writeBytes(byteArrayOf(1, 2))
      entered?.complete(Unit)
      emit(FileSynthesisEvent.Format(format))
      emit(FileSynthesisEvent.Audio(byteArrayOf(1, 2)))
      if (waitForever) awaitCancellation()
      if (failStream) error("private provider message")
      emit(FileSynthesisEvent.Done)
    }
    override fun close() {
      closed = true
      if (failClose) throw IOException("Provider close failed")
    }
  }
}
