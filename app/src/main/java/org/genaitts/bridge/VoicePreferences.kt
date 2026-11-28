/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Private default voice/locale storage shared by settings and the service. No text/audio or rate
 * is persisted. Defaults are set only through an explicit UI action; backup is disabled by manifest.
 * A removed saved voice remains selected and fails resolution instead of silently changing voices.
 */
internal class VoicePreferences(context: Context) {
  private val preferences = context.applicationContext.getSharedPreferences("engine_voice", Context.MODE_PRIVATE)

  /** Returns the saved canonical US voice, or null if none exists; does not establish installation. */
  fun defaultVoice(): String? = preferences.getString("default_voice", null)

  /** Saves validated [name]/[locale] off-main; returns false on a failed durable write. */
  suspend fun setDefault(name: String, locale: String): Boolean = withContext(Dispatchers.IO) {
    require(isBridgeVoiceName(name) && locale == "en-US")
    preferences.edit().putString("default_voice", name).putString("default_locale", locale).commit()
  }
}
