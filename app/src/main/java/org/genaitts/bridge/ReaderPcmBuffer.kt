/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Temporary exact PCM storage; single-request ownership, no interpretation, playback or export. */
internal interface ReaderPcmBuffer : AutoCloseable {
  val size: Long

  /** Appends [bytes] before replay; throws IOException on storage failure or the implementation's cap. */
  fun write(bytes: ByteArray)

  /** Finishes writing and opens exact replay from the beginning; failure must not publish success. */
  fun beginReplay()

  /** Fills [target] or returns the final short chunk; -1 is verified EOF. Requires beginReplay first. */
  fun read(target: ByteArray): Int
}

/**
 * Private per-request PCM spool beneath [directory], capped by [maximumBytes] (default 64 MiB).
 * Buffered file I/O keeps memory independent of utterance duration. Writes stop before exceeding
 * the cap; nothing is truncated or resampled. Replay verifies physical length and complete reads.
 * I/O/cap/truncation failures throw IOException; invalid lifecycle calls throw IllegalStateException.
 * [close] always attempts stream closure and deletion, preserving multiple failures as suppressed.
 * Process death can leave reader-buffer-*.pcm orphans for service-startup scoped cleanup.
 */
internal class FileReaderPcmBuffer(
  directory: File,
  private val maximumBytes: Long = 64L * 1024 * 1024,
) : ReaderPcmBuffer {
  private val file: File
  private var output: OutputStream? = null
  private var input: InputStream? = null
  private var replayed = 0L
  private var replaying = false
  private var closed = false
  override var size = 0L
    private set

  init {
    require(maximumBytes > 0)
    if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot create reader buffer directory")
    file = File.createTempFile("reader-buffer-", ".pcm", directory)
    try {
      output = file.outputStream().buffered()
    } catch (error: Exception) {
      if (!file.delete()) error.addSuppressed(IOException("Reader buffer cleanup failed"))
      throw error
    }
  }

  override fun write(bytes: ByteArray) {
    check(!closed && !replaying)
    if (bytes.size.toLong() > maximumBytes - size) throw IOException("Reader buffer limit exceeded")
    checkNotNull(output).write(bytes)
    size += bytes.size
  }

  override fun beginReplay() {
    check(!closed && !replaying)
    val writer = checkNotNull(output)
    output = null
    writer.close()
    if (file.length() != size) throw IOException("Reader buffer size mismatch")
    input = file.inputStream().buffered()
    replaying = true
  }

  override fun read(target: ByteArray): Int {
    check(!closed && replaying && target.isNotEmpty())
    val reader = checkNotNull(input)
    var count = 0
    while (count < target.size) {
      val next = reader.read(target, count, target.size - count)
      if (next < 0) break
      if (next == 0) throw IOException("Reader buffer made no progress")
      count += next
    }
    replayed += count
    if (replayed > size || (count < target.size && replayed != size)) {
      throw IOException("Reader buffer ended unexpectedly")
    }
    return if (count == 0) -1 else count
  }

  override fun close() {
    if (closed) return
    closed = true
    var failure: Exception? = null
    for (stream in listOfNotNull(input, output)) {
      try { stream.close() } catch (error: Exception) {
        val earlier = failure
        if (earlier == null) failure = error else earlier.addSuppressed(error)
      }
    }
    input = null
    output = null
    if (file.exists() && !file.delete()) {
      val error = IOException("Reader buffer cleanup failed")
      val earlier = failure
      if (earlier == null) failure = error else earlier.addSuppressed(error)
    }
    failure?.let { throw it }
  }
}
