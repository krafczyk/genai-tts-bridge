/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import android.media.AudioFormat
import android.speech.tts.TextToSpeech
import java.io.IOException
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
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
internal class ReaderFailure(val code: Int) : IllegalStateException("Reader synthesis failed")

/**
 * Synchronous adapter for [backend]. [synthesize] returns only after synthesis/cleanup and terminal
 * output, always invoking callbacks on its calling thread. [stop] and [close] may run concurrently;
 * close rejects new work. A second overlapping request fails without disturbing the active one.
 * [timeoutMillis] bounds cooperative provider work; blocking platform calls can finish later.
 * Enforces [maxInputLength], 50..200% rates, normal pitch, exact voice/language, real format,
 * frame-aligned bounded output, DONE and nonempty PCM. Never plays audio, logs text, fabricates
 * chunks, clamps settings, or stores a capture. Errors/cancellation map to Android terminal codes.
 */
internal class ReaderSynthesis(
  private val backend: ReaderBackend,
  private val timeoutMillis: Long = 120_000,
  private val maxInputLength: Int = 4_000,
) : AutoCloseable {
  // Provider failures can also cancel the Job; track explicit Stop separately when mapping errors.
  private data class ActiveRequest(val job: Job = Job(), val stopped: AtomicBoolean = AtomicBoolean(false))
  private val active = AtomicReference<ActiveRequest?>()
  private val closed = AtomicBoolean(false)

  fun synthesize(request: ReaderRequest, output: ReaderOutput) {
    if (output.finished) return
    val requestState = ActiveRequest()
    val job = requestState.job
    if (closed.get() || !active.compareAndSet(null, requestState)) {
      job.cancel()
      if (!output.finished) output.error(TextToSpeech.ERROR_SERVICE)
      return
    }
    fun reportFailure(code: Int) {
      if (!output.finished) output.error(if (requestState.stopped.get()) TextToSpeech.STOPPED else code)
    }
    try {
      if (closed.get()) { requestState.stopped.set(true); job.cancel() }
      runBlocking(job) {
        withTimeout(timeoutMillis) {
          if (request.text.isBlank() || request.text.length > maxInputLength ||
            request.ratePercent !in 50..200 || request.pitchPercent != 100 ||
            readerLanguageSupport(request.language, request.country, request.variant) < 0) {
            throw ReaderFailure(TextToSpeech.ERROR_INVALID_REQUEST)
          }
          val voices = backend.voices()
          val voice = readerVoice(voices, request.voiceName, request.preferredVoice)
            ?: throw ReaderFailure(if (voices.isEmpty()) TextToSpeech.ERROR_NOT_INSTALLED_YET
              else TextToSpeech.ERROR_INVALID_REQUEST)
          var format: CaptureAudioFormat? = null
          var totalBytes = 0L
          var done = false
          backend.synthesize(request.text, voice.name, request.ratePercent / 100f).collect { event ->
            currentCoroutineContext().ensureActive()
            if (done) throw ReaderFailure(TextToSpeech.ERROR_SYNTHESIS)
            when (event) {
              is FileSynthesisEvent.Format -> {
                androidPcmEncoding(event.value)
                if (format == null) {
                  if (!output.start(event.value)) throw ReaderFailure(TextToSpeech.ERROR_OUTPUT)
                  format = event.value
                } else if (format != event.value) throw ReaderFailure(TextToSpeech.ERROR_SYNTHESIS)
              }
              is FileSynthesisEvent.Audio -> {
                val frame = format?.frameBytes() ?: throw ReaderFailure(TextToSpeech.ERROR_SYNTHESIS)
                if (event.bytes.size % frame != 0) throw ReaderFailure(TextToSpeech.ERROR_SYNTHESIS)
                val limit = output.maxBufferSize.let { it - it % frame }
                if (limit <= 0) throw ReaderFailure(TextToSpeech.ERROR_OUTPUT)
                var offset = 0
                while (offset < event.bytes.size) {
                  currentCoroutineContext().ensureActive()
                  val length = minOf(limit, event.bytes.size - offset)
                  if (!output.audio(event.bytes, offset, length)) throw ReaderFailure(TextToSpeech.ERROR_OUTPUT)
                  totalBytes += length
                  offset += length
                }
              }
              FileSynthesisEvent.Done -> done = true
              is FileSynthesisEvent.Error -> throw ReaderFailure(providerError(event.code))
              is FileSynthesisEvent.Status -> if (event.value == "STOP") throw CancellationException()
            }
          }
          currentCoroutineContext().ensureActive()
          if (!done || format == null || totalBytes == 0L) throw ReaderFailure(TextToSpeech.ERROR_SYNTHESIS)
          if (!output.done()) throw ReaderFailure(TextToSpeech.ERROR_OUTPUT)
        }
      }
    } catch (_: TimeoutCancellationException) {
      reportFailure(TextToSpeech.ERROR_SERVICE)
    } catch (_: CancellationException) {
      reportFailure(TextToSpeech.STOPPED)
    } catch (error: ReaderFailure) {
      reportFailure(error.code)
    } catch (error: FileSynthesisFailure) {
      val code = when (error.result) {
        "catalog_unavailable" -> TextToSpeech.ERROR_SERVICE
        "voice_not_found" -> TextToSpeech.ERROR_NOT_INSTALLED_YET
        "invalid_speech_rate", "speech_rate_rejected", "selection_rejected", "ambiguous_voice" ->
          TextToSpeech.ERROR_INVALID_REQUEST
        else -> TextToSpeech.ERROR_SYNTHESIS
      }
      reportFailure(code)
    } catch (_: IOException) {
      reportFailure(TextToSpeech.ERROR_OUTPUT)
    } catch (_: Exception) {
      reportFailure(TextToSpeech.ERROR_SYNTHESIS)
    } finally {
      active.compareAndSet(requestState, null)
      job.cancel()
    }
  }

  /** Cancels only this adapter's current request; subsequent queued requests remain usable. */
  fun stop() { active.get()?.let { it.stopped.set(true); it.job.cancel() } }

  /** Permanently rejects new requests and cancels owned active work, without waiting on callbacks. */
  override fun close() {
    closed.set(true)
    stop()
  }

  private fun providerError(code: Int): Int = if (code in setOf(
    TextToSpeech.ERROR, TextToSpeech.STOPPED, TextToSpeech.ERROR_SYNTHESIS, TextToSpeech.ERROR_SERVICE,
    TextToSpeech.ERROR_OUTPUT, TextToSpeech.ERROR_NETWORK, TextToSpeech.ERROR_NETWORK_TIMEOUT,
    TextToSpeech.ERROR_INVALID_REQUEST, TextToSpeech.ERROR_NOT_INSTALLED_YET,
  )) code else TextToSpeech.ERROR_SYNTHESIS
}
