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
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.View
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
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
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Auditions dynamically discovered ML Kit voices and captures raw SDK output for feasibility tests.
 * Owns one client at a time, refreshing after model installation or a rejected voice. Serializes
 * UI operations, preserves exact voice selection across refreshes, and reports failures on screen.
 * Captures remain in app-private, non-backed-up storage; input text is never logged. An explicit
 * diagnostics action copies version/voice/status metadata to the clipboard without preview content.
 * Explicit voice-data preparation may download data by selecting the exact offline Android voice
 * on a separate owned connection; it never plays speech or changes the system default.
 * The explicit share action exports a finalized audio capture through a scoped read-only URI grant.
 * A file-only Android experiment captures provider format and an actual synthesized WAV; it does
 * not play that file. Text bundles and successful WAV files can be saved with the document picker.
 * A requested-rate selector applies only to the file experiment; acceptance alone does not prove effect.
 * An explicit settings action persists the prototype service's US-English default voice.
 * Service-owned reader work is independent and is never stopped by this activity's lifecycle.
 * About opens installed-version metadata and a read-only process-memory reader log viewer.
 * Engine controls persist suspension/startup buffering. SDK connections are created only for
 * explicit provider operations and closed after each operation; suspension cancels owned work.
 */
class TextToSpeechActivity : ComponentActivity() {
  private lateinit var engineControls: EnginePreferences
  private lateinit var controlsRegistration: AutoCloseable
  private val sdk = LazySpeechClient({ engineControls.enabled() }) {
    SpeechSynthesis.getClient(speechSynthesizerOptions(currentLocale) { setVoiceFallbackEnabled(false) })
  }
  private val sdkClient: SpeechSynthesizer? get() = sdk.peek()
  private val speechSynthesizer: SpeechSynthesizer
    get() = sdk.get()
  private lateinit var inputText: TextInputEditText
  private lateinit var submitButton: Button
  private lateinit var fileSynthesisButton: Button
  private lateinit var defaultVoiceButton: Button
  private lateinit var fileSpeechRateSpinner: Spinner
  private val fileSpeechRates = listOf(0.9f, 1.0f, 1.2f, 1.4f, 1.6f, 2.0f)
  private lateinit var queryVoicesButton: Button
  private lateinit var stopButton: Button
  private lateinit var diagnosticsButton: Button
  private lateinit var prepareVoiceButton: Button
  private lateinit var shareCaptureButton: Button
  private lateinit var statusText: TextView
  private lateinit var selectedVoiceText: TextView
  private lateinit var downloadProgressBar: ProgressBar
  private lateinit var localeSpinner: AutoCompleteTextView
  private lateinit var voicesListView: ListView
  private lateinit var adapter: ArrayAdapter<String>
  private var voicesList = emptyList<VoiceInfo>()
  private var selectedVoice: VoiceInfo? = null
  private var currentLocale: Locale = Locale.US
  private var operationJob: Job? = null
  private var clientRefreshNeeded = false
  private val rejectedVoices = mutableSetOf<String>()
  private var lastSynthesisError: Pair<String, Int>? = null
  private var lastVoicePreparation: Pair<String, String>? = null
  private var pendingCaptureExport: File? = null
  private val saveCaptureDocument = registerForActivityResult(
    ActivityResultContracts.CreateDocument("text/plain")
  ) { destination -> onExportDestination(destination) }
  private val saveAudioDocument = registerForActivityResult(
    ActivityResultContracts.CreateDocument("audio/wav")
  ) { destination -> onExportDestination(destination) }

  private fun onExportDestination(destination: Uri?) {
    val bundle = pendingCaptureExport
    pendingCaptureExport = null
    when {
      destination == null -> {
        statusText.setText(R.string.text_capture_save_cancelled)
        setBusy(false)
      }
      bundle == null || !bundle.isFile -> {
        statusText.setText(R.string.text_capture_save_expired)
        setBusy(false)
      }
      else -> launchOperation { writeCaptureDocument(bundle, destination) }
    }
  }

