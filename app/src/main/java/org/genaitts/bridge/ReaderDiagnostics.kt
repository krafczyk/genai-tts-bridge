/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

/** Fixed reader stages; arbitrary request/provider strings cannot become diagnostic event labels. */
internal enum class ReaderPhase {
  REQUEST, CATALOG, WAIT_PROVIDER, BUFFER_WRITE, BUFFER_READ, OUTPUT_START, OUTPUT_AUDIO, OUTPUT_DONE,
}

/** Fixed terminal reasons distinguish Android's otherwise ambiguous error codes without text. */
internal enum class ReaderResult {
  RUNNING, SUCCESS, OUTPUT_ALREADY_FINISHED, SERVICE_CLOSED, CONCURRENT_REQUEST, INVALID_REQUEST,
  CATALOG_UNAVAILABLE, CATALOG_TIMEOUT, PROVIDER_TIMEOUT, VOICE_UNAVAILABLE, PROTOCOL_ERROR,
  OUTPUT_REJECTED, PROVIDER_ERROR, STORAGE_ERROR, SYNTHESIS_EXCEPTION, STOPPED, ENGINE_SUSPENDED,
}

/**
 * Bounded, synchronized process-memory reader diagnostics using monotonic [nanoTime]. Retains at most
 * [capacity] requests; old IDs are ignored after eviction. Retains counts, enums, numeric error codes,
 * sanitized reported-format fields and canonical voice identifiers only: never text, audio, utterance IDs,
 * hashes, exception messages or arbitrary status strings. Nothing is logged or written to disk.
 * [render] snapshots running/completed requests for an explicit clipboard action without provider I/O.
 */
