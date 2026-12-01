/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.activity.ComponentActivity

/**
 * Installed-version information with navigation to the separate reader-log activity.
 * Package-manager metadata identifies the app/provider builds; no engine, model or book is queried.
 * Resume refreshes package metadata. No file/logcat collection, text/audio capture or upload.
 */
class AboutActivity : ComponentActivity() {
  /** Creates the About screen and links its reader-log button to the separate log activity. */
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    setContentView(R.layout.activity_about)
    findViewById<Button>(R.id.open_reader_log).setOnClickListener {
      startActivity(Intent(this, ReaderLogActivity::class.java))
    }
  }

  /** Displays current installed app, SDK/provider and device metadata without querying synthesis. */
  override fun onResume() {
    super.onResume()
    findViewById<TextView>(R.id.about_versions).text = getString(
      R.string.about_versions, installedPackageVersion(this, packageName), packageName,
      getString(if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
        R.string.about_debug else R.string.about_release),
      Build.VERSION.RELEASE, Build.VERSION.SDK_INT, "${Build.MANUFACTURER} ${Build.MODEL}",
      installedPackageVersion(this, GOOGLE_TTS_PACKAGE), "1.0.0-alpha1",
    )
  }
}
