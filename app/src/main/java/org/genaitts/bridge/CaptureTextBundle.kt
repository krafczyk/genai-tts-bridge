/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64

/**
 * Losslessly wraps [archive] in an ASCII .txt file beneath [exportsDirectory] for text-only upload
 * interfaces. The header contains a version, original ZIP byte count, and SHA-256; a blank line
 * separates it from MIME-wrapped Base64 through EOF. This is encoding, not encryption: the complete
 * generated audio and metadata remain recoverable. The caller must use an immutable private archive.
 *
 * [checkActive] runs between bounded read chunks for cancellation. Returns a unique completed text
 * bundle; I/O/callback exceptions propagate and the new partial file is removed. Source and previous
 * exports are preserved. The second pass verifies the source did not change before accepting output.
 */
internal fun createCaptureTextBundle(
  archive: File,
  exportsDirectory: File,
  checkActive: () -> Unit = {},
): File {
  checkActive()
  if (!archive.isFile) throw IOException("Capture archive is missing")
  val expectedDigest = MessageDigest.getInstance("SHA-256")
  val expectedBytes = readCaptureChunks(archive, checkActive) { buffer, count ->
    expectedDigest.update(buffer, 0, count)
  }
  val expectedHash = expectedDigest.digest()
  if (!exportsDirectory.isDirectory && !exportsDirectory.mkdirs()) {
    throw IOException("Cannot create text export directory")
  }
  val bundle = File.createTempFile("capture-text-", ".txt", exportsDirectory)
  try {
    val actualDigest = MessageDigest.getInstance("SHA-256")
    var actualBytes: Long
    bundle.outputStream().buffered().use { output ->
      val header = "GENAI_TTS_CAPTURE_TEXT_V1\n" +
        "archive_bytes=$expectedBytes\n" +
        "archive_sha256=${expectedHash.joinToString("") { "%02x".format(it.toInt() and 255) }}\n" +
        "payload_encoding=base64\n\n"
      output.write(header.toByteArray(Charsets.US_ASCII))
      Base64.getMimeEncoder(76, byteArrayOf('\n'.code.toByte())).wrap(output).use { encoded ->
        actualBytes = readCaptureChunks(archive, checkActive) { buffer, count ->
          actualDigest.update(buffer, 0, count)
          encoded.write(buffer, 0, count)
        }
      }
    }
    if (actualBytes != expectedBytes || !MessageDigest.isEqual(expectedHash, actualDigest.digest())) {
      throw IOException("Capture archive changed during text export")
    }
    return bundle
  } catch (error: Exception) {
    bundle.delete()
    throw error
  }
}

private fun readCaptureChunks(
  file: File,
  checkActive: () -> Unit,
  consume: (ByteArray, Int) -> Unit,
): Long = file.inputStream().use { input ->
  val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
  var total = 0L
  while (true) {
    checkActive()
    val count = input.read(buffer)
    if (count < 0) break
    consume(buffer, count)
    total += count
  }
  total
}
