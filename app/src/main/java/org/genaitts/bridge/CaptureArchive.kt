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
 * Includes audio.bin, events.tsv, metadata.properties, and only for declared Android file
 * experiments, synthesis.wav. Entry names are fixed; provider-file sizes must match metadata.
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
  val capture = latestCaptureDirectory(capturesDirectory, checkActive)
  val names = listOf("audio.bin", "events.tsv", "metadata.properties") +
    if (File(capture, "synthesis.wav").isFile &&
      captureMetadata(capture).getProperty("source") == "android_synthesize_to_file") {
      listOf("synthesis.wav")
    } else emptyList()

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

/**
 * Snapshots the latest finalized capture's successful provider file into [exportsDirectory].
 * Requires an Android file experiment marked completed with a matching positive file length;
 * does not select an older success when the latest capture failed or was an SDK preview.
 * Returns a unique private-cache WAV copy for an explicit document-picker save. Throws
 * [NoCaptureAvailableException] for ineligible captures, or I/O/[checkActive] errors; removes
 * partial snapshots and preserves source/prior exports. Caller must serialize capture/export.
 */
internal fun snapshotLatestSynthesisFile(
  capturesDirectory: File,
  exportsDirectory: File,
  checkActive: () -> Unit = {},
): File {
  val capture = latestCaptureDirectory(capturesDirectory, checkActive)
  val metadata = captureMetadata(capture)
  val source = File(capture, "synthesis.wav")
  if (metadata.getProperty("source") != "android_synthesize_to_file" ||
    metadata.getProperty("outcome") != "completed" || !source.isFile || source.length() == 0L) {
    throw NoCaptureAvailableException()
  }
  if (!exportsDirectory.isDirectory && !exportsDirectory.mkdirs()) {
    throw IOException("Cannot create capture export directory")
  }
  val snapshot = File.createTempFile("capture-audio-", ".wav", exportsDirectory)
  try {
    source.inputStream().use { input ->
      snapshot.outputStream().use { output ->
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
          checkActive()
          val count = input.read(buffer)
          if (count < 0) break
          output.write(buffer, 0, count)
        }
      }
    }
    checkActive()
    return snapshot
  } catch (error: Exception) {
    snapshot.delete()
    throw error
  }
}

private fun captureMetadata(directory: File) = Properties().apply {
  File(directory, "metadata.properties").inputStream().use { load(it) }
}

private fun latestCaptureDirectory(capturesDirectory: File, checkActive: () -> Unit): File {
  val names = listOf("audio.bin", "events.tsv", "metadata.properties")
  val capture = capturesDirectory.listFiles()?.filter { directory ->
    checkActive()
    if (!directory.isDirectory || !directory.name.startsWith("capture-")) return@filter false
    if (names.any { !File(directory, it).isFile }) return@filter false
    try {
      val metadata = captureMetadata(directory)
      val count = metadata.getProperty("audio_bytes")?.toLongOrNull()
      val fileCount = metadata.getProperty("synthesis_file_bytes")?.toLongOrNull()
      val fileValid = if (metadata.getProperty("source") == "android_synthesize_to_file") {
        fileCount != null && fileCount >= 0 && fileCount == File(directory, "synthesis.wav").length()
      } else true
      !metadata.getProperty("outcome").isNullOrBlank() &&
        count != null && count >= 0 && count == File(directory, "audio.bin").length() && fileValid
    } catch (_: IOException) {
      false
    } catch (_: IllegalArgumentException) {
      false
    }
  }?.maxWithOrNull(compareBy<File> { File(it, "metadata.properties").lastModified() }.thenBy { it.name })
    ?: throw NoCaptureAvailableException()

  checkActive()
  return capture
}
