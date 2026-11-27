/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** An owned Android connection that may explicitly request additional data for an exact voice. */
internal interface VoiceDataInstaller : VoiceCatalogProbe {
  /**
   * Selects precisely [voice] on this connection to trigger Android's documented voice-data load.
   * Returns false if it cannot be selected exactly; never speaks or changes the system default.
   */
  suspend fun requestVoice(voice: DiagnosticVoice): Boolean
}

/**
 * Requests engine-side data for the unique offline voice matching [name] and [locale], then polls
 * its not-installed flag. No speech or fallback is used. Owns/closes [installer] on every outcome;
 * caller cancellation propagates. [timeoutMillis] bounds cooperative work (blocking platform calls
 * may finish later), and [pollMillis] controls catalog refresh frequency.
 * Returns READY/ALREADY_READY only for a readable catalog containing that exact offline voice
 * without the not-installed flag. Other results describe missing/ambiguous/changed voice,
 * unavailable catalog, selection rejection, timeout, or a text-free provider exception type.
 * Readiness is the provider's report, not verification of successful audio generation.
 */
internal suspend fun prepareVoiceData(
  installer: VoiceDataInstaller,
  name: String,
  locale: String,
  timeoutMillis: Long = 120_000,
  pollMillis: Long = 1_000,
): String = installer.use {
  require(pollMillis > 0)
  try {
    withTimeoutOrNull(timeoutMillis) {
      val catalog = installer.read()
      val voices = catalog.voices
      if (catalog.status != "INITIALIZED" || voices == null) return@withTimeoutOrNull "CATALOG_UNAVAILABLE"
      val candidates = voices.filter {
        it.name.removeSuffix("-local").equals(name, ignoreCase = true) &&
          it.locale.equals(locale, ignoreCase = true) && !it.networkRequired
      }
      if (candidates.isEmpty()) return@withTimeoutOrNull "VOICE_NOT_FOUND"
      if (candidates.size != 1) return@withTimeoutOrNull "AMBIGUOUS_VOICE"
      val target = candidates.single()
      if (!target.notInstalled) return@withTimeoutOrNull "ALREADY_READY"
      if (!installer.requestVoice(target)) return@withTimeoutOrNull "SELECTION_REJECTED"
      var needsData = true
      while (needsData) {
        delay(pollMillis)
        val updated = installer.read()
        if (updated.status != "INITIALIZED" || updated.voices == null) {
          return@withTimeoutOrNull "CATALOG_UNAVAILABLE"
        }
        val exact = updated.voices.singleOrNull {
          it.name == target.name && it.locale.equals(target.locale, ignoreCase = true) &&
            !it.networkRequired
        } ?: return@withTimeoutOrNull "VOICE_CHANGED_OR_MISSING"
        needsData = exact.notInstalled
      }
      "READY"
    } ?: "TIMED_OUT"
  } catch (cancelled: CancellationException) {
    throw cancelled
  } catch (error: Exception) {
    "PREPARATION_FAILED_${error.javaClass.simpleName}"
  }
}
