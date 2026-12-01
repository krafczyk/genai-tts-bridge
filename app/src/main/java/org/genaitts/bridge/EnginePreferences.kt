/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Startup audio durations in milliseconds; -1 selects complete generation instead of streaming. */
internal val READER_BUFFER_CHOICES = listOf(0, 250, 1_000, 3_000, -1)

/**
 * Private engine enablement/startup-buffer preferences, shared in the app process. Contains no
 * text/audio and never opens provider connections. Defaults to enabled with 250 ms startup audio.
 * Durable setters return false on storage failure; observers run on Android's main thread.
 */
internal class EnginePreferences(context: Context) {
  private val preferences = context.applicationContext.getSharedPreferences("engine_controls", Context.MODE_PRIVATE)

  /** Whether provider operations are allowed; an explicit suspension survives process recreation. */
  fun enabled(): Boolean = preferences.getBoolean("enabled", true)

  /** Requested startup audio duration, or null for full generation; invalid stored values use 250 ms. */
  fun startupBufferMillis(): Int? {
    val value = preferences.getInt("startup_ms", 250)
    return if (value == -1) null else value.takeIf { it in READER_BUFFER_CHOICES } ?: 250
  }

  /** Saves explicit [enabled] state off-main; provider cancellation is performed by registered owners. */
  suspend fun setEnabled(enabled: Boolean): Boolean = withContext(Dispatchers.IO) {
    preferences.edit().putBoolean("enabled", enabled).commit()
  }

  /** Saves a supported [milliseconds] choice; null means full generation. Rejects invalid choices. */
  suspend fun setStartupBuffer(milliseconds: Int?): Boolean = withContext(Dispatchers.IO) {
    val value = milliseconds ?: -1
    require(value in READER_BUFFER_CHOICES)
    preferences.edit().putInt("startup_ms", value).commit()
  }

  /** Observes enablement only; close the returned registration to release its owner reference. */
  fun observeEnabled(changed: (Boolean) -> Unit): AutoCloseable {
    val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
      if (key == "enabled") changed(enabled())
    }
    preferences.registerOnSharedPreferenceChangeListener(listener)
    return AutoCloseable { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
  }
}
