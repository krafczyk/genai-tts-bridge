/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Bundle
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.io.File
import java.nio.ByteOrder
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext

/**
 * Public-API Android connection using an application [context]. [read] only inspects catalogs;
 * [requestVoice] explicitly selects one exact voice to trigger its documented data download.
 * Requests Google after checking registration. The owned client's fallback default is pinned to
 * Google, and a guarded context also rejects non-Google direct binds. This prevents recursion into
 * the bridge on both legacy and manager-mediated Android paths. The public API cannot query actual
 * bound-engine identity; selection still requires an exact offline voice and reports the real system
 * preference separately. No system setting is changed.
 * [requestSpeechRate] requests a per-connection rate; acceptance is not proof of audible effect.
 * [synthesizeToFile] is an explicit file-only experiment with provider format/audio callbacks;
 * it never calls speak, plays a file, or changes system settings. Owns a connection until [close].
 * Callers must serialize catalog, selection, file requests, and close on this instance.
 */
internal class AndroidVoiceCatalogProbe(private val context: Context) : FileSynthesisEngine {
  private var engine: TextToSpeech? = null
  private val initialized = CompletableDeferred<Int>()
  private var registeredEngines: List<String>? = null
  private var closed = false

  /** Initializes on the main thread; reads package/service catalogs off-main to keep UI responsive. */
  override suspend fun read(): EngineCatalog = withContext(Dispatchers.Main.immediate) {
    check(!closed)
    val registered = registeredEngines ?: withContext(Dispatchers.IO) {
      context.packageManager.queryIntentServices(
        Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE), 0,
      ).map { it.serviceInfo.packageName }.distinct().sorted()
    }.also { registeredEngines = it }
    if (GOOGLE_TTS_PACKAGE !in registered) {
      return@withContext EngineCatalog("GOOGLE_ENGINE_NOT_REGISTERED", registeredEngines = registered)
    }
    val client = engine ?: object : TextToSpeech(
      GoogleTtsContext(context), { initialized.complete(it) }, GOOGLE_TTS_PACKAGE,
    ) {
      override fun getDefaultEngine(): String = GOOGLE_TTS_PACKAGE
    }
      .also { engine = it }
    val status = initialized.await()
    if (status != TextToSpeech.SUCCESS) {
      return@withContext EngineCatalog("INITIALIZATION_FAILED_$status", registeredEngines = registered)
    }
    withContext(Dispatchers.IO) {
      EngineCatalog(
        status = "INITIALIZED",
        defaultEngine = Settings.Secure.getString(context.contentResolver, Settings.Secure.TTS_DEFAULT_SYNTH),
        registeredEngines = registered,
        voices = client.voices?.map {
          DiagnosticVoice(
            name = it.name,
            locale = it.locale.toLanguageTag(),
            networkRequired = it.isNetworkConnectionRequired,
            notInstalled = TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED in it.features.orEmpty(),
          )
        },
      )
    }
  }

  /** Requests only the exact offline descriptor and verifies the connection selected it. */
  override suspend fun requestVoice(voice: DiagnosticVoice): Boolean = withContext(Dispatchers.IO) {
    check(!closed)
    val client = checkNotNull(engine)
    val target = client.voices?.singleOrNull {
      it.name == voice.name && it.locale.toLanguageTag().equals(voice.locale, ignoreCase = true) &&
        !it.isNetworkConnectionRequired
    } ?: return@withContext false
    client.setVoice(target) == TextToSpeech.SUCCESS && client.voice?.let {
      it.name == target.name && it.locale == target.locale
    } == true
  }

  /** Requests finite positive [rate] through public setSpeechRate; returns provider acceptance. */
  override suspend fun requestSpeechRate(rate: Float): Boolean = withContext(Dispatchers.IO) {
    check(!closed)
    require(rate.isFinite() && rate > 0)
    checkNotNull(engine).setSpeechRate(rate) == TextToSpeech.SUCCESS
  }

  /**
   * Queues one public file request for [text] at private [destination], with unique callback ID.
   * Initialization/selection must precede collection. Emits format, unmodified PCM, and terminal
   * status/error; rejects oversized input and synchronous request/listener failures. Bounded,
   * blocking callback sends preserve chunks under backpressure. Cancellation stops this request;
   * no speaker request is queued. Provider exceptions propagate without exposing their messages.
   */
  override fun synthesizeToFile(text: String, destination: File): Flow<FileSynthesisEvent> = callbackFlow {
    check(!closed)
    require(text.isNotBlank() && text.length <= TextToSpeech.getMaxSpeechInputLength())
    val client = checkNotNull(engine)
    val utterance = UUID.randomUUID().toString()
    fun send(id: String?, event: FileSynthesisEvent) {
      if (id == utterance) trySendBlocking(event)
    }
    val listener = object : UtteranceProgressListener() {
      override fun onBeginSynthesis(id: String?, rate: Int, encoding: Int, channels: Int) {
        val endian = if (ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN) "le" else "be"
        val format = when (encoding) {
          AudioFormat.ENCODING_PCM_16BIT -> "pcm_s16$endian"
          AudioFormat.ENCODING_PCM_8BIT -> "pcm_u8"
          AudioFormat.ENCODING_PCM_FLOAT -> "pcm_f32$endian"
          else -> "unsupported_$encoding"
        }
        send(id, FileSynthesisEvent.Format(CaptureAudioFormat(rate, channels, format)))
      }
      override fun onAudioAvailable(id: String?, audio: ByteArray?) {
        if (audio != null) send(id, FileSynthesisEvent.Audio(audio.copyOf()))
      }
      override fun onStart(id: String?) = send(id, FileSynthesisEvent.Status("START"))
      override fun onDone(id: String?) {
        if (id == utterance) {
          trySendBlocking(FileSynthesisEvent.Done)
          this@callbackFlow.close()
        }
      }
      @Deprecated("Required legacy Android callback; delegates to the error-code overload")
      override fun onError(id: String?) = onError(id, TextToSpeech.ERROR)
      override fun onError(id: String?, code: Int) {
        if (id == utterance) {
          trySendBlocking(FileSynthesisEvent.Error(code))
          this@callbackFlow.close()
        }
      }
      override fun onStop(id: String?, interrupted: Boolean) {
        if (id == utterance) {
          trySendBlocking(FileSynthesisEvent.Status("STOP"))
          this@callbackFlow.close()
        }
      }
    }
    try {
      check(client.setOnUtteranceProgressListener(listener) == TextToSpeech.SUCCESS)
      val result = client.synthesizeToFile(text, Bundle(), destination, utterance)
      if (result != TextToSpeech.SUCCESS) {
        trySendBlocking(FileSynthesisEvent.Error(result))
        this@callbackFlow.close()
      } else {
        trySendBlocking(FileSynthesisEvent.Status("REQUEST_ACCEPTED"))
      }
      awaitClose {}
    } finally {
      try {
        client.stop()
      } finally {
        client.setOnUtteranceProgressListener(null)
      }
    }
  }

  /** Idempotently stops file synthesis, if any, and shuts down only this owned connection. */
  override fun close() {
    if (closed) return
    closed = true
    val client = engine
    engine = null
    try {
      client?.stop()
    } finally {
      client?.shutdown()
    }
  }
}
