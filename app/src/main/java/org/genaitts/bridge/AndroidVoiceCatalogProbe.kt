/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import android.content.Context
import android.content.Intent
import android.speech.tts.TextToSpeech
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Public-API Android connection using an application [context]. [read] only inspects catalogs;
 * [requestVoice] explicitly selects one exact voice to trigger its documented data download.
 * Requests Google after checking registration. Android may fall back on binding failure, so the
 * report distinguishes requested/default engines and preparation refuses absent/ambiguous voices.
 * Never speaks or changes system settings. Owns a separate connection until [close].
 */
internal class AndroidVoiceCatalogProbe(private val context: Context) : VoiceDataInstaller {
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
    val client = engine ?: TextToSpeech(context, { initialized.complete(it) }, GOOGLE_TTS_PACKAGE)
      .also { engine = it }
    val status = initialized.await()
    if (status != TextToSpeech.SUCCESS) {
      return@withContext EngineCatalog("INITIALIZATION_FAILED_$status", registeredEngines = registered)
    }
    withContext(Dispatchers.IO) {
      EngineCatalog(
        status = "INITIALIZED",
        defaultEngine = client.defaultEngine,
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

  /** Shuts down only this probe's engine connection, which has never queued speech. */
  override fun close() {
    if (closed) return
    closed = true
    engine?.shutdown()
    engine = null
  }
}
