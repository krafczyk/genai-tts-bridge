/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.pm.PackageInfoCompat

/**
 * Returns installed [packageName]'s version name and long build code through [context]'s package
 * manager. Missing/invisible packages return a fixed marker. Does not bind a TTS engine or read
 * model/request data; other package-manager failures propagate.
 */
internal fun installedPackageVersion(context: Context, packageName: String): String = try {
  context.packageManager.getPackageInfo(packageName, 0).let {
    "${it.versionName ?: "unknown"} (${PackageInfoCompat.getLongVersionCode(it)})"
  }
} catch (_: PackageManager.NameNotFoundException) {
  "NOT_INSTALLED_OR_NOT_VISIBLE"
}
