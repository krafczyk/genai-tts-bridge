/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import android.os.Looper
import android.os.SystemClock
import android.speech.tts.SynthesisCallback
import android.speech.tts.SynthesisRequest
import android.speech.tts.TextToSpeech
import android.speech.tts.TextToSpeechService
import android.speech.tts.Voice
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * Finalizes failed Android output on the calling synthesis thread, including before start().
 * Android error() only records status; done() dispatches the error when no playback item exists.
 * Never calls start or supplies dummy PCM. A caller Stop is already finalized by the framework;
 * finished callbacks are left alone. Callback exceptions propagate to the caller.
 */
internal fun finishReaderError(callback: SynthesisCallback, code: Int) {
  if (code == TextToSpeech.STOPPED || callback.hasFinished()) return
  callback.error(code)
  if (!callback.hasFinished()) callback.done()
}

/**
 * Experimental US-English Android TTS engine using silent, exact Google GenAI file synthesis.
 * Owns its backend independently of settings. Android owns queueing, output playback/focus, and
 * client file output; this service independently spools generation and forwards actual format
 * and frame-aligned PCM on the synthesis thread with selectable startup/full buffering.
 * Explicit suspension cancels work and blocks reconnection. Reader rate 50..200% is forwarded,
 * other rates/non-normal pitch fail. Errors are finalized even before output start.
 * No reader text/audio is logged or retained as a capture; transient provider WAVs/PCM are deleted.
 * Voice discovery uses Google's live offline US star catalog, not the system default or SDK preview.
 * Real reader/device compatibility remains subject to hardware verification.
 */
class GenAITtsService : TextToSpeechService() {
  private lateinit var backend: GenAIBackend
  private lateinit var synthesis: ReaderSynthesis
  private lateinit var preferences: VoicePreferences
  private lateinit var controls: EnginePreferences
  private lateinit var controlsRegistration: AutoCloseable
  private val lifetime = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val catalogLock = Any()
  @Volatile private var cachedVoices = emptyList<BridgeVoice>()
  @Volatile private var catalogTime = 0L
  private var storageReady = false

  /** Initializes service-owned resources before accepting Android requests; does not download models. */
  override fun onCreate() {
    preferences = VoicePreferences(this)
    controls = EnginePreferences(this)
    val readerDirectory = File(noBackupFilesDir, "reader-audio")
    backend = GenAIBackend({ AndroidVoiceCatalogProbe(applicationContext) }, readerDirectory)
    storageReady = try { backend.clearOrphans(); true } catch (_: Exception) { false }
    synthesis = ReaderSynthesis(backend, { FileReaderPcmBuffer(readerDirectory) },
      maxInputLength = TextToSpeech.getMaxSpeechInputLength(),
      trace = ReaderDiagnostics.store, allowed = controls::enabled)
    controlsRegistration = controls.observeEnabled { enabled ->
      if (!enabled) {
        synthesis.stop()
        lifetime.coroutineContext.cancelChildren()
      }
    }
    super.onCreate()
    lifetime.launch { catalog() }
  }

  /** Cancels only service work; settings owns its own clients and remains unaffected. */
  override fun onDestroy() {
    controlsRegistration.close()
    synthesis.close()
    lifetime.cancel()
    super.onDestroy()
  }

  /** Returns the declared US-English language using Android's ISO3 convention. */
  override fun onGetLanguage(): Array<String> = arrayOf("eng", "USA", "")

  /** Reports prototype language support; model installation is checked separately by actual requests. */
  override fun onIsLanguageAvailable(lang: String, country: String, variant: String): Int =
    readerLanguageSupport(lang, country, variant)

  /** Loads only the supported locale; returns missing data if no usable catalog is discoverable. */
  override fun onLoadLanguage(lang: String, country: String, variant: String): Int {
    val supported = readerLanguageSupport(lang, country, variant)
    return if (supported < 0) supported else if (catalog().isEmpty()) TextToSpeech.LANG_MISSING_DATA else supported
  }

  /** Copies dynamically discovered US GenAI voices and provider missing-data flags for Android clients. */
  override fun onGetVoices(): List<Voice> = catalog(refresh = true).map {
    Voice(it.name, Locale.US, Voice.QUALITY_HIGH, Voice.LATENCY_NORMAL, false,
      if (it.notInstalled) setOf(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) else emptySet())
  }

  /** Returns explicit saved default, or the first discovered voice for an unconfigured engine. */
  override fun onGetDefaultVoiceNameFor(lang: String, country: String, variant: String): String? =
    if (readerLanguageSupport(lang, country, variant) < 0) null
    else readerVoice(catalog(), null, preferences.defaultVoice())?.name

  /** Validates the exact exposed identifier; no selection, download, or preference mutation occurs. */
  override fun onIsValidVoiceName(voiceName: String): Int =
    if (catalog().any { it.name == voiceName }) TextToSpeech.SUCCESS else TextToSpeech.ERROR

  /** Accepts only an exposed exact voice; a later request verifies provider selection/readiness again. */
  override fun onLoadVoice(voiceName: String): Int = onIsValidVoiceName(voiceName)

  /** Cancels active synthesis from Android's concurrent Stop callback without touching settings. */
  override fun onStop() { synthesis.stop() }

  /** Adapts one Android request; every SynthesisCallback call stays on this original synthesis thread. */
  override fun onSynthesizeText(request: SynthesisRequest, callback: SynthesisCallback) {
    if (!storageReady) {
      finishReaderError(callback, TextToSpeech.ERROR_OUTPUT)
      return
    }
    synthesis.synthesize(
      ReaderRequest(request.charSequenceText?.toString().orEmpty(), request.voiceName, preferences.defaultVoice(),
        request.language.orEmpty(), request.country.orEmpty(), request.variant.orEmpty(), request.speechRate, request.pitch,
        startupBufferMillis = controls.startupBufferMillis()),
      object : ReaderOutput {
        override val maxBufferSize: Int get() = callback.maxBufferSize
        override val finished: Boolean get() = callback.hasFinished()
        override fun start(format: CaptureAudioFormat): Boolean =
          callback.start(format.sampleRateHz, androidPcmEncoding(format), format.channels) == TextToSpeech.SUCCESS
        override fun audio(bytes: ByteArray, offset: Int, length: Int): Boolean =
          callback.audioAvailable(bytes, offset, length) == TextToSpeech.SUCCESS
        override fun done(): Boolean = callback.done() == TextToSpeech.SUCCESS
        override fun error(code: Int) { finishReaderError(callback, code) }
      },
    )
  }

  private fun catalog(refresh: Boolean = false): List<BridgeVoice> {
    if (!controls.enabled()) return cachedVoices
    // Main-thread callbacks must not block the looper needed by Google TTS initialization.
    if (Looper.myLooper() == Looper.getMainLooper()) return cachedVoices
    synchronized(catalogLock) {
      if (!refresh && catalogTime != 0L && SystemClock.elapsedRealtime() - catalogTime < 15_000) return cachedVoices
      cachedVoices = try { runBlocking(lifetime.coroutineContext) {
        if (controls.enabled()) backend.voices() else cachedVoices
      } }
        catch (_: Exception) { emptyList() }
      catalogTime = SystemClock.elapsedRealtime()
      return cachedVoices
    }
  }
}
