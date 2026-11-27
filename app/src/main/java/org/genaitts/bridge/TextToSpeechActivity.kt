/*
 * Copyright 2026 Google LLC. All rights reserved.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * Modified for GenAI TTS Bridge: TTS-only auditioning and Milestone 0 capture.
 */
package org.genaitts.bridge

import android.content.ActivityNotFoundException
import android.content.Intent
import android.media.AudioAttributes
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.textfield.TextInputEditText
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.texttospeech.SpeechSynthesis
import com.google.mlkit.genai.texttospeech.SpeechSynthesizer
import com.google.mlkit.genai.texttospeech.SpeechSynthesizerRequest
import com.google.mlkit.genai.texttospeech.SpeechSynthesizerResponse
import com.google.mlkit.genai.texttospeech.VoiceInfo
import com.google.mlkit.genai.texttospeech.speechSynthesizerOptions
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Auditions dynamically discovered ML Kit voices and captures raw SDK output for feasibility tests.
 * Owns one client until destruction, serializes UI operations, and reports failures on screen.
 * Captures remain in app-private, non-backed-up storage; input text is never logged.
 * This activity does not register an Android TTS engine.
 */
class TextToSpeechActivity : ComponentActivity() {
  private lateinit var speechSynthesizer: SpeechSynthesizer
  private lateinit var inputText: TextInputEditText
  private lateinit var submitButton: Button
  private lateinit var queryVoicesButton: Button
  private lateinit var stopButton: Button
  private lateinit var statusText: TextView
  private lateinit var downloadProgressBar: ProgressBar
  private lateinit var localeSpinner: AutoCompleteTextView
  private lateinit var voicesListView: ListView
  private lateinit var adapter: ArrayAdapter<String>
  private var voicesList = emptyList<VoiceInfo>()
  private var selectedVoice: VoiceInfo? = null
  private var currentLocale: Locale = Locale.US
  private var operationJob: Job? = null

  /** Initializes the sample-derived UI and an exact-voice client; no model download starts here. */
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    setContentView(R.layout.activity_text_to_speech)
    inputText = findViewById(R.id.input_text)
    submitButton = findViewById(R.id.submit_button)
    queryVoicesButton = findViewById(R.id.query_voices_button)
    stopButton = findViewById(R.id.stop_button)
    statusText = findViewById(R.id.status_text)
    downloadProgressBar = findViewById(R.id.download_progress_bar)
    localeSpinner = findViewById(R.id.locale_spinner)
    voicesListView = findViewById(R.id.voices_list_view)

