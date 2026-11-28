/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.ServiceConnection
import androidx.annotation.RequiresApi
import java.util.concurrent.Executor

/** Allows only explicitly Google-targeted bindings, rejecting implicit or conflicting destinations. */
internal fun isGoogleTtsBinding(packageName: String?, componentPackage: String?): Boolean =
  (packageName == GOOGLE_TTS_PACKAGE || componentPackage == GOOGLE_TTS_PACKAGE) &&
    (packageName == null || packageName == GOOGLE_TTS_PACKAGE) &&
    (componentPackage == null || componentPackage == GOOGLE_TTS_PACKAGE)

/**
 * Application-context wrapper enforcing Google-only direct service binds through public Android APIs.
 * Newer Android can bind via its system TTS manager without using Context.bindService; the owned
 * TextToSpeech client separately pins its fallback default to Google. Refused direct binds return
 * false; permitted binds propagate Android results/errors.
 * [getApplicationContext] retains the guard if the client normalizes its context. No reflection,
 * hidden constructor, system preference changes, or provider identity guesses are used.
 */
internal class GoogleTtsContext(context: Context) : ContextWrapper(context.applicationContext) {
  override fun getApplicationContext(): Context = this

  private fun permits(intent: Intent): Boolean =
    isGoogleTtsBinding(intent.`package`, intent.component?.packageName)

  override fun bindService(service: Intent, conn: ServiceConnection, flags: Int): Boolean =
    permits(service) && super.bindService(service, conn, flags)

  @RequiresApi(29)
  override fun bindService(service: Intent, flags: Int, executor: Executor, conn: ServiceConnection): Boolean =
    permits(service) && super.bindService(service, flags, executor, conn)

  @RequiresApi(34)
  override fun bindService(service: Intent, conn: ServiceConnection, flags: Context.BindServiceFlags): Boolean =
    permits(service) && super.bindService(service, conn, flags)

  @RequiresApi(34)
  override fun bindService(
    service: Intent, flags: Context.BindServiceFlags, executor: Executor, conn: ServiceConnection,
  ): Boolean = permits(service) && super.bindService(service, flags, executor, conn)
}
