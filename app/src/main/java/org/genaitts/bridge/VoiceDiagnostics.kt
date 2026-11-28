/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** Google speech provider requested by both ML Kit and the independent diagnostic probe. */
internal const val GOOGLE_TTS_PACKAGE = "com.google.android.tts"

/** A copied Android voice descriptor; contains identifiers/availability flags, never preview text. */
internal data class DiagnosticVoice(
  val name: String,
  val locale: String,
  val networkRequired: Boolean,
  val notInstalled: Boolean,
)

/**
 * Independent Android engine observation. Null [voices] means the catalog could not be read;
 * an empty list means a successful empty response. [defaultEngine] is the system preference,
 * not proof of the connected engine. [registeredEngines] contains visible TTS service packages;
 * the Android implementation pins its client fallback default to Google and refuses other direct binds.
 */
internal data class EngineCatalog(
  val status: String,
  val defaultEngine: String? = null,
  val registeredEngines: List<String>? = null,
  val voices: List<DiagnosticVoice>? = null,
)

/** An independently owned engine inspection; implementations must never synthesize text. */
internal interface VoiceCatalogProbe : AutoCloseable {
  /** Returns a copied voice catalog or an initialization-failure status; may suspend or throw. */
  suspend fun read(): EngineCatalog

  /** Releases this probe's connection without affecting the activity's ML Kit client. */
  override fun close()
}

/**
 * Inspects [probe] with a [timeoutMillis] coroutine deadline, always closing it. Blocking platform
 * calls may finish later. Timeout and ordinary failures become text-free statuses; caller
 * cancellation propagates after cleanup. Probe close errors propagate.
 */
internal suspend fun collectVoiceCatalog(
  probe: VoiceCatalogProbe,
  timeoutMillis: Long = 10_000,
): EngineCatalog = probe.use {
  try {
    withTimeoutOrNull(timeoutMillis) { probe.read() } ?: EngineCatalog("TIMED_OUT")
  } catch (cancelled: CancellationException) {
    throw cancelled
  } catch (error: Exception) {
    EngineCatalog("PROBE_FAILED_${error.javaClass.simpleName}")
  }
}

/**
 * Text-free diagnostic context. Device/app/provider versions and the exact selected voice are
 * included; no source text, recordings, accounts, serial numbers, or exception messages are accepted.
 * [lastVoiceError] and optional [lastPreparation] apply only to this selected voice;
 * [modelStatus] is the SDK's current report. Preparation results are app-defined status codes.
 */
internal data class VoiceDiagnostics(
  val appVersion: String,
  val device: String,
  val androidVersion: String,
  val googleVersion: String,
  val selectedName: String?,
  val selectedLocale: String,
  val modelStatus: String,
  val lastVoiceError: Int?,
  val engine: EngineCatalog,
  val lastPreparation: String? = null,
) {
  /**
   * Renders deterministic plain text for explicit clipboard export. Lists same-language and star
   * voices plus name matches. Name comparison removes only a terminal `-local`, matching the pinned
   * SDK's lookup for diagnosis; it does not choose a voice or establish synthesis readiness.
   * Unknown catalogs stay unknown. Provider-supplied control characters are escaped.
   */
  fun render(): String = buildString {
    fun field(name: String, value: Any?) {
      append(name).append('=').append(escape(value?.toString() ?: "unknown")).append('\n')
    }
    field("report_version", 3)
    field("app_version", appVersion)
    field("mlkit_sdk", "com.google.mlkit:genai-text-to-speech:1.0.0-alpha1")
    field("voice_fallback_enabled", false)
    field("device", device)
    field("android", androidVersion)
    field("google_speech_version", googleVersion)
    field("selected_voice", selectedName)
    field("selected_locale", selectedLocale)
    field("sdk_model_status", modelStatus)
    field("last_selected_voice_error", lastVoiceError ?: "none_recorded")
    field("last_selected_voice_preparation", lastPreparation ?: "none_recorded")
    field("requested_probe_engine", GOOGLE_TTS_PACKAGE)
    field("probe_status", engine.status)
    field("system_default_engine", engine.defaultEngine)
    field("registered_engines", engine.registeredEngines?.sorted()?.joinToString(","))
    field("google_engine_registered", engine.registeredEngines?.contains(GOOGLE_TTS_PACKAGE))
    field("platform_voice_count", engine.voices?.size)
    val matches = if (selectedName == null) null else engine.voices?.filter {
      it.name.removeSuffix("-local").equals(selectedName, ignoreCase = true)
    }
    field("sdk_name_match_count", matches?.size)
    val language = Locale.forLanguageTag(selectedLocale).language
    val relevant = engine.voices?.filter {
      Locale.forLanguageTag(it.locale).language == language ||
        it.name.contains("star", ignoreCase = true) || it in matches.orEmpty()
    }?.sortedWith(compareBy({ it.name }, { it.locale }, { it.networkRequired }, { it.notInstalled }))
    field("listed_voice_count", relevant?.size)
    relevant?.forEach { voice ->
      append("platform_voice name=").append(escape(voice.name))
        .append(" locale=").append(escape(voice.locale))
        .append(" network=").append(voice.networkRequired)
        .append(" not_installed=").append(voice.notInstalled).append('\n')
    }
    field("probe_note", "Independent read-only connection; client fallback default pinned to Google; " +
      "non-Google direct bindings are refused. " +
      "The system default is not proof of the bound engine. Name matches do not prove synthesis works.")
  }

  private fun escape(value: String): String = buildString {
    value.forEach { character ->
      when (character) {
        '\\' -> append("\\\\")
        '\n' -> append("\\n")
        '\r' -> append("\\r")
        '\t' -> append("\\t")
        else -> if (character.isISOControl()) append("\\u%04x".format(character.code))
          else append(character)
      }
    }
  }
}
