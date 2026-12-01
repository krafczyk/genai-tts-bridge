/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import android.speech.tts.TextToSpeech
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderSynthesisTest {
  private val format = CaptureAudioFormat(24_000, 1, "pcm_s16le")
  private val pcm = ByteArray(20_006) { (it % 128).toByte() }
  private val complete get() = listOf(
    FileSynthesisEvent.Format(format), FileSynthesisEvent.Audio(pcm), FileSynthesisEvent.Done,
  )

  @Test fun streamsEveryByteInBoundedFramesAndKeepsAllCallbacksOnCallingThread() {
    val backend = FakeBackend()
    val sink = Sink(limit = 5)
    val trace = ReaderTraceStore()
    val thread = Thread.currentThread().id
    ReaderSynthesis(backend, trace = trace).synthesize(ReaderRequest("private book", ratePercent = 160), sink)
    assertEquals(listOf(160 / 100f), backend.rates)
    assertEquals(listOf("en-us-x-star02"), backend.names)
    assertEquals(setOf(thread), sink.threads.toSet())
    assertEquals("start", sink.calls.first())
    assertEquals("done", sink.calls.last())
    assertEquals(1, sink.calls.count { it == "start" })
    assertTrue(sink.lengths.all { it <= 5 && it % 2 == 0 })
    assertArrayEquals(pcm, sink.bytes.toByteArray())
    assertTrue(sink.errors.isEmpty())
    assertTrue(backend.cleaned)
    val report = trace.render("test")
    assertTrue(report.contains("result=SUCCESS\n"))
    assertTrue(report.contains("provider_bytes=${pcm.size}\n"))
    assertTrue(report.contains("forwarded_bytes=${pcm.size}\n"))
    assertTrue(report.contains("callback_done_accepted=true\n"))
    assertTrue(report.contains("provider_flow_failed=false\n"))
    assertFalse(report.contains("private book"))
  }

  @Test fun stereoFramesRemainAlignedEvenWhenBufferLimitIsNot() {
    val stereo = format.copy(channels = 2)
    val audio = ByteArray(20) { it.toByte() }
    val sink = Sink(limit = 7)
    ReaderSynthesis(FakeBackend(events = listOf(
      FileSynthesisEvent.Format(stereo), FileSynthesisEvent.Audio(audio), FileSynthesisEvent.Done,
    ))).synthesize(ReaderRequest("test"), sink)
    assertEquals(listOf(4, 4, 4, 4, 4), sink.lengths)
    assertArrayEquals(audio, sink.bytes.toByteArray())
  }

  @Test fun exactVoiceOverridesPreferredAndMissingChoicesDoNotSilentlyFallBack() {
    val voices = listOf(BridgeVoice("en-us-x-star04"), BridgeVoice("en-us-x-star02"))
    assertEquals("en-us-x-star02", readerVoice(voices, null, null)?.name)
    assertEquals("en-us-x-star04", readerVoice(voices, null, "en-us-x-star04")?.name)
    assertEquals("en-us-x-star02", readerVoice(voices, "en-us-x-star02", "missing")?.name)
    assertNull(readerVoice(voices, "missing", "en-us-x-star02"))
    assertNull(readerVoice(voices, null, "missing"))
    val backend = FakeBackend(voices = voices)
    val sink = Sink()
    ReaderSynthesis(backend).synthesize(ReaderRequest("test", preferredVoice = "missing"), sink)
    assertEquals(listOf(TextToSpeech.ERROR_INVALID_REQUEST), sink.errors)
    assertTrue(backend.rates.isEmpty())
  }

  @Test fun unavailableCatalogAndAbsentModelsHaveDistinctErrors() {
    val sink = Sink()
    ReaderSynthesis(FakeBackend(voices = emptyList())).synthesize(ReaderRequest("test"), sink)
    assertEquals(listOf(TextToSpeech.ERROR_NOT_INSTALLED_YET), sink.errors)
    val failure = Sink()
    ReaderSynthesis(FakeBackend(catalogFailure = FileSynthesisFailure("catalog_unavailable")))
      .synthesize(ReaderRequest("test"), failure)
    assertEquals(listOf(TextToSpeech.ERROR_SERVICE), failure.errors)
  }

  @Test fun invalidTextLanguageRateAndPitchNeverReachProviderSynthesis() {
    val cases = listOf(
      ReaderRequest(""), ReaderRequest(" "), ReaderRequest("x".repeat(4_001)),
      ReaderRequest("test", language = "fr", country = "FR"),
      ReaderRequest("test", country = "GB"), ReaderRequest("test", variant = "invalid"),
      ReaderRequest("test", ratePercent = 49), ReaderRequest("test", ratePercent = 201),
      ReaderRequest("test", pitchPercent = 120),
    )
    for (request in cases) {
      val backend = FakeBackend()
      val sink = Sink()
      ReaderSynthesis(backend).synthesize(request, sink)
      assertEquals(listOf(TextToSpeech.ERROR_INVALID_REQUEST), sink.errors)
      assertTrue(backend.rates.isEmpty())
    }
    assertEquals(TextToSpeech.LANG_AVAILABLE, readerLanguageSupport("en", "", ""))
    assertEquals(TextToSpeech.LANG_COUNTRY_AVAILABLE, readerLanguageSupport("eng", "USA", ""))
    assertEquals(TextToSpeech.LANG_COUNTRY_AVAILABLE, readerLanguageSupport("en", "US", ""))
  }

  @Test fun malformedProtocolsCannotProduceSuccessfulCompletion() {
    val cases = listOf(
      listOf(FileSynthesisEvent.Audio(pcm), FileSynthesisEvent.Done),
      listOf(FileSynthesisEvent.Format(format), FileSynthesisEvent.Done),
      complete.dropLast(1),
      listOf(FileSynthesisEvent.Format(format.copy(sampleRateHz = 0))),
      listOf(FileSynthesisEvent.Format(format.copy(encoding = "unsupported_9"))),
      listOf(FileSynthesisEvent.Format(format), FileSynthesisEvent.Format(format.copy(channels = 2))),
      listOf(FileSynthesisEvent.Format(format), FileSynthesisEvent.Audio(byteArrayOf(1))),
      complete + FileSynthesisEvent.Audio(pcm),
    )
    for (events in cases) {
      val sink = Sink()
      ReaderSynthesis(FakeBackend(events = events)).synthesize(ReaderRequest("test"), sink)
      assertEquals(listOf(TextToSpeech.ERROR_SYNTHESIS), sink.errors)
      assertFalse(sink.calls.contains("done"))
    }
  }

  @Test fun callbackRejectionAndTooSmallBuffersStopInsteadOfReportingDone() {
    for (sink in listOf(Sink(limit = 1), Sink(rejectStart = true), Sink(rejectAudio = true), Sink(rejectDone = true))) {
      val backend = FakeBackend()
      ReaderSynthesis(backend).synthesize(ReaderRequest("test"), sink)
      assertEquals(listOf(TextToSpeech.ERROR_OUTPUT), sink.errors)
      assertTrue(backend.cleaned)
    }
  }

  @Test fun providerErrorsAndSelectionFailuresAreMappedWithoutSubstitution() {
    for ((events, error) in listOf(
      listOf(FileSynthesisEvent.Error(-9)) to TextToSpeech.ERROR_NOT_INSTALLED_YET,
      listOf(FileSynthesisEvent.Error(123)) to TextToSpeech.ERROR_SYNTHESIS,
      listOf(FileSynthesisEvent.Status("STOP")) to TextToSpeech.STOPPED,
    )) {
      val sink = Sink()
      ReaderSynthesis(FakeBackend(events = events)).synthesize(ReaderRequest("test"), sink)
      assertEquals(listOf(error), sink.errors)
      assertFalse(sink.calls.contains("done"))
    }
    val sink = Sink()
    ReaderSynthesis(FakeBackend(streamFailure = FileSynthesisFailure("speech_rate_rejected")))
      .synthesize(ReaderRequest("test"), sink)
    assertEquals(listOf(TextToSpeech.ERROR_INVALID_REQUEST), sink.errors)
  }

  @Test fun cleanupFailureAfterDoneCannotBecomeSuccessfulOutput() {
    val sink = Sink()
    ReaderSynthesis(FakeBackend(failCleanup = true)).synthesize(ReaderRequest("test"), sink)
    assertEquals(listOf(TextToSpeech.ERROR_SYNTHESIS), sink.errors)
    assertFalse(sink.calls.contains("done"))
  }

  @Test fun deadlineCancelsProviderAndAllowsLaterRecovery() {
    val backend = FakeBackend(waitForever = true)
    val adapter = ReaderSynthesis(backend, timeoutMillis = 500)
    val sink = Sink()
    adapter.synthesize(ReaderRequest("test"), sink)
    assertEquals(listOf(TextToSpeech.ERROR_SERVICE), sink.errors)
    assertTrue(backend.cleaned)
    backend.waitForever = false
    val recovery = Sink()
    adapter.synthesize(ReaderRequest("test"), recovery)
    assertEquals("done", recovery.calls.last())
  }

  @Test fun concurrentStopInterruptsOnlyActiveRequestAndAllowsRecovery() {
    val entered = CountDownLatch(1)
    val backend = FakeBackend(waitForever = true, entered = entered)
    val trace = ReaderTraceStore()
    val adapter = ReaderSynthesis(backend, trace = trace)
    val first = Sink()
    val thrown = AtomicReference<Throwable?>()
    val thread = Thread { try { adapter.synthesize(ReaderRequest("test"), first) } catch (t: Throwable) { thrown.set(t) } }
    thread.start()
    try {
      assertTrue(entered.await(5, TimeUnit.SECONDS))
      val overlapping = Sink()
      adapter.synthesize(ReaderRequest("other"), overlapping)
      assertEquals(listOf(TextToSpeech.ERROR_SERVICE), overlapping.errors)
      adapter.stop()
      thread.join(5_000)
      assertFalse(thread.isAlive)
      assertNull(thrown.get())
      assertEquals(listOf(TextToSpeech.STOPPED), first.errors)
      assertEquals(setOf(thread.id), first.threads.toSet())
      assertTrue(backend.cleaned)
      backend.waitForever = false
      val recovery = Sink()
      adapter.synthesize(ReaderRequest("retry"), recovery)
      assertEquals("done", recovery.calls.last())
      val report = trace.render("test")
      assertTrue(report.contains("result=CONCURRENT_REQUEST\n"))
      assertTrue(report.contains("result=STOPPED\n"))
      assertTrue(report.contains("result=SUCCESS\n"))
    } finally {
      adapter.close()
      thread.join(5_000)
    }
  }

  @Test fun closeRejectsFutureRequestsWithoutProviderWork() {
    val backend = FakeBackend()
    val trace = ReaderTraceStore()
    val adapter = ReaderSynthesis(backend, trace = trace)
    adapter.close()
    val sink = Sink()
    adapter.synthesize(ReaderRequest("test"), sink)
    assertEquals(listOf(TextToSpeech.ERROR_SERVICE), sink.errors)
    assertTrue(backend.rates.isEmpty())
    assertTrue(trace.render("test").contains("result=SERVICE_CLOSED\n"))
  }

  @Test fun blockingPlaybackLongerThanProviderBudgetStillCompletesOnOriginalThread() {
    val backend = object : ReaderBackend {
      override suspend fun voices() = listOf(BridgeVoice("en-us-x-star02"))
      override fun synthesize(text: String, voice: String, rate: Float): Flow<FileSynthesisEvent> = flow {
        emit(FileSynthesisEvent.Format(format))
        emit(FileSynthesisEvent.Audio(byteArrayOf(1, 2)))
        emit(FileSynthesisEvent.Done)
        // The real backend suspends for cleanup after DONE, even when audio is already queued.
        withContext(Dispatchers.IO) { delay(25) }
      }
    }
    val trace = ReaderTraceStore()
    val sink = Sink(afterAudio = { Thread.sleep(650) })
    val thread = Thread.currentThread().id
    ReaderSynthesis(backend, timeoutMillis = 500, trace = trace).synthesize(ReaderRequest("test"), sink)
    assertEquals("done", sink.calls.last())
    assertTrue(sink.errors.isEmpty())
    assertEquals(setOf(thread), sink.threads.toSet())
    val fields = trace.render("test").lineSequence().filter { it.contains('=') }
      .associate { it.substringBefore('=') to it.substringAfter('=') }
    assertEquals("SUCCESS", fields["request.1.result"])
    assertTrue(fields.getValue("request.1.output_callback_ms").toLong() >= 600)
    assertTrue(fields.getValue("request.1.provider_wait_ms").toLong() < 500)
  }

  @Test fun catalogAndProviderTimeoutsAreDistinguishableFromReportedNativeServiceError() {
    val trace = ReaderTraceStore()
    val catalog = Sink()
    ReaderSynthesis(FakeBackend(waitCatalogForever = true), timeoutMillis = 100, trace = trace)
      .synthesize(ReaderRequest("test"), catalog)
    val provider = Sink()
    ReaderSynthesis(FakeBackend(waitForever = true), timeoutMillis = 100, trace = trace)
      .synthesize(ReaderRequest("test"), provider)
    val native = Sink()
    val nativeBackend = object : ReaderBackend {
      override suspend fun voices() = listOf(BridgeVoice("en-us-x-star02"))
      override fun synthesize(text: String, voice: String, rate: Float): Flow<FileSynthesisEvent> = flow {
        emit(FileSynthesisEvent.Error(-4))
        // A native error can precede the backend's failed-completion check.
        throw FileSynthesisFailure("incomplete_file_synthesis")
      }
    }
    ReaderSynthesis(nativeBackend, trace = trace).synthesize(ReaderRequest("test"), native)
    val unavailable = Sink()
    ReaderSynthesis(FakeBackend(catalogFailure = FileSynthesisFailure("catalog_unavailable")), trace = trace)
      .synthesize(ReaderRequest("test"), unavailable)
    for (sink in listOf(catalog, provider, native, unavailable)) {
      assertEquals(trace.render("test"), listOf(TextToSpeech.ERROR_SERVICE), sink.errors)
      assertFalse(sink.calls.contains("done"))
    }
    val report = trace.render("test")
    assertTrue(report.contains("request.1.result=CATALOG_TIMEOUT\n"))
    assertTrue(report.contains("request.2.result=PROVIDER_TIMEOUT\n"))
    assertTrue(report.contains("request.3.result=PROVIDER_ERROR\n"))
    assertTrue(report.contains("request.3.provider_error_code=-4\n"))
    assertTrue(report.contains("request.4.result=CATALOG_UNAVAILABLE\n"))
  }

  @Test fun traceDoesNotEchoRequestVoiceTextProviderStatusFormatOrExceptionMessages() {
    val trace = ReaderTraceStore()
    val text = "Secret reader passage 98765"
    val badVoice = "Secret requested voice 4567"
    ReaderSynthesis(FakeBackend(voices = listOf(BridgeVoice(badVoice))), trace = trace)
      .synthesize(ReaderRequest(text, voiceName = badVoice), Sink())
    ReaderSynthesis(FakeBackend(events = listOf(
      FileSynthesisEvent.Status("Secret status 3456"),
      FileSynthesisEvent.Format(format.copy(encoding = "Secret format 2345")),
    )), trace = trace).synthesize(ReaderRequest(text), Sink())
    ReaderSynthesis(FakeBackend(streamFailure = IllegalStateException("Secret exception 1234")), trace = trace)
      .synthesize(ReaderRequest(text), Sink())
    val report = trace.render("test")
    assertFalse(report.contains("Secret"))
    assertFalse(report.contains("98765"))
    assertTrue(report.contains("text_length=${text.length}\n"))
    assertTrue(report.contains("voice=unresolved\n"))
  }

  @Test fun providerWaitBudgetIsCumulativeRatherThanResetForEachEvent() {
    val backend = FakeBackend(betweenEventsMillis = 120)
    val trace = ReaderTraceStore()
    val sink = Sink()
    ReaderSynthesis(backend, timeoutMillis = 200, trace = trace).synthesize(ReaderRequest("test"), sink)
    assertEquals(listOf(TextToSpeech.ERROR_SERVICE), sink.errors)
    assertFalse(sink.calls.contains("done"))
    assertTrue(backend.cleaned)
    assertTrue(trace.render("test").contains("result=PROVIDER_TIMEOUT\n"))
  }

  @Test fun stopDuringAudioForwardingPreventsFurtherChunksAndDone() {
    for (rejectedAfterStop in listOf(false, true)) {
      val adapter = ReaderSynthesis(FakeBackend())
      val sink = Sink(limit = 100, afterAudio = adapter::stop, rejectAudio = rejectedAfterStop)
      adapter.synthesize(ReaderRequest("test"), sink)
      assertEquals(listOf(100), sink.lengths)
      assertEquals(listOf(TextToSpeech.STOPPED), sink.errors)
      assertFalse(sink.calls.contains("done"))
    }
  }

  @Test fun acceptedRateBoundariesAndStaleDataFlagReachActualProvider() {
    for (rate in listOf(50, 100, 200)) {
      val backend = FakeBackend(voices = listOf(BridgeVoice("en-us-x-star02", notInstalled = true)))
      val sink = Sink()
      ReaderSynthesis(backend).synthesize(ReaderRequest("test", ratePercent = rate), sink)
      assertEquals(listOf(rate / 100f), backend.rates)
      assertEquals("done", sink.calls.last())
    }
  }

  @Test fun alreadyFinishedOutputDoesNotStartProviderWork() {
    val backend = FakeBackend()
    val sink = Sink().apply { finished = true }
    ReaderSynthesis(backend).synthesize(ReaderRequest("test"), sink)
    assertTrue(backend.rates.isEmpty())
    assertTrue(sink.calls.isEmpty())
  }

  private inner class FakeBackend(
    private val voices: List<BridgeVoice> = listOf(BridgeVoice("en-us-x-star02")),
    private val events: List<FileSynthesisEvent> = complete,
    private val catalogFailure: Exception? = null,
    private val streamFailure: Exception? = null,
    private val failCleanup: Boolean = false,
    var waitForever: Boolean = false,
    private val entered: CountDownLatch? = null,
    private val waitCatalogForever: Boolean = false,
    private val betweenEventsMillis: Long = 0,
  ) : ReaderBackend {
    val rates = mutableListOf<Float>()
    val names = mutableListOf<String>()
    var cleaned = false
    override suspend fun voices(): List<BridgeVoice> = withContext(Dispatchers.Default) {
      if (waitCatalogForever) awaitCancellation()
      catalogFailure?.let { throw it }
      voices
    }
    override fun synthesize(text: String, voice: String, rate: Float): Flow<FileSynthesisEvent> = flow {
      rates.add(rate)
      names.add(voice)
      try {
        streamFailure?.let { throw it }
        entered?.countDown()
        if (waitForever) awaitCancellation()
        events.forEach { if (betweenEventsMillis > 0) delay(betweenEventsMillis); emit(it) }
      } finally {
        cleaned = true
        if (failCleanup) error("private provider content")
      }
    }.flowOn(Dispatchers.Default)
  }

  private class Sink(
    private val limit: Int = 8_192,
    private val rejectStart: Boolean = false,
    private val rejectAudio: Boolean = false,
    private val rejectDone: Boolean = false,
    private val afterAudio: () -> Unit = {},
  ) : ReaderOutput {
    val calls = mutableListOf<String>()
    val threads = mutableListOf<Long>()
    val lengths = mutableListOf<Int>()
    val errors = mutableListOf<Int>()
    val bytes = ByteArrayOutputStream()
    override val maxBufferSize get() = limit
    override var finished = false
    private fun call(value: String) { calls.add(value); threads.add(Thread.currentThread().id) }
    override fun start(format: CaptureAudioFormat): Boolean { call("start"); return !rejectStart }
    override fun audio(bytes: ByteArray, offset: Int, length: Int): Boolean {
      call("audio")
      lengths.add(length)
      if (rejectAudio) { afterAudio(); return false }
      this.bytes.write(bytes, offset, length)
      afterAudio()
      return true
    }
    override fun done(): Boolean { call("done"); finished = !rejectDone; return !rejectDone }
    override fun error(code: Int) { call("error"); errors.add(code); finished = true }
  }
}
