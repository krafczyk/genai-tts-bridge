/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import java.io.File
import java.io.IOException
import java.util.Properties
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class FileSynthesisExperimentTest {
  @get:Rule val temporary = TemporaryFolder()
  private val voice = DiagnosticVoice("en-us-x-star02-local", "en-US", false, true)
  private val format = CaptureAudioFormat(24_000, 1, "pcm_s16le")
  private val audio = byteArrayOf(1, 2, 3, 4)
  private val complete = listOf(
    FileSynthesisEvent.Format(format), FileSynthesisEvent.Audio(audio), FileSynthesisEvent.Done,
  )

  @Test fun exactVoiceWithStaleMissingDataFlagCanCompleteWithReportedFormatAndBothOutputs() = runTest {
    val directory = temporary.newFolder()
    val engine = FakeEngine()
    assertEquals(format, runFileSynthesisExperiment(engine, directory, "en-us-x-star02", "en-US", "private input"))
    assertEquals(listOf(voice), engine.selected)
    assertTrue(engine.closed)
    val metadata = metadata(directory)
    assertEquals("completed", metadata.getProperty("outcome"))
    assertEquals("android_synthesize_to_file", metadata.getProperty("source"))
    assertEquals(voice.name, metadata.getProperty("platform_voice"))
    assertEquals("24000", metadata.getProperty("sample_rate_hz"))
    assertEquals("1", metadata.getProperty("channels"))
    assertEquals("pcm_s16le", metadata.getProperty("encoding"))
    assertEquals("8", metadata.getProperty("synthesis_file_bytes"))
    assertEquals("1.0", metadata.getProperty("requested_speech_rate"))
    assertArrayEquals(audio, File(directory, "audio.bin").readBytes())
    assertFalse(File(directory, "metadata.properties").readText().contains("private input"))
  }

  @Test fun eachComparisonRateIsSetBeforeQueuingAndRecordedWithoutChangingPcm() = runTest {
    for (rate in listOf(0.9f, 1.0f, 1.2f, 1.4f, 1.6f, 2.0f)) {
      val directory = temporary.newFolder()
      val engine = FakeEngine()
      runFileSynthesisExperiment(engine, directory, "en-us-x-star02", "en-US", "test", speechRate = rate)
      assertEquals(listOf("read", "voice", "rate", "synthesis"), engine.calls)
      assertEquals(listOf(rate), engine.requestedRates)
      assertEquals(rate.toString(), metadata(directory).getProperty("requested_speech_rate"))
      val events = File(directory, "events.tsv").readText()
      assertTrue(events.indexOf("EXACT_VOICE_SELECTED") < events.indexOf("SPEECH_RATE_ACCEPTED_$rate"))
      assertTrue(events.indexOf("SPEECH_RATE_ACCEPTED_$rate") < events.indexOf("FORMAT_"))
      assertArrayEquals(audio, File(directory, "audio.bin").readBytes())
      assertEquals("completed", metadata(directory).getProperty("outcome"))
    }
  }

  @Test fun invalidRatesFailWithoutContactingTheProvider() = runTest {
    for (rate in listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 0.49f, 2.01f)) {
      val directory = temporary.newFolder()
      val engine = FakeEngine()
      assertEquals("invalid_speech_rate", failure(engine, directory, speechRate = rate).result)
      assertTrue(engine.calls.isEmpty())
      assertTrue(engine.closed)
      assertEquals("invalid_speech_rate", metadata(directory).getProperty("outcome"))
    }
  }

  @Test fun rejectedRateCannotQueueSpeechOrSilentlyUseNormalSpeed() = runTest {
    val directory = temporary.newFolder()
    val engine = FakeEngine(acceptRate = false)
    assertEquals("speech_rate_rejected", failure(engine, directory, speechRate = 1.2f).result)
    assertEquals(listOf(1.2f), engine.requestedRates)
    assertFalse(engine.queued)
    assertTrue(engine.closed)
    assertEquals("1.2", metadata(directory).getProperty("requested_speech_rate"))
    assertEquals("speech_rate_rejected", metadata(directory).getProperty("outcome"))
    assertFalse(File(directory, "events.tsv").readText().contains("SPEECH_RATE_ACCEPTED"))
  }

  @Test fun rateSetterExceptionRetainsFailedCaptureWithoutProviderMessage() = runTest {
    val directory = temporary.newFolder()
    val engine = FakeEngine(rateFailure = IOException("private rate error"))
    try {
      runFileSynthesisExperiment(engine, directory, "en-us-x-star02", "en-US", "test", speechRate = 0.9f)
      error("Expected rate failure")
    } catch (_: IOException) {
      assertTrue(engine.closed)
      assertFalse(engine.queued)
      assertEquals("failed", metadata(directory).getProperty("outcome"))
      assertEquals("0.9", metadata(directory).getProperty("requested_speech_rate"))
      assertFalse(File(directory, "metadata.properties").readText().contains("private rate error"))
    }
  }

  @Test fun cancellationWhileSettingRateClosesWithoutQueuing() = runTest {
    val directory = temporary.newFolder()
    val engine = FakeEngine(waitOnRate = true)
    val job = async {
      runFileSynthesisExperiment(engine, directory, "en-us-x-star02", "en-US", "test", speechRate = 1.2f)
    }
    runCurrent()
    job.cancelAndJoin()
    assertTrue(engine.closed)
    assertFalse(engine.queued)
    assertEquals("cancelled", metadata(directory).getProperty("outcome"))
    assertEquals("1.2", metadata(directory).getProperty("requested_speech_rate"))
  }

  @Test fun missingNetworkWrongLocaleAndAmbiguousVoicesNeverQueueARequest() = runTest {
    val cases = listOf(
      listOf(voice.copy(name = "en-us-x-iob-local")) to "voice_not_found",
      listOf(voice.copy(networkRequired = true)) to "voice_not_found",
      listOf(voice.copy(locale = "en-GB")) to "voice_not_found",
      listOf(voice, voice.copy(name = "en-us-x-star02")) to "ambiguous_voice",
    )
    for ((voices, outcome) in cases) {
      val directory = temporary.newFolder()
      val engine = FakeEngine(voices = voices)
      assertEquals(outcome, failure(engine, directory).result)
      assertFalse(engine.queued)
      assertTrue(engine.selected.isEmpty())
      assertTrue(engine.closed)
      assertEquals(outcome, metadata(directory).getProperty("outcome"))
    }
  }

  @Test fun initializationAndSelectionRejectionRemainDistinctFailures() = runTest {
    for ((engine, outcome) in listOf(
      FakeEngine(status = "INITIALIZATION_FAILED_-1") to "catalog_unavailable",
      FakeEngine(acceptSelection = false) to "selection_rejected",
    )) {
      val directory = temporary.newFolder()
      assertEquals(outcome, failure(engine, directory).result)
      assertFalse(engine.queued)
      assertTrue(engine.closed)
    }
  }

  @Test fun platformErrorKeepsItsCodeAndPartialAudio() = runTest {
    val directory = temporary.newFolder()
    val engine = FakeEngine(events = complete.dropLast(1) + FileSynthesisEvent.Error(-9))
    assertEquals("platform_error_-9", failure(engine, directory).result)
    assertArrayEquals(audio, File(directory, "audio.bin").readBytes())
    assertEquals("platform_error_-9", metadata(directory).getProperty("outcome"))
    assertTrue(engine.closed)
  }

  @Test fun missingFormatCannotBeReplacedByA24khzGuess() = runTest {
    val directory = temporary.newFolder()
    assertEquals("missing_format", failure(FakeEngine(events = complete.drop(1)), directory).result)
    assertEquals("unknown", metadata(directory).getProperty("sample_rate_hz"))
    assertEquals(0L, File(directory, "audio.bin").length())
  }

  @Test fun unsupportedOrChangingFormatIsNotCompleted() = runTest {
    for (formats in listOf(
      listOf(format.copy(encoding = "unsupported_99")),
      listOf(format.copy(sampleRateHz = 0)),
      listOf(format.copy(channels = 3)),
      listOf(format, format.copy(sampleRateHz = 16_000)),
    )) {
      val directory = temporary.newFolder()
      val engine = FakeEngine(events = formats.map { FileSynthesisEvent.Format(it) } + complete.drop(1))
      try {
        runFileSynthesisExperiment(engine, directory, "en-us-x-star02", "en-US", "test")
        error("Expected invalid-format failure")
      } catch (_: IllegalStateException) {
        assertEquals("failed", metadata(directory).getProperty("outcome"))
      } catch (_: IllegalArgumentException) {
        assertEquals("failed", metadata(directory).getProperty("outcome"))
      }
      assertTrue(engine.closed)
    }
  }

  @Test fun truncatedPcmFrameIsRejected() = runTest {
    val directory = temporary.newFolder()
    val events = listOf(FileSynthesisEvent.Format(format), FileSynthesisEvent.Audio(byteArrayOf(1)))
    assertEquals("misaligned_audio", failure(FakeEngine(events = events), directory).result)
  }

  @Test fun acceptanceOrEndOfFlowWithoutDoneDoesNotBecomeSuccess() = runTest {
    val directory = temporary.newFolder()
    val events = listOf(FileSynthesisEvent.Status("REQUEST_ACCEPTED")) + complete.dropLast(1)
    assertEquals("incomplete_file_synthesis", failure(FakeEngine(events = events), directory).result)
  }

  @Test fun doneWithoutChunksOrProviderFileIsIncomplete() = runTest {
    for (engine in listOf(
      FakeEngine(events = listOf(FileSynthesisEvent.Format(format), FileSynthesisEvent.Done)),
      FakeEngine(fileBytes = byteArrayOf()),
    )) {
      val directory = temporary.newFolder()
      assertEquals("incomplete_file_synthesis", failure(engine, directory).result)
      assertTrue(engine.closed)
    }
  }

  @Test fun providerStopPreservesPartialEvidence() = runTest {
    val directory = temporary.newFolder()
    assertEquals("provider_stopped", failure(FakeEngine(
      events = complete.dropLast(1) + FileSynthesisEvent.Status("STOP"),
    ), directory).result)
  }

  @Test fun deadlineStopsAndFinalizesPartialOutput() = runTest {
    val directory = temporary.newFolder()
    val engine = FakeEngine(events = complete.dropLast(1), waitForever = true)
    assertEquals("timed_out", failure(engine, directory, timeout = 100).result)
    assertEquals("timed_out", metadata(directory).getProperty("outcome"))
    assertTrue(engine.closed)
  }

  @Test fun cancellationClosesBeforeRecordingFinalFileLength() = runTest {
    val directory = temporary.newFolder()
    val engine = FakeEngine(events = complete.dropLast(1), waitForever = true, appendOnClose = true)
    val job = async { runFileSynthesisExperiment(engine, directory, "en-us-x-star02", "en-US", "test") }
    runCurrent()
    job.cancelAndJoin()
    assertTrue(engine.closed)
    assertTrue(job.isCancelled)
    assertEquals("cancelled", metadata(directory).getProperty("outcome"))
    assertEquals("9", metadata(directory).getProperty("synthesis_file_bytes"))
  }

  @Test fun callerDeadlineDuringInitializationPropagatesAndCloses() = runTest {
    val directory = temporary.newFolder()
    val engine = FakeEngine(waitOnRead = true)
    assertNull(withTimeoutOrNull(10) {
      runFileSynthesisExperiment(engine, directory, "en-us-x-star02", "en-US", "test", 100)
    })
    assertTrue(engine.closed)
    assertFalse(engine.queued)
    assertEquals("cancelled", metadata(directory).getProperty("outcome"))
  }

  @Test fun providerExceptionRetainsFailedOutcomeWithoutItsMessage() = runTest {
    val directory = temporary.newFolder()
    val engine = FakeEngine(providerFailure = IOException("private provider content"))
    try {
      runFileSynthesisExperiment(engine, directory, "en-us-x-star02", "en-US", "test")
      error("Expected provider failure")
    } catch (_: IOException) {
      assertTrue(engine.closed)
      assertEquals("failed", metadata(directory).getProperty("outcome"))
      assertFalse(File(directory, "metadata.properties").readText().contains("private provider"))
    }
  }

  @Test fun cleanupFailureCannotLeaveACompletedResult() = runTest {
    val directory = temporary.newFolder()
    val engine = FakeEngine(failOnClose = true)
    try {
      runFileSynthesisExperiment(engine, directory, "en-us-x-star02", "en-US", "test")
      error("Expected cleanup failure")
    } catch (_: IOException) {
      assertEquals("cleanup_failed", metadata(directory).getProperty("outcome"))
    }
  }

  @Test fun cleanupExceptionDoesNotReplaceCallerCancellation() = runTest {
    val directory = temporary.newFolder()
    val engine = FakeEngine(events = complete.dropLast(1), waitForever = true, failOnClose = true)
    val job = async { runFileSynthesisExperiment(engine, directory, "en-us-x-star02", "en-US", "test") }
    runCurrent()
    job.cancelAndJoin()
    assertTrue(job.isCancelled)
    assertTrue(engine.closed)
    assertEquals("cleanup_failed", metadata(directory).getProperty("outcome"))
  }

  @Test fun supportedStereoFloatFormatIsRecordedRatherThanForcedToMono16bit() = runTest {
    val directory = temporary.newFolder()
    val reported = CaptureAudioFormat(48_000, 2, "pcm_f32le")
    val engine = FakeEngine(events = listOf(
      FileSynthesisEvent.Format(reported), FileSynthesisEvent.Audio(ByteArray(8)), FileSynthesisEvent.Done,
    ))
    assertEquals(reported, runFileSynthesisExperiment(engine, directory, "en-us-x-star02", "en-US", "test"))
    assertEquals("48000", metadata(directory).getProperty("sample_rate_hz"))
    assertEquals("2", metadata(directory).getProperty("channels"))
    assertEquals("pcm_f32le", metadata(directory).getProperty("encoding"))
  }

  private suspend fun failure(
    engine: FakeEngine, directory: File, timeout: Long = 120_000, speechRate: Float = 1.0f,
  ): FileSynthesisFailure {
    try {
      runFileSynthesisExperiment(engine, directory, "en-us-x-star02", "en-US", "test", timeout, speechRate)
    } catch (error: FileSynthesisFailure) {
      return error
    }
    error("Expected file-synthesis failure")
  }

  private fun metadata(directory: File) = Properties().apply {
    File(directory, "metadata.properties").inputStream().use { load(it) }
  }

  private inner class FakeEngine(
    private val voices: List<DiagnosticVoice> = listOf(voice),
    private val status: String = "INITIALIZED",
    private val acceptSelection: Boolean = true,
    private val events: List<FileSynthesisEvent> = complete,
    private val fileBytes: ByteArray = ByteArray(8),
    private val waitForever: Boolean = false,
    private val appendOnClose: Boolean = false,
    private val waitOnRead: Boolean = false,
    private val providerFailure: Exception? = null,
    private val failOnClose: Boolean = false,
    private val acceptRate: Boolean = true,
    private val rateFailure: Exception? = null,
    private val waitOnRate: Boolean = false,
  ) : FileSynthesisEngine {
    val selected = mutableListOf<DiagnosticVoice>()
    val requestedRates = mutableListOf<Float>()
    val calls = mutableListOf<String>()
    var queued = false
    var closed = false
    private var destination: File? = null
    override suspend fun read(): EngineCatalog {
      calls.add("read")
      if (waitOnRead) awaitCancellation()
      return EngineCatalog(status, voices = voices)
    }
    override suspend fun requestVoice(voice: DiagnosticVoice): Boolean {
      calls.add("voice")
      selected.add(voice)
      return acceptSelection
    }
    override suspend fun requestSpeechRate(rate: Float): Boolean {
      calls.add("rate")
      requestedRates.add(rate)
      rateFailure?.let { throw it }
      if (waitOnRate) awaitCancellation()
      return acceptRate
    }
    override fun synthesizeToFile(text: String, destination: File) = flow {
      calls.add("synthesis")
      queued = true
      providerFailure?.let { throw it }
      this@FakeEngine.destination = destination
      destination.writeBytes(fileBytes)
      for (event in events) emit(event)
      if (waitForever) awaitCancellation()
    }
    override fun close() {
      if (closed) return
      closed = true
      if (appendOnClose) destination?.appendBytes(byteArrayOf(0))
      if (failOnClose) throw IOException("cleanup failed")
    }
  }
}
