/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

/**
 * Lazily owns one provider [T] from [factory] only while [allowed] permits explicit work.
 * Construction, lookup and release are serialized; [peek] never creates a connection. [close]
 * detaches before closing, propagates failure and is idempotent until a later explicit [get].
 * Callers cancel/join operations before closing; this does not make in-flight client calls safe
 * to close concurrently or promise provider-side GPU/model eviction.
 */
internal class LazySpeechClient<T : AutoCloseable>(
  private val allowed: () -> Boolean,
  private val factory: () -> T,
) : AutoCloseable {
  private var client: T? = null

  /** Returns an admitted client, constructing it only if needed; denied work throws without binding. */
  @Synchronized fun get(): T {
    check(allowed()) { "Engine suspended" }
    return client ?: factory().also { client = it }
  }

  /** Returns the existing client for Stop without creating one during lifecycle cleanup. */
  @Synchronized fun peek(): T? = client

  /** Releases the existing client once; even a failed close never reuses a possibly broken client. */
  @Synchronized override fun close() {
    val old = client
    client = null
    old?.close()
  }
}
