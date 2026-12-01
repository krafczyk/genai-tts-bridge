/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity

/**
 * Read-only viewer of the bounded process-memory reader diagnostic log. Resume/Refresh snapshot
 * current progress without TTS/model queries; Copy explicitly refreshes/copies the displayed data.
 * Selectable log text is excluded from Android view-state persistence, so process death cannot
 * restore stale records. No book text/audio, logcat collection, file persistence or upload is added.
 */
class ReaderLogActivity : ComponentActivity() {
  private lateinit var readerLog: TextView
  private lateinit var appVersion: String

  /** Creates the log viewer, identifies the installed version, and wires refresh/copy controls. */
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    setContentView(R.layout.activity_reader_log)
    appVersion = installedPackageVersion(this, packageName)
    readerLog = findViewById(R.id.reader_log)
    findViewById<TextView>(R.id.reader_log_version).text = getString(R.string.reader_log_version, appVersion)
    findViewById<Button>(R.id.refresh_reader_log).setOnClickListener { refreshLog() }
    findViewById<Button>(R.id.copy_reader_log).setOnClickListener {
      refreshLog()
      getSystemService(ClipboardManager::class.java).setPrimaryClip(
        ClipData.newPlainText(getString(R.string.reader_diagnostics_clipboard_label), readerLog.text)
      )
      Toast.makeText(this, R.string.text_reader_log_copied, Toast.LENGTH_SHORT).show()
    }
  }

  /** Refreshes on return without persisting or restoring a diagnostic snapshot. */
  override fun onResume() {
    super.onResume()
    refreshLog()
  }

  private fun refreshLog() { readerLog.text = ReaderDiagnostics.store.render(appVersion) }
}