internal class ReaderTraceStore(
  private val capacity: Int = 8,
  private val nanoTime: () -> Long = System::nanoTime,
) {
  private data class Record(
    val id: Long,
    val started: Long,
    val textLength: Int,
    val ratePercent: Int,
    val pitchPercent: Int,
    val languageSupported: Boolean,
    val startupBufferMillis: Int?,
    var phase: ReaderPhase = ReaderPhase.REQUEST,
    var phaseSince: Long = started,
    var result: ReaderResult = ReaderResult.RUNNING,
    var errorCode: Int? = null,
    var ended: Long? = null,
    var voice: String = "unresolved",
    var format: CaptureAudioFormat? = null,
    var providerBytes: Long = 0,
    var providerChunks: Long = 0,
    var providerDone: Long? = null,
    var providerClosed: Long? = null,
    var providerFlowFailed: Boolean = false,
    var providerError: Int? = null,
    var providerStopped: Boolean = false,
    var forwardedBytes: Long = 0,
    var bufferedBytes: Long = 0,
    var outputStarted: Long? = null,
    var callbackNanos: Long = 0,
    var providerWaitNanos: Long = 0,
    var callbackDoneAccepted: Boolean? = null,
    var stopRequested: Boolean = false,
  )

  private val records = ArrayDeque<Record>()
  private var sequence = 0L

  init { require(capacity in 1..32) }

  /** Starts a metadata-only record. Input values are lengths/settings, never the request object. */
  @Synchronized fun begin(length: Int, rate: Int, pitch: Int, languageSupported: Boolean,
    startupBufferMillis: Int? = null): Long {
    val record = Record(++sequence, nanoTime(), length, rate, pitch, languageSupported, startupBufferMillis)
    if (records.size == capacity) records.removeFirst()
    records.addLast(record)
    return record.id
  }

  /** Updates a live stage and returns its timestamp for measuring time inside output callbacks. */
  @Synchronized fun phase(id: Long, phase: ReaderPhase): Long {
    val now = nanoTime()
    records.find { it.id == id }?.let {
      it.phase = phase
      it.phaseSince = now
      if (phase == ReaderPhase.OUTPUT_START && it.outputStarted == null) it.outputStarted = now
    }
    return now
  }

  /** Records only safe canonical voice names; unknown/untrusted identifiers are not echoed. */
  @Synchronized fun voice(id: Long, name: String) {
    records.find { it.id == id }?.voice =
      if (name.length <= 64 && isBridgeVoiceName(name)) name else "unresolved"
  }

  /** Records provider progress counts/terminal flags without retaining an audio payload or status text. */
  @Synchronized fun provider(id: Long, event: FileSynthesisEvent) {
    val record = records.find { it.id == id } ?: return
    when (event) {
      is FileSynthesisEvent.Audio -> { record.providerBytes += event.bytes.size; record.providerChunks++ }
      is FileSynthesisEvent.Format -> {
        record.format = event.value.takeIf {
          it.encoding in setOf("pcm_u8", "pcm_s16le", "pcm_s16be", "pcm_f32le", "pcm_f32be")
        }
      }
      FileSynthesisEvent.Done -> record.providerDone = nanoTime()
      is FileSynthesisEvent.Error -> record.providerError = event.code
      is FileSynthesisEvent.Status -> if (event.value == "STOP") record.providerStopped = true
    }
  }

  /** Marks producer-flow cleanup completion; [failed] contains no exception or provider string. */
  @Synchronized fun providerClosed(id: Long, failed: Boolean) {
    records.find { it.id == id }?.let {
      it.providerClosed = nanoTime()
      it.providerFlowFailed = failed
    }
  }

  /** Accounts output-call time and only successfully accepted audio bytes; no buffer is retained. */
  @Synchronized fun outputReturned(id: Long, started: Long, acceptedBytes: Int = 0) {
    records.find { it.id == id }?.let {
      it.callbackNanos += (nanoTime() - started).coerceAtLeast(0)
      it.forwardedBytes += acceptedBytes
    }
  }

  /** Accounts only time waiting for catalog/provider work, excluding Android output callbacks. */
  @Synchronized fun waited(id: Long, nanos: Long) {
    records.find { it.id == id }?.let { it.providerWaitNanos += nanos.coerceAtLeast(0) }
  }

  /** Counts bytes successfully spooled; retains no payload or temporary path. */
  @Synchronized fun buffered(id: Long, bytes: Int) {
    records.find { it.id == id }?.let { it.bufferedBytes += bytes }
  }

  /** Records Android's actual return value from the final done callback. */
  @Synchronized fun callbackDone(id: Long, accepted: Boolean) {
    records.find { it.id == id }?.callbackDoneAccepted = accepted
  }

  /** Marks an explicit service Stop/close independently of provider errors/cancellation. */
  @Synchronized fun stop(id: Long) { records.find { it.id == id }?.stopRequested = true }

  /** Records terminal [result]/[code] while preserving the last active stage for diagnosis. */
  @Synchronized fun finish(id: Long, result: ReaderResult, code: Int? = null) {
    records.find { it.id == id }?.let {
      it.result = result
      it.errorCode = code
      it.ended = nanoTime()
    }
  }

  /** Renders bounded text-free state, including current elapsed time, for trusted app-version metadata. */
  @Synchronized fun render(appVersion: String): String = buildString {
    val now = nanoTime()
    append("GENAI_TTS_READER_TRACE_V1\n")
    append("app_version=").append(appVersion.replace('\n', ' ').replace('\r', ' ')).append('\n')
    append("scope=process_memory_only\nrequest_count=").append(sequence)
    append("\nretained_requests=").append(records.size).append('\n')
    records.forEach { record ->
      val prefix = "request.${record.id}."
      fun field(name: String, value: Any?) { append(prefix).append(name).append('=').append(value ?: "unknown").append('\n') }
      fun relative(value: Long?): Long? = value?.let { (it - record.started).coerceAtLeast(0) / 1_000_000 }
      field("text_length", record.textLength)
      field("voice", record.voice)
      field("rate_percent", record.ratePercent)
      field("pitch_percent", record.pitchPercent)
      field("language_supported", record.languageSupported)
      field("startup_buffer_ms", record.startupBufferMillis ?: "full")
      field("result", record.result)
      field("error_code", record.errorCode)
      field("last_phase", record.phase)
      field("elapsed_ms", relative(record.ended ?: now))
      field("phase_elapsed_ms", ((record.ended ?: now) - record.phaseSince).coerceAtLeast(0) / 1_000_000)
      record.format?.let {
        field("provider_sample_rate_hz", it.sampleRateHz)
        field("provider_channels", it.channels)
        field("provider_encoding", it.encoding)
      }
      field("provider_bytes", record.providerBytes)
      field("provider_chunks", record.providerChunks)
      field("provider_done_ms", relative(record.providerDone))
      field("provider_closed_ms", relative(record.providerClosed))
      field("provider_flow_failed", record.providerFlowFailed)
      field("provider_error_code", record.providerError)
      field("provider_stopped", record.providerStopped)
      field("forwarded_bytes", record.forwardedBytes)
      field("buffered_bytes", record.bufferedBytes)
      field("output_start_ms", relative(record.outputStarted))
      field("output_callback_ms", record.callbackNanos / 1_000_000)
      field("provider_wait_ms", record.providerWaitNanos / 1_000_000)
      field("callback_done_accepted", record.callbackDoneAccepted)
      field("stop_requested", record.stopRequested)
    }
  }
}

/** Same-process service/settings handoff; bounded metadata exists only while the app process lives. */
internal object ReaderDiagnostics {
  val store = ReaderTraceStore()
}