  /** Initializes the sample-derived UI without opening any speech client or downloading models. */
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    setContentView(R.layout.activity_text_to_speech)
    engineControls = EnginePreferences(this)
    controlsRegistration = engineControls.observeEnabled { enabled ->
      if (!enabled) {
        operationJob?.cancel()
        try { sdkClient?.stop() } catch (_: Exception) { }
        if (operationJob?.isCompleted != false) releaseSdkClient()
        statusText.setText(R.string.text_engine_suspended)
      }
      setBusy(operationJob?.isCompleted == false)
    }
    pendingCaptureExport = savedInstanceState?.getString("pending_capture_export")
      ?.takeIf { it == File(it).name &&
        ((it.startsWith("capture-text-") && it.endsWith(".txt")) ||
          (it.startsWith("capture-audio-") && it.endsWith(".wav"))) }
      ?.let { File(File(cacheDir, "capture-exports"), it) }
    inputText = findViewById(R.id.input_text)
    submitButton = findViewById(R.id.submit_button)
    fileSynthesisButton = findViewById(R.id.file_synthesis_button)
    defaultVoiceButton = findViewById(R.id.default_voice_button)
    findViewById<Button>(R.id.about_button).setOnClickListener {
      startActivity(Intent(this, AboutActivity::class.java))
    }
    findViewById<Button>(R.id.engine_controls_button).setOnClickListener {
      startActivity(Intent(this, EngineControlsActivity::class.java))
    }
    fileSpeechRateSpinner = findViewById(R.id.file_speech_rate)
    fileSpeechRateSpinner.adapter = ArrayAdapter(
      this, android.R.layout.simple_spinner_item,
      fileSpeechRates.map { getString(R.string.file_speech_rate_option, it) },
    ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
    val restoredRate = savedInstanceState?.getFloat("file_speech_rate", 1.0f) ?: 1.0f
    fileSpeechRateSpinner.setSelection(fileSpeechRates.indexOf(restoredRate).takeIf { it >= 0 } ?: 1)
    queryVoicesButton = findViewById(R.id.query_voices_button)
    stopButton = findViewById(R.id.stop_button)
    diagnosticsButton = findViewById(R.id.diagnostics_button)
    prepareVoiceButton = findViewById(R.id.prepare_voice_button)
    shareCaptureButton = findViewById(R.id.share_capture_button)
    statusText = findViewById(R.id.status_text)
    selectedVoiceText = findViewById(R.id.selected_voice_text)
    downloadProgressBar = findViewById(R.id.download_progress_bar)
    localeSpinner = findViewById(R.id.locale_spinner)
    voicesListView = findViewById(R.id.voices_list_view)

    val localeAdapter = ArrayAdapter.createFromResource(
      this, R.array.languages_array, android.R.layout.simple_dropdown_item_1line,
    )
    localeSpinner.setAdapter(localeAdapter)
    if (savedInstanceState == null) localeSpinner.setText(getString(R.string.hint_locale), false)
    adapter = ArrayAdapter(this, android.R.layout.simple_list_item_single_choice, ArrayList<String>())
    voicesListView.adapter = adapter
    voicesListView.setOnItemClickListener { _, _, position, _ ->
      voicesList.getOrNull(position)?.let { voice ->
        selectVoice(voice)
        launchOperation { checkFeatureStatusAndDownload(voice) }
      }
    }
    queryVoicesButton.setOnClickListener { launchOperation { queryVoices() } }
    submitButton.setOnClickListener { speakText() }
    fileSynthesisButton.setOnClickListener { synthesizeFile() }
    defaultVoiceButton.setOnClickListener { launchOperation { saveDefaultVoice() } }
    diagnosticsButton.setOnClickListener { showDiagnosticsOptions() }
    prepareVoiceButton.setOnClickListener { launchOperation { prepareSelectedVoice() } }
    shareCaptureButton.setOnClickListener { showCaptureExportOptions() }
    stopButton.setOnClickListener {
      operationJob?.cancel()
      try {
        sdkClient?.stop()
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

  /** Retains the requested file rate and scoped pending cache filename in [outState] across recreation. */
  override fun onSaveInstanceState(outState: Bundle) {
    pendingCaptureExport?.let { outState.putString("pending_capture_export", it.name) }
    outState.putFloat("file_speech_rate", fileSpeechRates[fileSpeechRateSpinner.selectedItemPosition])
    super.onSaveInstanceState(outState)
  }

  /** Cancels owned work and stops playback; closes the client after coroutine cleanup finishes. */
  override fun onDestroy() {
    controlsRegistration.close()
    operationJob?.cancel()
    try {
      sdkClient?.stop()
    } catch (_: Exception) {
      // A disconnected SDK must not prevent activity/client cleanup.
    } finally {
      val job = operationJob
      if (job == null) releaseSdkClient()
      else job.invokeOnCompletion { releaseSdkClient() }
      super.onDestroy()
    }
  }

  private fun launchOperation(block: suspend () -> Unit) {
    if (operationJob?.isCompleted == false || pendingCaptureExport != null) return
    setBusy(true)
    operationJob = lifecycleScope.launch {
      try {
        block()
      } catch (cancelled: CancellationException) {
        statusText.setText(R.string.text_stopped)
        throw cancelled
      } catch (error: SynthesisFailure) {
        lastSynthesisError = error.voice.key() to error.code
        if (error.code == TextToSpeech.ERROR_NOT_INSTALLED_YET) {
          rejectedVoices.add(error.voice.key())
          clientRefreshNeeded = true
          updateVoiceLabel(error.voice, getString(R.string.model_rejected))
          statusText.text = getString(
            R.string.text_voice_data_missing, error.voice.name, error.voice.locale.toLanguageTag(),
          )
        } else {
          statusText.text = getString(R.string.text_synthesis_error, error.code)
        }
      } catch (_: NoCaptureAvailableException) {
        statusText.setText(R.string.text_no_capture_available)
      } catch (error: FileSynthesisFailure) {
        statusText.text = getString(R.string.text_file_synthesis_failed, error.result)
      } catch (error: Exception) {
        // SDK exception messages may contain input; expose only the exception type.
        statusText.text = getString(R.string.text_operation_failed, error.javaClass.simpleName)
      } finally {
        releaseSdkClient()
        downloadProgressBar.visibility = View.GONE
        setBusy(false)
      }
    }
  }

  private fun releaseSdkClient() {
    try { sdk.close() } catch (_: Exception) {
      statusText.setText(R.string.text_client_disconnect_failed)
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
    refreshVoiceList(locale, selectedVoice?.key())
    statusText.text = if (voicesList.isEmpty()) getString(R.string.text_no_voices)
      else getString(R.string.text_found_voices, voicesList.size, locale.toLanguageTag())
  }

  private suspend fun refreshVoiceList(
    locale: Locale,
    selectedKey: String?,
    reconnect: Boolean = clientRefreshNeeded,
  ) {
    selectVoice(null)
    voicesList = emptyList()
    adapter.clear()
    if (reconnect) {
      // Voice discovery is cached per client. Refresh only after installation or a rejected voice.
      releaseSdkClient()
      clientRefreshNeeded = false
    }
    val (voices, labels) = withContext(Dispatchers.IO) {
      val found = speechSynthesizer.getSupportedVoices(locale)
      found to found.map {
        val status = speechSynthesizer.checkStatus(it)
        val label = if (it.key() in rejectedVoices) getString(R.string.model_rejected)
          else statusLabel(status)
        "${it.name} · $label"
      }
    }
    currentLocale = locale
    voicesList = voices
    adapter.addAll(labels)
    selectVoice(voices.firstOrNull { it.key() == selectedKey })
  }

  private fun selectVoice(voice: VoiceInfo?) {
    selectedVoice = voice
    selectedVoiceText.text = if (voice == null) getString(R.string.text_no_voice_selected)
      else getString(R.string.text_selected_voice, voice.name, voice.locale.toLanguageTag())
    voicesListView.clearChoices()
    val position = voicesList.indexOfFirst { it.key() == voice?.key() }
    if (position >= 0) voicesListView.setItemChecked(position, true)
    defaultVoiceButton.isEnabled = operationJob?.isCompleted != false && pendingCaptureExport == null &&
      voice?.locale == Locale.US
  }

  private suspend fun saveDefaultVoice() {
    val voice = selectedVoice ?: return
    if (voice.locale != Locale.US || !isBridgeVoiceName(voice.name)) {
      statusText.setText(R.string.text_engine_us_only)
      return
    }
    if (withContext(Dispatchers.IO) { speechSynthesizer.checkStatus(voice) } != FeatureStatus.AVAILABLE) {
      statusText.setText(R.string.text_voice_not_ready)
      return
    }
    val saved = VoicePreferences(this).setDefault(voice.name, voice.locale.toLanguageTag())
    statusText.text = if (saved) getString(R.string.text_engine_default_saved, voice.name)
      else getString(R.string.text_engine_default_failed)
  }

  private fun updateVoiceLabel(voice: VoiceInfo, label: String) {
    val position = voicesList.indexOfFirst { it.key() == voice.key() }
    if (position >= 0) {
      adapter.remove(adapter.getItem(position))
      adapter.insert("${voice.name} · $label", position)
      selectVoice(selectedVoice)
    }
  }

  private fun speakText() {
    val text = inputText.text.toString()
    val voice = selectedVoice
    if (text.isBlank() || voice == null) {
      statusText.setText(R.string.text_select_voice_and_text)
      return
    }
    launchOperation {
      if (clientRefreshNeeded) refreshVoiceList(currentLocale, voice.key())
      val refreshedVoice = selectedVoice
      if (refreshedVoice == null || refreshedVoice.key() != voice.key()) {
        statusText.setText(R.string.text_voice_missing_after_refresh)
        return@launchOperation
      }
      if (withContext(Dispatchers.IO) { speechSynthesizer.checkStatus(refreshedVoice) } != FeatureStatus.AVAILABLE) {
        statusText.setText(R.string.text_voice_not_ready)
        return@launchOperation
      }
      statusText.setText(R.string.text_capturing)
      val directory = performSynthesis(text, refreshedVoice)
      lastSynthesisError = null
      rejectedVoices.remove(refreshedVoice.key())
      updateVoiceLabel(refreshedVoice, statusLabel(FeatureStatus.AVAILABLE))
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
    AudioCapture(directory, voice.locale.toLanguageTag(), voice.name, text.length).use { capture ->
      capture.status("PREFLIGHT_MODEL_AVAILABLE")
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
              throw SynthesisFailure(response.errorCode, voice)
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
        if (capture.outcome != "completed") sdkClient?.stop()
      }
    }
    directory
  }

  private fun synthesizeFile() {
    val voice = selectedVoice
    val text = inputText.text.toString()
    val speechRate = fileSpeechRates[fileSpeechRateSpinner.selectedItemPosition]
    if (voice == null || text.isBlank()) {
      statusText.setText(R.string.text_select_voice_and_text)
      return
    }
    if (text.length > TextToSpeech.getMaxSpeechInputLength()) {
      statusText.text = getString(R.string.text_file_input_too_long, TextToSpeech.getMaxSpeechInputLength())
      return
    }
    launchOperation {
      if (withContext(Dispatchers.IO) { speechSynthesizer.checkStatus(voice) } != FeatureStatus.AVAILABLE) {
        statusText.setText(R.string.text_voice_not_ready)
        return@launchOperation
      }
      statusText.text = getString(R.string.text_file_synthesizing, speechRate)
      val format = withContext(Dispatchers.IO) {
        val root = File(noBackupFilesDir, "captures")
        check(root.isDirectory || root.mkdirs())
        val directory = java.nio.file.Files.createTempDirectory(root.toPath(), "capture-").toFile()
        runFileSynthesisExperiment(
          AndroidVoiceCatalogProbe(applicationContext), directory,
          voice.name, voice.locale.toLanguageTag(), text,
          speechRate = speechRate,
        )
      }
      statusText.text = getString(
        R.string.text_file_synthesis_saved, format.sampleRateHz, format.channels, format.encoding, speechRate,
      )
    }
  }

  private suspend fun checkFeatureStatusAndDownload(voice: VoiceInfo) {
    if (clientRefreshNeeded) refreshVoiceList(currentLocale, voice.key())
    val refreshedVoice = selectedVoice
    if (refreshedVoice == null || refreshedVoice.key() != voice.key()) {
      statusText.setText(R.string.text_voice_missing_after_refresh)
      return
    }
    val status = withContext(Dispatchers.IO) { speechSynthesizer.checkStatus(refreshedVoice) }
    when {
      status == FeatureStatus.AVAILABLE && refreshedVoice.key() in rejectedVoices ->
        statusText.setText(R.string.text_sdk_download_noop)
      status == FeatureStatus.AVAILABLE ->
        statusText.text = getString(R.string.text_voice_ready, refreshedVoice.name)
      status == FeatureStatus.DOWNLOADABLE || status == FeatureStatus.DOWNLOADING -> {
        downloadProgressBar.visibility = View.VISIBLE
        downloadProgressBar.isIndeterminate = true
        var total = 0L
        var completed = false
        speechSynthesizer.download(refreshedVoice).collect { status ->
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
              completed = true
            }
          }
        }
        if (!completed) {
          statusText.setText(R.string.text_download_incomplete)
          return
        }
        // Finish collecting the download before replacing its owning client.
        refreshVoiceList(currentLocale, refreshedVoice.key(), reconnect = true)
        val installedVoice = selectedVoice
        if (installedVoice == null) {
          statusText.setText(R.string.text_voice_missing_after_refresh)
        } else if (withContext(Dispatchers.IO) { speechSynthesizer.checkStatus(installedVoice) } == FeatureStatus.AVAILABLE) {
          rejectedVoices.remove(installedVoice.key())
          updateVoiceLabel(installedVoice, statusLabel(FeatureStatus.AVAILABLE))
          statusText.text = getString(R.string.text_voice_ready, installedVoice.name)
        } else {
          statusText.setText(R.string.text_download_not_ready)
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

  private fun showDiagnosticsOptions() {
    android.app.AlertDialog.Builder(this)
      .setTitle(R.string.diagnostics_options_title)
      .setItems(arrayOf(getString(R.string.option_reader_diagnostics), getString(R.string.option_provider_diagnostics),
        getString(R.string.button_view_reader_log))) { _, choice ->
        if (choice == 2) startActivity(Intent(this, ReaderLogActivity::class.java))
        else launchOperation { if (choice == 0) copyReaderDiagnostics() else copyDiagnostics() }
      }.show()
  }

  private fun copyReaderDiagnostics() {
    val report = ReaderDiagnostics.store.render(packageVersion(packageName))
    getSystemService(ClipboardManager::class.java).setPrimaryClip(
      ClipData.newPlainText(getString(R.string.reader_diagnostics_clipboard_label), report)
    )
    statusText.setText(R.string.text_reader_diagnostics_copied)
  }

  private suspend fun copyDiagnostics() {
    if (!engineControls.enabled()) {
      statusText.setText(R.string.text_engine_suspended)
      return
    }
    statusText.setText(R.string.text_collecting_diagnostics)
    val voice = selectedVoice
    val modelStatus = if (voice == null) "NO_VOICE_SELECTED" else try {
      withTimeoutOrNull(10_000) {
        withContext(Dispatchers.IO) {
          val status = speechSynthesizer.checkStatus(voice)
          "${statusLabel(status)} ($status)"
        }
      } ?: "TIMED_OUT"
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (error: Exception) {
      "QUERY_FAILED_${error.javaClass.simpleName}"
    }
    val catalog = collectVoiceCatalog(AndroidVoiceCatalogProbe(applicationContext))
    val report = VoiceDiagnostics(
      appVersion = packageVersion(packageName),
      device = "${Build.MANUFACTURER} ${Build.MODEL}",
      androidVersion = "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
      googleVersion = packageVersion(GOOGLE_TTS_PACKAGE),
      selectedName = voice?.name,
      selectedLocale = (voice?.locale ?: currentLocale).toLanguageTag(),
      modelStatus = modelStatus,
      lastVoiceError = lastSynthesisError?.takeIf { it.first == voice?.key() }?.second,
      engine = catalog,
      lastPreparation = lastVoicePreparation?.takeIf { it.first == voice?.key() }?.second,
    ).render()
    getSystemService(ClipboardManager::class.java).setPrimaryClip(
      ClipData.newPlainText(getString(R.string.diagnostics_clipboard_label), report)
    )
    statusText.setText(R.string.text_diagnostics_copied)
  }

  private suspend fun prepareSelectedVoice() {
    val voice = selectedVoice
    if (voice == null) {
      statusText.setText(R.string.text_select_voice_and_text)
      return
    }
    if (withContext(Dispatchers.IO) { speechSynthesizer.checkStatus(voice) } != FeatureStatus.AVAILABLE) {
      statusText.setText(R.string.text_voice_not_ready)
      return
    }
    statusText.setText(R.string.text_preparing_voice_data)
    lastVoicePreparation = voice.key() to "IN_PROGRESS"
    val result = try {
      prepareVoiceData(
        AndroidVoiceCatalogProbe(applicationContext), voice.name, voice.locale.toLanguageTag(),
      )
    } catch (cancelled: CancellationException) {
      lastVoicePreparation = voice.key() to "CANCELLED"
      throw cancelled
    } catch (error: Exception) {
      lastVoicePreparation = voice.key() to "FAILED_${error.javaClass.simpleName}"
      throw error
    }
    lastVoicePreparation = voice.key() to result
    if (result == "READY" || result == "ALREADY_READY") {
      clientRefreshNeeded = true
      rejectedVoices.remove(voice.key())
      updateVoiceLabel(voice, getString(R.string.model_engine_data_ready))
      statusText.setText(R.string.text_voice_data_prepared)
    } else {
      statusText.text = getString(R.string.text_voice_preparation_failed, result)
    }
  }

  private fun showCaptureExportOptions() {
    android.app.AlertDialog.Builder(this)
      .setTitle(R.string.capture_export_title)
      .setItems(arrayOf(
        getString(R.string.option_save_capture_text), getString(R.string.option_share_capture_zip),
        getString(R.string.option_save_synthesis_audio),
      )) { _, choice ->
        launchOperation {
          when (choice) {
            0 -> prepareTextCaptureSave()
            1 -> shareLatestCapture()
            2 -> prepareAudioCaptureSave()
          }
        }
      }.show()
  }

  private suspend fun prepareTextCaptureSave() {
    statusText.setText(R.string.text_exporting_capture)
    val bundle = withContext(Dispatchers.IO) {
      val context = currentCoroutineContext()
      val directory = File(cacheDir, "capture-exports")
      val archive = archiveLatestCapture(File(noBackupFilesDir, "captures"), directory) {
        context.ensureActive()
      }
      createCaptureTextBundle(archive, directory) { context.ensureActive() }
    }
    pendingCaptureExport = bundle
    statusText.setText(R.string.text_choose_capture_destination)
    try {
      saveCaptureDocument.launch("genai-tts-capture.txt")
    } catch (error: Exception) {
      pendingCaptureExport = null
      throw error
    }
  }

  private suspend fun prepareAudioCaptureSave() {
    statusText.setText(R.string.text_exporting_capture)
    val audio = withContext(Dispatchers.IO) {
      val context = currentCoroutineContext()
      snapshotLatestSynthesisFile(File(noBackupFilesDir, "captures"), File(cacheDir, "capture-exports")) {
        context.ensureActive()
      }
    }
    pendingCaptureExport = audio
    statusText.setText(R.string.text_choose_audio_destination)
    try {
      saveAudioDocument.launch("genai-tts-synthesis.wav")
    } catch (error: Exception) {
      pendingCaptureExport = null
      throw error
    }
  }

  private suspend fun writeCaptureDocument(bundle: File, destination: Uri) {
    try {
      withContext(Dispatchers.IO) {
        val context = currentCoroutineContext()
        (contentResolver.openOutputStream(destination, "w")
          ?: throw IOException("Cannot open capture destination")).use { target ->
          bundle.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
              context.ensureActive()
              val count = input.read(buffer)
              if (count < 0) break
              target.write(buffer, 0, count)
            }
          }
        }
      }
      statusText.setText(if (bundle.extension == "wav") R.string.text_capture_audio_saved
        else R.string.text_capture_text_saved)
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (error: Exception) {
      statusText.text = getString(R.string.text_capture_save_failed, error.javaClass.simpleName)
    }
  }

  private suspend fun shareLatestCapture() {
    statusText.setText(R.string.text_exporting_capture)
    val archive = withContext(Dispatchers.IO) {
      val context = currentCoroutineContext()
      archiveLatestCapture(File(noBackupFilesDir, "captures"), File(cacheDir, "capture-exports")) {
        context.ensureActive()
      }
    }
    val uri = FileProvider.getUriForFile(this, "$packageName.capture-files", archive)
    val intent = Intent(Intent.ACTION_SEND).apply {
      type = "application/zip"
      putExtra(Intent.EXTRA_STREAM, uri)
      clipData = ClipData.newRawUri(getString(R.string.share_capture_title), uri)
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    try {
      startActivity(Intent.createChooser(intent, getString(R.string.share_capture_title)))
      statusText.setText(R.string.text_capture_export_ready)
    } catch (_: ActivityNotFoundException) {
      statusText.setText(R.string.text_share_unavailable)
    }
  }

  private fun packageVersion(name: String): String = installedPackageVersion(this, name)

  private fun setBusy(busy: Boolean) {
    val controlsBusy = busy || pendingCaptureExport != null || !engineControls.enabled()
    submitButton.isEnabled = !controlsBusy
    fileSynthesisButton.isEnabled = !controlsBusy && selectedVoice != null
    defaultVoiceButton.isEnabled = !controlsBusy && selectedVoice?.locale == Locale.US
    fileSpeechRateSpinner.isEnabled = !controlsBusy
    queryVoicesButton.isEnabled = !controlsBusy
    voicesListView.isEnabled = !controlsBusy
    localeSpinner.isEnabled = !controlsBusy
    stopButton.isEnabled = busy
    diagnosticsButton.isEnabled = !busy && pendingCaptureExport == null
    prepareVoiceButton.isEnabled = !controlsBusy && selectedVoice != null
    shareCaptureButton.isEnabled = !busy && pendingCaptureExport == null
  }

  private fun VoiceInfo.key(): String = "${locale.toLanguageTag()}/$name"

  private class SynthesisFailure(val code: Int, val voice: VoiceInfo) :
    IllegalStateException("SDK error $code")
}
