/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import java.io.File
import java.io.IOException
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** No finalized capture with the expected files, valid metadata, and consistent byte count exists. */
internal class NoCaptureAvailableException : IOException("No finalized capture available")

/**
 * Archives the latest finalized capture in [capturesDirectory] to a unique ZIP in [exportsDirectory].
 * Only audio.bin, events.tsv, and metadata.properties are included, under fixed entry names.
 * Latest means metadata-file modification time, with directory name breaking ties. Missing,
 * malformed, or inconsistent captures are skipped. Failed/cancelled captures, including zero-byte
 * audio, remain valid evidence; their recorded outcome is preserved rather than called successful.
 *
 * The caller must serialize export with capture writes. [checkActive] is called between files and
 * copy chunks so cancellation can interrupt I/O. Returns the finalized archive; raises
 * [NoCaptureAvailableException] when none qualify, or I/O/callback exceptions on failure. A failed
 * new archive is deleted; source captures and previous exports are never modified. Memory use is
 * bounded by a copy buffer. Exported audio contains spoken content and requires explicit user action.
 */
internal fun archiveLatestCapture(
  capturesDirectory: File,
  exportsDirectory: File,
  checkActive: () -> Unit = {},
): File {
  checkActive()
  val names = listOf("audio.bin", "events.tsv", "metadata.properties")
  val capture = capturesDirectory.listFiles()?.filter { directory ->
    checkActive()
    if (!directory.isDirectory || !directory.name.startsWith("capture-")) return@filter false
    if (names.any { !File(directory, it).isFile }) return@filter false
    try {
      val metadata = Properties().apply {
        File(directory, "metadata.properties").inputStream().use { load(it) }
      }
      val count = metadata.getProperty("audio_bytes")?.toLongOrNull()
      !metadata.getProperty("outcome").isNullOrBlank() &&
        count != null && count >= 0 && count == File(directory, "audio.bin").length()
    } catch (_: IOException) {
      false
    } catch (_: IllegalArgumentException) {
      false
    }
  }?.maxWithOrNull(compareBy<File> { File(it, "metadata.properties").lastModified() }.thenBy { it.name })
    ?: throw NoCaptureAvailableException()

  checkActive()
  if (!exportsDirectory.isDirectory && !exportsDirectory.mkdirs()) {
    throw IOException("Cannot create capture export directory")
  }
  val archive = File.createTempFile("${capture.name}-", ".zip", exportsDirectory)
  try {
    ZipOutputStream(archive.outputStream().buffered()).use { zip ->
      val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
      for (name in names) {
        checkActive()
        zip.putNextEntry(ZipEntry(name))
        File(capture, name).inputStream().use { input ->
          while (true) {
            checkActive()
            val count = input.read(buffer)
            if (count < 0) break
            zip.write(buffer, 0, count)
          }
        }
        zip.closeEntry()
      }
    }
    return archive
  } catch (error: Exception) {
    archive.delete()
    throw error
  }
}
