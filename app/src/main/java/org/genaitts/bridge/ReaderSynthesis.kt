/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import android.media.AudioFormat
import android.speech.tts.TextToSpeech
import java.io.IOException
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeout

/** Immutable reader request. Android rate/pitch are percentages; only normal pitch is supported. */
internal data class ReaderRequest(
  val text: String,
  val voiceName: String? = null,
  val preferredVoice: String? = null,
  val language: String = "eng",
  val country: String = "USA",
  val variant: String = "",
  val ratePercent: Int = 100,
  val pitchPercent: Int = 100,
)

/** US-English prototype language contract, accepting Android ISO2 or ISO3 language/country codes. */
internal fun readerLanguageSupport(language: String, country: String, variant: String): Int {
  if (language.lowercase(Locale.ROOT) !in setOf("en", "eng") || variant.isNotEmpty()) {
    return TextToSpeech.LANG_NOT_SUPPORTED
  }
  return when (country.uppercase(Locale.ROOT)) {
    "" -> TextToSpeech.LANG_AVAILABLE
    "US", "USA" -> TextToSpeech.LANG_COUNTRY_AVAILABLE
    else -> TextToSpeech.LANG_NOT_SUPPORTED
  }
}

/** Resolves an explicit voice, then saved default, or first discovered voice only if neither was set. */
internal fun readerVoice(voices: List<BridgeVoice>, explicit: String?, preferred: String?): BridgeVoice? {
  val requested = explicit?.takeIf { it.isNotEmpty() } ?: preferred
  return if (requested == null) voices.minByOrNull { it.name }
    else voices.singleOrNull { it.name == requested }
}

/** Actual native-endian PCM mapping; unsupported formats throw rather than being reinterpreted. */
internal fun androidPcmEncoding(format: CaptureAudioFormat): Int {
  format.frameBytes()
  val endian = if (ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN) "le" else "be"
  return when (format.encoding) {
    "pcm_u8" -> AudioFormat.ENCODING_PCM_8BIT
    "pcm_s16$endian" -> AudioFormat.ENCODING_PCM_16BIT
    "pcm_f32$endian" -> AudioFormat.ENCODING_PCM_FLOAT
    else -> throw IllegalArgumentException("Unsupported native PCM")
  }
}

/** Original-thread callback boundary; false means Android rejected that output operation. */
internal interface ReaderOutput {
  val maxBufferSize: Int
  val finished: Boolean
  fun start(format: CaptureAudioFormat): Boolean
  fun audio(bytes: ByteArray, offset: Int, length: Int): Boolean
  fun done(): Boolean
  fun error(code: Int)
}

/** Text-free synthesis abort mapped to Android [code]; never accepts provider/request text. */
internal class ReaderFailure(
  val code: Int,
  val result: ReaderResult = ReaderResult.PROTOCOL_ERROR,
) : IllegalStateException("Reader synthesis failed")

/** Producer failures are transported as values, never left to an uncaught coroutine error logger. */
private sealed interface ProviderDelivery {
  data class Event(val value: FileSynthesisEvent) : ProviderDelivery
  data class Failure(val cause: Exception) : ProviderDelivery
}

/**
 * Synchronous adapter for [backend]. [synthesize] returns only after synthesis/cleanup and terminal
 * output, always invoking callbacks on its calling thread. [stop] and [close] may run concurrently;
 * close rejects new work. A second overlapping request fails without disturbing the active one.
 * [timeoutMillis] bounds cumulative catalog/provider wait, excluding blocking Android output calls.
 * [bufferFactory] owns capped temporary PCM storage for each request. Provider generation/cleanup
 * completes before any Android output callback; playback backpressure cannot stall that generation.
 * The bounded IO producer is drained to storage, then exact PCM is replayed on the original thread.
 * Storage/platform calls and cleanup remain cooperative. [trace] optionally records bounded metadata,
 * never text/audio, and distinguishes producer completion from Android callback acceptance.
 * Enforces [maxInputLength], 50..200% rates, normal pitch, exact voice/language, real format,
 * frame-aligned bounded output, DONE and nonempty PCM. Never plays audio, logs text, fabricates
 * chunks, clamps settings, or stores a capture. Errors/cancellation map to Android terminal codes.
 */
