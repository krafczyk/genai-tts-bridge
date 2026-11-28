/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import android.content.Intent
import android.os.Bundle
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Standard Android voice-data/sample-text responder for engine setup. Checks the live Google US
 * star catalog without synthesizing/downloading or retaining content. A missing-data flag remains
 * a provider report, not proof of readiness. Install-data requests open the main settings activity.
 * Initialization errors return CHECK_VOICE_DATA_FAIL; destruction cancels the owned catalog probe.
 */
class TtsDataActivity : ComponentActivity() {
  /** Returns sample text immediately, or asynchronously checks installed locale data and finishes. */
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    if (intent.action == TextToSpeech.Engine.ACTION_GET_SAMPLE_TEXT) {
      val supported = readerLanguageSupport(intent.getStringExtra("language") ?: "eng",
        intent.getStringExtra("country") ?: "USA", intent.getStringExtra("variant") ?: "")
      setResult(supported, Intent().putExtra(TextToSpeech.Engine.EXTRA_SAMPLE_TEXT,
        if (supported >= 0) getString(R.string.default_preview_text) else ""))
      finish()
      return
    }
    lifecycleScope.launch {
      try {
        val voices = withContext(Dispatchers.IO) {
          GenAIBackend({ AndroidVoiceCatalogProbe(applicationContext) }, File(noBackupFilesDir, "reader-audio")).voices()
        }
        val available = voices.any { !it.notInstalled }
        setResult(if (available) TextToSpeech.Engine.CHECK_VOICE_DATA_PASS else TextToSpeech.Engine.CHECK_VOICE_DATA_FAIL,
          Intent().putStringArrayListExtra(TextToSpeech.Engine.EXTRA_AVAILABLE_VOICES,
            arrayListOf<String>().apply { if (available) add("eng-USA") })
            .putStringArrayListExtra(TextToSpeech.Engine.EXTRA_UNAVAILABLE_VOICES,
              arrayListOf<String>().apply { if (!available) add("eng-USA") }))
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        setResult(TextToSpeech.Engine.CHECK_VOICE_DATA_FAIL)
      }
      finish()
    }
  }
}
