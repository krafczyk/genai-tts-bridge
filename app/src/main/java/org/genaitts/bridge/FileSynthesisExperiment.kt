/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.withTimeoutOrNull

/** Text-free callback evidence from one public Android synthesizeToFile request. */
internal sealed interface FileSynthesisEvent {
  /** Actual format reported by Android before its PCM chunks. */
  data class Format(val value: CaptureAudioFormat) : FileSynthesisEvent
  /** An unmodified callback payload, owned by the receiver. */
  data class Audio(val bytes: ByteArray) : FileSynthesisEvent
  /** Android callback or synchronous acceptance status, without request text. */
  data class Status(val value: String) : FileSynthesisEvent
  /** Android's terminal synthesis error code. */
  data class Error(val code: Int) : FileSynthesisEvent
  /** All output has been written according to Android; content still needs independent checking. */
  data object Done : FileSynthesisEvent
}

/** Owned exact-voice connection for file-only synthesis; idempotent close must stop outstanding requests. */
internal interface FileSynthesisEngine : VoiceDataInstaller {
  /** Requests speech [rate] (1.0 is normal); true is API acceptance only, false rejects the experiment. */
  suspend fun requestSpeechRate(rate: Float): Boolean

  /** Emits callbacks for [text] into private [destination]; never calls speak or plays the file. */
  fun synthesizeToFile(text: String, destination: File): Flow<FileSynthesisEvent>
}

/** Text-free experiment failure suitable for display; [result] is also persisted in capture metadata. */
internal class FileSynthesisFailure(val result: String) : IllegalStateException(result)

/**
 * Runs one file-only experiment using owned [engine] for exact [name]/[locale] and supplied [text].
 * Writes callback PCM and the actual provider file to existing private [directory]. [timeoutMillis]
 * bounds cooperative initialization/synthesis; blocking Android calls may finish later. Records
 * real format and exact selected platform voice, retaining failed/cancelled/partial evidence.
 * [speechRate] requests a finite multiplier in 0.5..2.0 (default 1.0); rejection fails before
 * synthesis. An accepted rate is not proof that the provider changes the generated speech.
 * Returns the reported format only after DONE, nonempty frame-aligned PCM and a nonempty file.
 * Throws [FileSynthesisFailure] for selection/protocol/provider failures, I/O errors for storage
 * failures, and propagates caller cancellation. Always closes the connection before final metadata.
 * A successful protocol does not prove spoken completeness, provider identity, or lack of playback.
 */
internal suspend fun runFileSynthesisExperiment(
  engine: FileSynthesisEngine,
  directory: File,
  name: String,
  locale: String,
  text: String,
  timeoutMillis: Long = 120_000,
  speechRate: Float = 1.0f,
): CaptureAudioFormat = engine.use {
  AudioCapture(directory, locale, name, text.length, source = "android_synthesize_to_file").use { capture ->
    val output = File(directory, "synthesis.wav")
    var primaryFailure: Exception? = null
    fun fail(result: String): Nothing {
      capture.outcome = result
      capture.status(result.uppercase())
      throw FileSynthesisFailure(result)
    }
    try {
      capture.requestedSpeechRate = speechRate
      if (!speechRate.isFinite() || speechRate !in 0.5f..2.0f) fail("invalid_speech_rate")
      check(output.createNewFile()) { "Destination already exists" }
      withTimeoutOrNull(timeoutMillis) {
        val catalog = engine.read()
        if (catalog.status != "INITIALIZED" || catalog.voices == null) fail("catalog_unavailable")
        val matches = catalog.voices.filter {
          it.name.removeSuffix("-local").equals(name, ignoreCase = true) &&
            it.locale.equals(locale, ignoreCase = true) && !it.networkRequired
        }
        if (matches.isEmpty()) fail("voice_not_found")
        if (matches.size != 1) fail("ambiguous_voice")
        val target = matches.single()
        capture.platformVoice = target.name
        if (target.notInstalled) capture.status("PLATFORM_NOT_INSTALLED_FLAG")
        if (!engine.requestVoice(target)) fail("selection_rejected")
        capture.status("EXACT_VOICE_SELECTED")
        if (!engine.requestSpeechRate(speechRate)) fail("speech_rate_rejected")
        capture.status("SPEECH_RATE_ACCEPTED_$speechRate")
        var format: CaptureAudioFormat? = null
        var done = false
        engine.synthesizeToFile(text, output).takeWhile { event ->
          when (event) {
            is FileSynthesisEvent.Format -> {
              capture.status("REPORTED_FORMAT_${event.value.sampleRateHz}_${event.value.channels}_${event.value.encoding}")
              capture.format(event.value)
              format = event.value
            }
            is FileSynthesisEvent.Audio -> {
              val frameBytes = format?.frameBytes() ?: fail("missing_format")
              if (event.bytes.size % frameBytes != 0) fail("misaligned_audio")
              capture.audio(event.bytes)
            }
            is FileSynthesisEvent.Status -> {
              capture.status(event.value)
              if (event.value == "STOP") fail("provider_stopped")
            }
            is FileSynthesisEvent.Error -> fail("platform_error_${event.code}")
            FileSynthesisEvent.Done -> {
              capture.status("DONE")
              done = true
            }
          }
          !done
        }.collect {}
        if (!done || format == null || capture.byteCount == 0L || output.length() == 0L) {
          fail("incomplete_file_synthesis")
        }
        capture.outcome = "completed"
        checkNotNull(format)
      } ?: fail("timed_out")
    } catch (cancelled: CancellationException) {
      primaryFailure = cancelled
      capture.outcome = "cancelled"
      throw cancelled
    } catch (error: Exception) {
      primaryFailure = error
      if (capture.outcome == "interrupted") capture.outcome = "failed"
      throw error
    } finally {
      try {
        engine.close()
      } catch (error: Exception) {
        capture.outcome = "cleanup_failed"
        val primary = primaryFailure
        if (primary == null) throw error else primary.addSuppressed(error)
      } finally {
        capture.synthesisFileBytes = output.length()
      }
    }
  }
}
