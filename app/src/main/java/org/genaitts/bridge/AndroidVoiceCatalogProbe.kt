/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import android.content.Context
import android.content.Intent
import android.speech.tts.TextToSpeech
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Read-only probe using public Android APIs and an application [context]. Requests Google explicitly
 * after verifying its service is registered. Android may still fall back on binding failure, so the
 * report distinguishes the requested engine from the system default. Never sets a voice, speaks,
 * downloads models, or changes settings. Owns a separate connection until [close].
 */
internal class AndroidVoiceCatalogProbe(private val context: Context) : VoiceCatalogProbe {
  private var engine: TextToSpeech? = null

  /** Initializes on the main thread; reads package/service catalogs off-main to keep UI responsive. */
  override suspend fun read(): EngineCatalog = withContext(Dispatchers.Main.immediate) {
    val registered = withContext(Dispatchers.IO) {
      context.packageManager.queryIntentServices(
        Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE), 0,
      ).map { it.serviceInfo.packageName }.distinct().sorted()
    }
    if (GOOGLE_TTS_PACKAGE !in registered) {
      return@withContext EngineCatalog("GOOGLE_ENGINE_NOT_REGISTERED", registeredEngines = registered)
    }
    val initialized = CompletableDeferred<Int>()
    val client = TextToSpeech(context, { initialized.complete(it) }, GOOGLE_TTS_PACKAGE)
    engine = client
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

  /** Shuts down only this probe's engine connection, which has never queued speech. */
  override fun close() {
    engine?.shutdown()
    engine = null
  }
}
