/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import java.io.File
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** Copied US-English GenAI descriptor; [notInstalled] is only the provider's potentially stale flag. */
internal data class BridgeVoice(val name: String, val notInstalled: Boolean = false)

/** US-English offline GenAI naming contract used for discovery, never a hard-coded voice list. */
internal fun isBridgeVoiceName(name: String): Boolean = name.matches(Regex("en-us-x-star[0-9]+"))

/** Extracts unique offline US star voices; ambiguous names are excluded rather than guessed. */
internal fun bridgeVoices(catalog: EngineCatalog): List<BridgeVoice> {
  if (catalog.status != "INITIALIZED") throw FileSynthesisFailure("catalog_unavailable")
  val voices = catalog.voices ?: throw FileSynthesisFailure("catalog_unavailable")
  return voices.filter { !it.networkRequired && it.locale.equals("en-US", ignoreCase = true) }
    .groupBy { it.name.removeSuffix("-local").lowercase(Locale.ROOT) }
    .filter { (name, matches) -> isBridgeVoiceName(name) && matches.size == 1 }
    .map { (name, matches) -> BridgeVoice(name, matches.single().notInstalled) }
    .sortedBy { it.name }
}

/**
 * Selects the unique exact offline [name]/[locale] and requests [speechRate] in 0.5..2.0.
 * Shared by capture and service paths. [selected] observes the candidate before selection;
 * [status] receives text-free evidence. Rejects unavailable/ambiguous voices or failed setters
 * with [FileSynthesisFailure]; propagates provider exceptions and cancellation. Does not own/close
 * [engine], synthesize, download explicitly, or treat setter acceptance as proof of audible effect.
 */
internal suspend fun prepareFileSynthesis(
  engine: FileSynthesisEngine,
  name: String,
  locale: String,
  speechRate: Float,
  selected: (DiagnosticVoice) -> Unit = {},
  status: (String) -> Unit = {},
) {
  fun fail(result: String): Nothing = throw FileSynthesisFailure(result)
  if (!speechRate.isFinite() || speechRate !in 0.5f..2.0f) fail("invalid_speech_rate")
  val catalog = engine.read()
  if (catalog.status != "INITIALIZED" || catalog.voices == null) fail("catalog_unavailable")
  val matches = catalog.voices.filter {
    it.name.removeSuffix("-local").equals(name, ignoreCase = true) &&
      it.locale.equals(locale, ignoreCase = true) && !it.networkRequired
  }
  if (matches.isEmpty()) fail("voice_not_found")
  if (matches.size != 1) fail("ambiguous_voice")
  val target = matches.single()
  selected(target)
  if (target.notInstalled) status("PLATFORM_NOT_INSTALLED_FLAG")
  if (!engine.requestVoice(target)) fail("selection_rejected")
  status("EXACT_VOICE_SELECTED")
  if (!engine.requestSpeechRate(speechRate)) fail("speech_rate_rejected")
  status("SPEECH_RATE_ACCEPTED_$speechRate")
}

/** Provider boundary for synchronous reader synthesis; implementations own and clean their resources. */
internal interface ReaderBackend {
  /** Dynamically discovers exact US-English GenAI voices or throws; never substitutes ordinary voices. */
  suspend fun voices(): List<BridgeVoice>

  /** Streams real format/PCM/terminal events for exact [voice] and [rate]; no playback or durable capture. */
  fun synthesize(text: String, voice: String, rate: Float): Flow<FileSynthesisEvent>
}

/**
 * Reusable reader backend with independent [engineFactory] connections per operation. Uses public
 * Google file synthesis and a private transient WAV beneath lazily created [scratchDirectory]. No reader
 * text or audio is logged/captured. Normal completion, error and cancellation close the connection
 * and delete its file; process death may leave an orphan until [clearOrphans] at service startup.
 * Catalog work has a cooperative [catalogTimeoutMillis] deadline; synthesis is bounded by its caller.
 * Provider, storage, and cancellation failures propagate without publishing exception messages.
 */
internal class GenAIBackend(
  private val engineFactory: () -> FileSynthesisEngine,
  private val scratchDirectory: File,
  private val catalogTimeoutMillis: Long = 10_000,
) : ReaderBackend {
  override suspend fun voices(): List<BridgeVoice> = withTimeout(catalogTimeoutMillis) {
    engineFactory().use { bridgeVoices(it.read()) }
  }

  override fun synthesize(text: String, voice: String, rate: Float): Flow<FileSynthesisEvent> = flow {
    require(isBridgeVoiceName(voice))
    val engine = engineFactory()
    var file: File? = null
    var primaryFailure: Exception? = null
    try {
      prepareFileSynthesis(engine, voice, "en-US", rate)
      withContext(Dispatchers.IO) {
        if (!scratchDirectory.isDirectory && !scratchDirectory.mkdirs()) {
          throw IOException("Cannot create temporary reader directory")
        }
        file = File.createTempFile("reader-", ".wav", scratchDirectory)
      }
      val output = checkNotNull(file)
      var done = false
      engine.synthesizeToFile(text, output).takeWhile {
        emit(it)
        done = it == FileSynthesisEvent.Done
        !done
      }.collect {}
      if (!done || output.length() == 0L) throw FileSynthesisFailure("incomplete_file_synthesis")
    } catch (error: Exception) {
      primaryFailure = error
      throw error
    } finally {
      withContext(NonCancellable + Dispatchers.IO) {
        var cleanupFailure: Exception? = null
        try {
          engine.close()
        } catch (error: Exception) {
          cleanupFailure = error
        }
        try {
          file?.let {
            if (it.exists() && !it.delete()) throw IOException("Temporary audio cleanup failed")
          }
        } catch (error: Exception) {
          val earlier = cleanupFailure
          if (earlier == null) cleanupFailure = error else earlier.addSuppressed(error)
        }
        cleanupFailure?.let { error ->
          val primary = primaryFailure
          if (primary == null) throw error else primary.addSuppressed(error)
        }
      }
    }
  }

  /** Removes only scoped reader WAV/PCM orphans; call once before requests, never during synthesis. */
  fun clearOrphans() {
    scratchDirectory.listFiles()?.filter {
      it.isFile && ((it.name.startsWith("reader-") && it.name.endsWith(".wav")) ||
        (it.name.startsWith("reader-buffer-") && it.name.endsWith(".pcm")))
    }?.forEach { if (!it.delete()) throw IOException("Temporary audio cleanup failed") }
  }
}
