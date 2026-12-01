/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** Single-producer/single-consumer exact PCM spool, owned until both have stopped. */
internal interface ReaderPcmBuffer : AutoCloseable {
  val size: Long

  /** Appends [bytes]; throws IOException on storage failure/cap. Never waits for playback. */
  fun write(bytes: ByteArray)

  /** Seals writing after successful provider cleanup. Does not reset the consumer's position. */
  fun finishWriting()

  /** Reads available bytes into [target]: 0 means wait for production, -1 means sealed verified EOF. */
  fun read(target: ByteArray): Int
}

/**
 * Private growing PCM spool beneath [directory], capped by [maximumBytes] (default 64 MiB).
 * Short synchronized positional I/O publishes whole writes; neither writer nor reader may hold
 * this object's monitor during Android output callbacks. Memory is independent of utterance length.
 * Reads verify physical length and never treat a temporary lack of data as EOF. No resampling or
 * truncation; storage/cap/length failures throw IOException, lifecycle misuse IllegalStateException.
 * [close] closes/deletes after producer and consumer stop, preserving cleanup failures. Process death
 * may leave reader-buffer-*.pcm orphans for scoped service-startup cleanup.
 */
internal class FileReaderPcmBuffer(
  directory: File,
  private val maximumBytes: Long = 64L * 1024 * 1024,
) : ReaderPcmBuffer {
  private val file: File
  private val data: RandomAccessFile
  private var written = 0L
  private var replayed = 0L
  private var sealed = false
  private var closed = false
  override val size: Long @Synchronized get() = written

  init {
    require(maximumBytes > 0)
    if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot create reader buffer directory")
    file = File.createTempFile("reader-buffer-", ".pcm", directory)
    try {
      data = RandomAccessFile(file, "rw")
    } catch (error: Exception) {
      if (!file.delete()) error.addSuppressed(IOException("Reader buffer cleanup failed"))
      throw error
    }
  }

  @Synchronized override fun write(bytes: ByteArray) {
    check(!closed && !sealed)
    if (bytes.size.toLong() > maximumBytes - written) throw IOException("Reader buffer limit exceeded")
    data.seek(written)
    data.write(bytes)
    written += bytes.size
  }

  @Synchronized override fun finishWriting() {
    check(!closed && !sealed)
    if (data.length() != written) throw IOException("Reader buffer size mismatch")
    sealed = true
  }

  @Synchronized override fun read(target: ByteArray): Int {
    check(!closed && target.isNotEmpty())
    if (data.length() != written) throw IOException("Reader buffer size mismatch")
    val count = minOf(target.size.toLong(), written - replayed).toInt()
    if (count == 0) return if (sealed) -1 else 0
    data.seek(replayed)
    data.readFully(target, 0, count)
    replayed += count
    return count
  }

  @Synchronized override fun close() {
    if (closed) return
    closed = true
    var failure: Exception? = null
    try { data.close() } catch (error: Exception) { failure = error }
    if (file.exists() && !file.delete()) {
      val error = IOException("Reader buffer cleanup failed")
      val earlier = failure
      if (earlier == null) failure = error else earlier.addSuppressed(error)
    }
    failure?.let { throw it }
  }
}
