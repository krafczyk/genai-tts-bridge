/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/**
 * Explicit engine suspension and reader startup-buffer controls, with private durable preferences.
 * Suspension notifies active owners to cancel/close and gates future provider work; enabling does not
 * open a client until requested. This screen never binds Google or claims to unload its GPU model.
 * Buffer changes apply to subsequent requests; active narration retains its original setting.
 */
class EngineControlsActivity : ComponentActivity() {
  private lateinit var preferences: EnginePreferences
  private lateinit var startup: Spinner
  private lateinit var toggle: Button
  private lateinit var status: TextView
  private var saving = false

  /** Builds controls without provider I/O; changes are saved off-main and failures are displayed. */
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    setContentView(R.layout.activity_engine_controls)
    preferences = EnginePreferences(this)
    startup = findViewById(R.id.reader_startup_buffer)
    toggle = findViewById(R.id.toggle_engine)
    status = findViewById(R.id.engine_controls_status)
    startup.adapter = ArrayAdapter.createFromResource(this, R.array.reader_buffer_options,
      android.R.layout.simple_spinner_item).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
    startup.setSelection(READER_BUFFER_CHOICES.indexOf(preferences.startupBufferMillis() ?: -1))
    startup.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
      override fun onNothingSelected(parent: AdapterView<*>?) = Unit
      override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
        val chosen = READER_BUFFER_CHOICES[position].takeUnless { it == -1 }
        if (chosen != preferences.startupBufferMillis()) save { preferences.setStartupBuffer(chosen) }
      }
    }
    toggle.setOnClickListener { save { preferences.setEnabled(!preferences.enabled()) } }
    refresh()
  }

  private fun save(change: suspend () -> Boolean) {
    if (saving) return
    saving = true
    refresh()
    lifecycleScope.launch {
      try {
        status.setText(if (change()) R.string.text_engine_setting_saved else R.string.text_engine_setting_failed)
      } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        status.setText(R.string.text_engine_setting_failed)
      } finally {
        saving = false
        refresh()
      }
    }
  }

  private fun refresh() {
    startup.isEnabled = !saving
    toggle.isEnabled = !saving
    toggle.setText(if (preferences.enabled()) R.string.button_suspend_engine else R.string.button_enable_engine)
    findViewById<TextView>(R.id.engine_state).setText(
      if (preferences.enabled()) R.string.text_engine_enabled else R.string.text_engine_suspended)
  }
}
