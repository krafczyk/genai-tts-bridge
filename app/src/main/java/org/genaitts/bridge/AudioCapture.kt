/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import java.io.Closeable
import java.io.File
import java.util.Properties

/** Provider-reported PCM [sampleRateHz], [channels], and [encoding]; unknown formats are rejected. */
internal data class CaptureAudioFormat(val sampleRateHz: Int, val channels: Int, val encoding: String) {
  /** Bytes in one interleaved frame; throws for unsupported encoding, rate, or channel count. */
  fun frameBytes(): Int {
    require(sampleRateHz in 1..384_000 && channels in 1..2)
    return channels * when (encoding) {
      "pcm_s16le", "pcm_s16be" -> 2
      "pcm_u8" -> 1
      "pcm_f32le", "pcm_f32be" -> 4
      else -> error("Unsupported PCM encoding")
    }
  }
}

/**
 * Writes unmodified audio and monotonic event timings into an existing, private [directory].
 * [locale], [voice], and [textLength] describe the request without storing its text. [nanoTime]
 * supplies a monotonic clock, injectable for tests. Single-thread confinement is required.
 * Construction and writes can throw I/O errors. [close] flushes partial output and saves metadata;
 * only a caller that observed successful SDK completion should set [outcome] to `completed`.
 * [source] identifies ML Kit preview or the explicit Android file experiment. Format stays unknown
 * unless supplied by the provider through [format]; no WAV header is invented.
 */
internal class AudioCapture(
  private val directory: File,
  private val locale: String,
  private val voice: String,
  private val textLength: Int,
  private val source: String = "mlkit",
  private val nanoTime: () -> Long = System::nanoTime,
) : Closeable {
  private val started = nanoTime()
  private val audioOutput = File(directory, "audio.bin").outputStream().buffered()
  private val events = try {
    File(directory, "events.tsv").bufferedWriter().also {
      it.write("elapsed_ns\tevent\tbytes\n")
    }
  } catch (error: Exception) {
    audioOutput.close()
    throw error
  }
  private var chunks = 0
  private var closed = false
  private var reportedFormat: CaptureAudioFormat? = null

  /** Exact platform voice chosen for a file experiment, or null for SDK-only captures. */
  var platformVoice: String? = null

  /** Final provider-written synthesis.wav length, including partial/empty file outcomes. */
  var synthesisFileBytes: Long? = null

  /** Requested file-experiment rate multiplier, not a measured or provider-confirmed actual rate. */
  var requestedSpeechRate: Float? = null

  /** Records a supported provider format; rejects changes mid-utterance and propagates I/O errors. */
  fun format(value: CaptureAudioFormat) {
    check(!closed)
    value.frameBytes()
    check(reportedFormat == null || reportedFormat == value) { "Audio format changed" }
    reportedFormat = value
    status("FORMAT_${value.sampleRateHz}_${value.channels}_${value.encoding}")
  }

  /** Bytes successfully written so far; does not imply a complete or decodable utterance. */
  var byteCount: Long = 0
    private set

  /** Terminal result recorded on close; defaults to interrupted even when bytes were captured. */
  var outcome: String = "interrupted"

  /** Appends [bytes] exactly once in arrival order and records size/time; propagates I/O errors. */
  fun audio(bytes: ByteArray) {
    check(!closed)
    val elapsed = nanoTime() - started
    audioOutput.write(bytes)
    byteCount += bytes.size
    chunks++
    events.write("$elapsed\taudio\t${bytes.size}\n")
  }

  /** Records a text-free SDK [value]; rejects tab/newline injection into the event table. */
  fun status(value: String) {
    check(!closed)
    require(value.none { it == '\t' || it == '\n' || it == '\r' })
    events.write("${nanoTime() - started}\t$value\t0\n")
  }

  /** Closes both streams and writes request/result metadata; is idempotent and propagates I/O errors. */
  override fun close() {
    if (closed) return
    closed = true
    try {
      audioOutput.close()
    } catch (error: Exception) {
      outcome = "storage_error"
      throw error
    } finally {
      try {
        events.close()
      } catch (error: Exception) {
        outcome = "storage_error"
        throw error
      } finally {
        val metadata = Properties().apply {
          setProperty("locale", locale)
          setProperty("voice", voice)
          setProperty("text_length", textLength.toString())
          setProperty("audio_bytes", byteCount.toString())
          setProperty("audio_chunks", chunks.toString())
          setProperty("elapsed_ns", (nanoTime() - started).toString())
          setProperty("outcome", outcome)
          setProperty("source", source)
          setProperty("sample_rate_hz", reportedFormat?.sampleRateHz?.toString() ?: "unknown")
          setProperty("channels", reportedFormat?.channels?.toString() ?: "unknown")
          setProperty("encoding", reportedFormat?.encoding ?: "unknown")
          platformVoice?.let { setProperty("platform_voice", it) }
          synthesisFileBytes?.let { setProperty("synthesis_file_bytes", it.toString()) }
          requestedSpeechRate?.let { setProperty("requested_speech_rate", it.toString()) }
          setProperty("sdk", "com.google.mlkit:genai-text-to-speech:1.0.0-alpha1")
        }
        File(directory, "metadata.properties").outputStream().use {
          metadata.store(it, "GenAI TTS Bridge feasibility capture; no input text")
        }
      }
    }
  }
}