internal class ReaderSynthesis(
  private val backend: ReaderBackend,
  private val bufferFactory: () -> ReaderPcmBuffer,
  private val timeoutMillis: Long = 120_000,
  private val maxInputLength: Int = 4_000,
  private val trace: ReaderTraceStore? = null,
) : AutoCloseable {
  // Provider failures can also cancel the Job; track explicit Stop separately when mapping errors.
  private data class ActiveRequest(val traceId: Long, val job: Job = Job(), val stopped: AtomicBoolean = AtomicBoolean(false))
  private val active = AtomicReference<ActiveRequest?>()
  private val closed = AtomicBoolean(false)

  init { require(timeoutMillis > 0 && maxInputLength > 0) }

  fun synthesize(request: ReaderRequest, output: ReaderOutput) {
    val supported = readerLanguageSupport(request.language, request.country, request.variant) >= 0
    val id = trace?.begin(request.text.length, request.ratePercent, request.pitchPercent, supported) ?: 0L
    if (output.finished) {
      trace?.finish(id, ReaderResult.OUTPUT_ALREADY_FINISHED)
      return
    }
    val requestState = ActiveRequest(id)
    val job = requestState.job
    if (closed.get() || !active.compareAndSet(null, requestState)) {
      job.cancel()
      if (!output.finished) output.error(TextToSpeech.ERROR_SERVICE)
      trace?.finish(id, if (closed.get()) ReaderResult.SERVICE_CLOSED else ReaderResult.CONCURRENT_REQUEST,
        TextToSpeech.ERROR_SERVICE)
      return
    }
    fun reportFailure(code: Int, result: ReaderResult) {
      val stopped = requestState.stopped.get()
      val actualCode = if (stopped) TextToSpeech.STOPPED else code
      try {
        if (!output.finished) output.error(actualCode)
      } finally {
        trace?.finish(id, if (stopped) ReaderResult.STOPPED else result, actualCode)
      }
    }
    var phase = ReaderPhase.REQUEST
    fun outputCall(stage: ReaderPhase, bytes: Int = 0, call: () -> Boolean): Boolean {
      val started = trace?.phase(id, stage) ?: 0L
      var accepted = false
      try {
        accepted = call()
        return accepted
      } finally {
        trace?.outputReturned(id, started, if (accepted) bytes else 0)
      }
    }
    try {
      if (closed.get()) { requestState.stopped.set(true); job.cancel(); trace?.stop(id) }
      runBlocking(job) {
        var remainingWait = TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        suspend fun <T> awaitProvider(stage: ReaderPhase, work: suspend () -> T): T {
          phase = stage
          trace?.phase(id, stage)
          if (remainingWait <= 0) throw ReaderFailure(TextToSpeech.ERROR_SERVICE,
            if (stage == ReaderPhase.CATALOG) ReaderResult.CATALOG_TIMEOUT else ReaderResult.PROVIDER_TIMEOUT)
          val started = System.nanoTime()
          try {
            return withTimeout((remainingWait / 1_000_000).coerceAtLeast(1)) { work() }
          } finally {
            val elapsed = (System.nanoTime() - started).coerceAtLeast(0)
            remainingWait -= elapsed
            trace?.waited(id, elapsed)
          }
        }
        if (request.text.isBlank() || request.text.length > maxInputLength ||
          request.ratePercent !in 50..200 || request.pitchPercent != 100 || !supported) {
          throw ReaderFailure(TextToSpeech.ERROR_INVALID_REQUEST, ReaderResult.INVALID_REQUEST)
        }
        val voices = awaitProvider(ReaderPhase.CATALOG) { backend.voices() }
        val voice = readerVoice(voices, request.voiceName, request.preferredVoice)
          ?: throw ReaderFailure(if (voices.isEmpty()) TextToSpeech.ERROR_NOT_INSTALLED_YET
            else TextToSpeech.ERROR_INVALID_REQUEST, ReaderResult.VOICE_UNAVAILABLE)
        trace?.voice(id, voice.name)
        var format: CaptureAudioFormat? = null
        var totalBytes = 0L
        var done = false
        trace?.phase(id, ReaderPhase.BUFFER_WRITE)
        bufferFactory().use { pcm ->
          supervisorScope {
            val events = backend.synthesize(request.text, voice.name, request.ratePercent / 100f)
              .onEach { trace?.provider(id, it) }
              .onCompletion { trace?.providerClosed(id, it != null) }
              .map<FileSynthesisEvent, ProviderDelivery> { ProviderDelivery.Event(it) }
              .catch { error ->
                if (error is CancellationException || error !is Exception) throw error
                emit(ProviderDelivery.Failure(error))
              }
              .buffer(8).flowOn(Dispatchers.IO).produceIn(this)
            try {
              while (true) {
                val next = awaitProvider(ReaderPhase.WAIT_PROVIDER) { events.receiveCatching() }
                if (next.isClosed) {
                  next.exceptionOrNull()?.let { throw it }
                  break
                }
                val event = when (val delivery = next.getOrThrow()) {
                  is ProviderDelivery.Event -> delivery.value
                  is ProviderDelivery.Failure -> throw delivery.cause
                }
                currentCoroutineContext().ensureActive()
                if (done) throw ReaderFailure(TextToSpeech.ERROR_SYNTHESIS)
                when (event) {
                  is FileSynthesisEvent.Format -> {
                    androidPcmEncoding(event.value)
                    if (format == null) {
                      format = event.value
                    } else if (format != event.value) throw ReaderFailure(TextToSpeech.ERROR_SYNTHESIS)
                  }
                  is FileSynthesisEvent.Audio -> {
                    val frame = format?.frameBytes() ?: throw ReaderFailure(TextToSpeech.ERROR_SYNTHESIS)
                    if (event.bytes.size % frame != 0) throw ReaderFailure(TextToSpeech.ERROR_SYNTHESIS)
                    trace?.phase(id, ReaderPhase.BUFFER_WRITE)
                    pcm.write(event.bytes)
                    trace?.buffered(id, event.bytes.size)
                    totalBytes += event.bytes.size
                  }
                  FileSynthesisEvent.Done -> done = true
                  is FileSynthesisEvent.Error -> throw ReaderFailure(providerError(event.code), ReaderResult.PROVIDER_ERROR)
                  is FileSynthesisEvent.Status -> if (event.value == "STOP") {
                    throw ReaderFailure(TextToSpeech.ERROR_SYNTHESIS, ReaderResult.PROVIDER_ERROR)
                  }
                }
              }
            } finally {
              events.cancel()
            }
          }
          currentCoroutineContext().ensureActive()
          val completedFormat = format ?: throw ReaderFailure(TextToSpeech.ERROR_SYNTHESIS)
          if (!done || totalBytes == 0L) throw ReaderFailure(TextToSpeech.ERROR_SYNTHESIS)
          if (pcm.size != totalBytes) throw IOException("Reader buffer byte mismatch")
          trace?.phase(id, ReaderPhase.BUFFER_READ)
          pcm.beginReplay()
          currentCoroutineContext().ensureActive()
          if (!outputCall(ReaderPhase.OUTPUT_START) { output.start(completedFormat) }) {
            throw ReaderFailure(TextToSpeech.ERROR_OUTPUT, ReaderResult.OUTPUT_REJECTED)
          }
          val frame = completedFormat.frameBytes()
          val limit = minOf(output.maxBufferSize, 8_192).let { it - it % frame }
          if (limit <= 0) throw ReaderFailure(TextToSpeech.ERROR_OUTPUT, ReaderResult.OUTPUT_REJECTED)
          val bytes = ByteArray(limit)
          var forwarded = 0L
          while (true) {
            currentCoroutineContext().ensureActive()
            trace?.phase(id, ReaderPhase.BUFFER_READ)
            val count = pcm.read(bytes)
            if (count < 0) break
            if (count == 0 || count % frame != 0) throw IOException("Reader buffer frame mismatch")
            currentCoroutineContext().ensureActive()
            if (!outputCall(ReaderPhase.OUTPUT_AUDIO, count) { output.audio(bytes, 0, count) }) {
              throw ReaderFailure(TextToSpeech.ERROR_OUTPUT, ReaderResult.OUTPUT_REJECTED)
            }
            forwarded += count
          }
          if (forwarded != totalBytes) throw IOException("Reader buffer replay mismatch")
        }
        currentCoroutineContext().ensureActive()
        val accepted = outputCall(ReaderPhase.OUTPUT_DONE) { output.done() }
        trace?.callbackDone(id, accepted)
        if (!accepted) throw ReaderFailure(TextToSpeech.ERROR_OUTPUT, ReaderResult.OUTPUT_REJECTED)
        trace?.finish(id, ReaderResult.SUCCESS)
      }
    } catch (_: TimeoutCancellationException) {
      reportFailure(TextToSpeech.ERROR_SERVICE,
        if (phase == ReaderPhase.CATALOG) ReaderResult.CATALOG_TIMEOUT else ReaderResult.PROVIDER_TIMEOUT)
    } catch (_: CancellationException) {
      reportFailure(TextToSpeech.ERROR_SYNTHESIS, ReaderResult.PROVIDER_ERROR)
    } catch (error: ReaderFailure) {
      reportFailure(error.code, error.result)
    } catch (error: FileSynthesisFailure) {
      val code = when (error.result) {
        "catalog_unavailable" -> TextToSpeech.ERROR_SERVICE
        "voice_not_found" -> TextToSpeech.ERROR_NOT_INSTALLED_YET
        "invalid_speech_rate", "speech_rate_rejected", "selection_rejected", "ambiguous_voice" ->
          TextToSpeech.ERROR_INVALID_REQUEST
        else -> TextToSpeech.ERROR_SYNTHESIS
      }
      reportFailure(code, when (error.result) {
        "catalog_unavailable" -> ReaderResult.CATALOG_UNAVAILABLE
        "voice_not_found" -> ReaderResult.VOICE_UNAVAILABLE
        "invalid_speech_rate", "speech_rate_rejected", "selection_rejected", "ambiguous_voice" -> ReaderResult.INVALID_REQUEST
        "incomplete_file_synthesis" -> ReaderResult.PROTOCOL_ERROR
        else -> ReaderResult.SYNTHESIS_EXCEPTION
      })
    } catch (_: IOException) {
      reportFailure(TextToSpeech.ERROR_OUTPUT, ReaderResult.STORAGE_ERROR)
    } catch (_: Exception) {
      reportFailure(TextToSpeech.ERROR_SYNTHESIS, ReaderResult.SYNTHESIS_EXCEPTION)
    } finally {
      active.compareAndSet(requestState, null)
      job.cancel()
    }
  }

  /** Cancels only this adapter's current request; subsequent queued requests remain usable. */
  fun stop() { active.get()?.let { it.stopped.set(true); it.job.cancel(); trace?.stop(it.traceId) } }

  /** Permanently rejects new requests and cancels owned active work, without waiting on callbacks. */
  override fun close() {
    closed.set(true)
    stop()
  }

  private fun providerError(code: Int): Int = if (code in setOf(
    TextToSpeech.ERROR, TextToSpeech.ERROR_SYNTHESIS, TextToSpeech.ERROR_SERVICE,
    TextToSpeech.ERROR_OUTPUT, TextToSpeech.ERROR_NETWORK, TextToSpeech.ERROR_NETWORK_TIMEOUT,
    TextToSpeech.ERROR_INVALID_REQUEST, TextToSpeech.ERROR_NOT_INSTALLED_YET,
  )) code else TextToSpeech.ERROR_SYNTHESIS
}