    val localeAdapter = ArrayAdapter.createFromResource(
      this, R.array.languages_array, android.R.layout.simple_dropdown_item_1line,
    )
    localeSpinner.setAdapter(localeAdapter)
    if (savedInstanceState == null) localeSpinner.setText(getString(R.string.hint_locale), false)
    adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, ArrayList<String>())
    voicesListView.adapter = adapter
    speechSynthesizer = SpeechSynthesis.getClient(
      speechSynthesizerOptions(Locale.US) { setVoiceFallbackEnabled(false) }
    )
    voicesListView.setOnItemClickListener { _, _, position, _ ->
      voicesList.getOrNull(position)?.let { voice ->
        selectedVoice = voice
        launchOperation { checkFeatureStatusAndDownload(voice) }
      }
    }
    queryVoicesButton.setOnClickListener { launchOperation { queryVoices() } }
    submitButton.setOnClickListener { speakText() }
    stopButton.setOnClickListener {
      operationJob?.cancel()
      try {
        speechSynthesizer.stop()
      } catch (_: Exception) {
        statusText.setText(R.string.text_stop_failed)
      }
    }
    findViewById<Button>(R.id.tts_settings_button).setOnClickListener {
      try {
        startActivity(Intent("com.android.settings.TTS_SETTINGS"))
      } catch (_: ActivityNotFoundException) {
        statusText.setText(R.string.text_settings_unavailable)
      }
    }
    setBusy(false)
  }

  /** Cancels owned work and stops playback; closes the client after coroutine cleanup finishes. */
  override fun onDestroy() {
    operationJob?.cancel()
    try {
      speechSynthesizer.stop()
    } catch (_: Exception) {
      // A disconnected SDK must not prevent activity/client cleanup.
    } finally {
      val job = operationJob
      if (job == null) speechSynthesizer.close()
      else job.invokeOnCompletion { speechSynthesizer.close() }
      super.onDestroy()
    }
  }

  private fun launchOperation(block: suspend () -> Unit) {
    if (operationJob?.isActive == true) return
    setBusy(true)
    operationJob = lifecycleScope.launch {
      try {
        block()
      } catch (cancelled: CancellationException) {
        statusText.setText(R.string.text_stopped)
        throw cancelled
      } catch (error: SynthesisFailure) {
        statusText.text = getString(R.string.text_synthesis_error, error.code)
      } catch (error: Exception) {
        // SDK exception messages may contain input; expose only the exception type.
        statusText.text = getString(R.string.text_operation_failed, error.javaClass.simpleName)
      } finally {
        downloadProgressBar.visibility = View.GONE
        setBusy(false)
      }
    }
  }

  private suspend fun queryVoices() {
    val languageTag = localeSpinner.text.toString().trim()
    val locale = try {
      Locale.Builder().setLanguageTag(languageTag).build().also {
        require(it != Locale.ROOT && it.toLanguageTag().equals(languageTag, ignoreCase = true))
      }
    } catch (_: Exception) {
      statusText.setText(R.string.text_invalid_locale)
      return
    }
    selectedVoice = null
    voicesList = emptyList()
    adapter.clear()
    val (voices, labels) = withContext(Dispatchers.IO) {
      val found = speechSynthesizer.getSupportedVoices(locale)
      found to found.map { "${it.name} · ${statusLabel(speechSynthesizer.checkStatus(it))}" }
    }
    currentLocale = locale
    voicesList = voices
    adapter.addAll(labels)
    statusText.text = if (voices.isEmpty()) getString(R.string.text_no_voices)
      else getString(R.string.text_found_voices, voices.size, locale.toLanguageTag())
  }

  private fun speakText() {
    val text = inputText.text.toString()
    val voice = selectedVoice
    if (text.isBlank() || voice == null) {
      statusText.setText(R.string.text_select_voice_and_text)
      return
    }
    launchOperation {
      if (withContext(Dispatchers.IO) { speechSynthesizer.checkStatus(voice) } != FeatureStatus.AVAILABLE) {
        statusText.setText(R.string.text_voice_not_ready)
        return@launchOperation
      }
      statusText.setText(R.string.text_capturing)
      val directory = performSynthesis(text, voice)
      statusText.text = getString(R.string.text_capture_saved, directory.name)
    }
  }

  private suspend fun performSynthesis(text: String, voice: VoiceInfo): File = withContext(Dispatchers.IO) {
    val request = SpeechSynthesizerRequest(
      input = SpeechSynthesizerRequest.Input.Text(text, voice),
      audioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build(),
      queueMode = SpeechSynthesizerRequest.QueueMode.QUEUE_FLUSH,
    )
    val captureRoot = File(noBackupFilesDir, "captures")
    check(captureRoot.isDirectory || captureRoot.mkdirs())
    val directory = java.nio.file.Files.createTempDirectory(captureRoot.toPath(), "capture-").toFile()
    AudioCapture(directory, currentLocale.toLanguageTag(), voice.name, text.length).use { capture ->
      var done = false
      try {
        speechSynthesizer.synthesize(request).collect { response ->
          when (response) {
            is SpeechSynthesizerResponse.AudioAvailable -> capture.audio(response.audio)
            is SpeechSynthesizerResponse.StatusUpdate -> {
              capture.status(response.status.toString())
              if (response.status == SpeechSynthesizerResponse.Status.DONE) done = true
            }
            is SpeechSynthesizerResponse.Error -> {
              capture.status("SDK_ERROR_${response.errorCode}")
              capture.outcome = "sdk_error_${response.errorCode}"
              throw SynthesisFailure(response.errorCode)
            }
          }
        }
        check(done && capture.byteCount > 0) { "Incomplete SDK stream" }
        capture.outcome = "completed"
      } catch (cancelled: CancellationException) {
        capture.outcome = "cancelled"
        throw cancelled
      } catch (error: Exception) {
        if (capture.outcome == "interrupted") capture.outcome = "failed"
        throw error
      } finally {
        if (capture.outcome != "completed") speechSynthesizer.stop()
      }
    }
    directory
  }

  private suspend fun checkFeatureStatusAndDownload(voice: VoiceInfo) {
    when (withContext(Dispatchers.IO) { speechSynthesizer.checkStatus(voice) }) {
      FeatureStatus.AVAILABLE -> statusText.text = getString(R.string.text_voice_ready, voice.name)
      FeatureStatus.DOWNLOADABLE, FeatureStatus.DOWNLOADING -> {
        downloadProgressBar.visibility = View.VISIBLE
        downloadProgressBar.isIndeterminate = true
        var total = 0L
        speechSynthesizer.download(voice).collect { status ->
          when (status) {
            is DownloadStatus.DownloadStarted -> {
              total = status.bytesToDownload
              statusText.setText(R.string.text_download_started)
            }
            is DownloadStatus.DownloadProgress -> {
              if (total > 0) {
                downloadProgressBar.isIndeterminate = false
                downloadProgressBar.progress = ((status.totalBytesDownloaded.toDouble() / total) * 100)
                  .toInt().coerceIn(0, 100)
              }
            }
            is DownloadStatus.DownloadFailed -> throw IllegalStateException("Model download failed")
            is DownloadStatus.DownloadCompleted -> {
              statusText.text = getString(R.string.text_voice_ready, voice.name)
              val position = voicesList.indexOf(voice)
              if (position >= 0) {
                adapter.remove(adapter.getItem(position))
                adapter.insert("${voice.name} · ${statusLabel(FeatureStatus.AVAILABLE)}", position)
              }
            }
          }
        }
      }
      else -> statusText.setText(R.string.text_voice_unavailable_status)
    }
  }

  private fun statusLabel(status: Int): String = getString(when (status) {
    FeatureStatus.AVAILABLE -> R.string.model_installed
    FeatureStatus.DOWNLOADABLE -> R.string.model_download
    FeatureStatus.DOWNLOADING -> R.string.model_downloading
    else -> R.string.model_unavailable
  })

  private fun setBusy(busy: Boolean) {
    submitButton.isEnabled = !busy
    queryVoicesButton.isEnabled = !busy
    voicesListView.isEnabled = !busy
    localeSpinner.isEnabled = !busy
    stopButton.isEnabled = busy
  }

  private class SynthesisFailure(val code: Int) : IllegalStateException("SDK error $code")
}
