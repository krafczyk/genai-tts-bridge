/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import java.io.File
import java.io.IOException
import java.util.Properties
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CaptureArchiveTest {
  @get:Rule val temporary = TemporaryFolder()

  @Test fun exportsLatestValidCaptureExactlyAndExcludesOtherPrivateFiles() {
    val captures = temporary.newFolder("captures")
    val exports = File(temporary.root, "exports")
    capture(captures, "older", byteArrayOf(1), modified = 1_000)
    val latest = capture(captures, "newer", byteArrayOf(0, -1, 2, 3), modified = 2_000)
    File(latest, "private.txt").writeText("not intended for export")
    val originalMetadata = File(latest, "metadata.properties").readBytes()

    val archive = archiveLatestCapture(captures, exports)

    ZipFile(archive).use { zip ->
      assertEquals(setOf("audio.bin", "events.tsv", "metadata.properties"), zip.entries().asSequence().map { it.name }.toSet())
      assertArrayEquals(byteArrayOf(0, -1, 2, 3), zip.getInputStream(zip.getEntry("audio.bin")).use { it.readBytes() })
      assertArrayEquals(originalMetadata, zip.getInputStream(zip.getEntry("metadata.properties")).use { it.readBytes() })
      assertEquals("elapsed_ns\tevent\tbytes\n", zip.getInputStream(zip.getEntry("events.tsv")).bufferedReader().use { it.readText() })
    }
    assertArrayEquals(byteArrayOf(0, -1, 2, 3), File(latest, "audio.bin").readBytes())
    assertTrue(File(latest, "private.txt").isFile)
  }

  @Test fun zeroByteFailedCaptureIsPreservedAsEvidenceWithoutChangingOutcome() {
    val captures = temporary.newFolder("captures")
    capture(captures, "success", byteArrayOf(1, 2), modified = 1_000)
    capture(captures, "failed", byteArrayOf(), modified = 2_000, outcome = "sdk_error_-9")

    ZipFile(archiveLatestCapture(captures, File(temporary.root, "exports"))).use { zip ->
      assertEquals(0L, zip.getEntry("audio.bin").size)
      val metadata = Properties().apply {
        zip.getInputStream(zip.getEntry("metadata.properties")).use { load(it) }
      }
      assertEquals("sdk_error_-9", metadata.getProperty("outcome"))
      assertEquals("0", metadata.getProperty("audio_bytes"))
    }
  }

  @Test fun ignoresUnfinishedMalformedOrInconsistentCaptures() {
    val captures = temporary.newFolder("captures")
    capture(captures, "valid", byteArrayOf(42), modified = 1_000)
    val malformed = capture(captures, "malformed", byteArrayOf(2), modified = 2_000)
    File(malformed, "metadata.properties").writeText("outcome=completed\naudio_bytes=\\uZZZZ\n")
    capture(captures, "truncated", byteArrayOf(3), modified = 3_000, declaredBytes = "123")
    val incomplete = capture(captures, "incomplete", byteArrayOf(4), modified = 4_000)
    File(incomplete, "events.tsv").delete()
    val unfinished = capture(captures, "unfinished", byteArrayOf(5), modified = 5_000)
    File(unfinished, "metadata.properties").delete()
    capture(captures, "blank-outcome", byteArrayOf(6), modified = 6_000, outcome = "")

    ZipFile(archiveLatestCapture(captures, File(temporary.root, "exports"))).use { zip ->
      assertArrayEquals(byteArrayOf(42), zip.getInputStream(zip.getEntry("audio.bin")).use { it.readBytes() })
    }
  }

  @Test fun noFinalizedCaptureDoesNotCreateAnExport() {
    val exports = File(temporary.root, "exports")
    assertThrows(NoCaptureAvailableException::class.java) {
      archiveLatestCapture(File(temporary.root, "missing"), exports)
    }
    assertFalse(exports.exists())
  }

  @Test fun invalidExportDestinationFailsWithoutModifyingSource() {
    val captures = temporary.newFolder("captures")
    val source = capture(captures, "valid", byteArrayOf(1, 2), modified = 1_000)
    val blockedDestination = temporary.newFile("not-a-directory")
    assertThrows(IOException::class.java) { archiveLatestCapture(captures, blockedDestination) }
    assertArrayEquals(byteArrayOf(1, 2), File(source, "audio.bin").readBytes())
  }

  @Test fun cancellationDuringCopyRemovesPartialArchiveAndPreservesSource() {
    val captures = temporary.newFolder("captures")
    val exports = temporary.newFolder("exports")
    val bytes = ByteArray(256 * 1024) { (it % 251).toByte() }
    val source = capture(captures, "large", bytes, modified = 1_000)
    var checks = 0
    assertThrows(CancellationException::class.java) {
      archiveLatestCapture(captures, exports) {
        if (++checks == 6) throw CancellationException("cancel export")
      }
    }
    assertTrue(exports.listFiles()!!.isEmpty())
    assertArrayEquals(bytes, File(source, "audio.bin").readBytes())
  }

  @Test fun subsequentExportDoesNotOverwritePreviouslySharedArchive() {
    val captures = temporary.newFolder("captures")
    val exports = temporary.newFolder("exports")
    capture(captures, "valid", byteArrayOf(1, 2), modified = 1_000)
    val first = archiveLatestCapture(captures, exports)
    val original = first.readBytes()
    val second = archiveLatestCapture(captures, exports)
    assertNotEquals(first, second)
    assertArrayEquals(original, first.readBytes())
    assertTrue(second.isFile)
  }

  @Test fun fileExperimentExportsActualProviderFileButLegacyCaptureDoesNot() {
    val captures = temporary.newFolder("captures")
    val source = capture(captures, "file", byteArrayOf(1, 2), modified = 1_000)
    File(source, "synthesis.wav").writeBytes(byteArrayOf(9, 8, 7))
    File(source, "metadata.properties").appendText("source=android_synthesize_to_file\nsynthesis_file_bytes=3\n")
    ZipFile(archiveLatestCapture(captures, File(temporary.root, "exports"))).use { zip ->
      assertEquals(setOf("audio.bin", "events.tsv", "metadata.properties", "synthesis.wav"),
        zip.entries().asSequence().map { it.name }.toSet())
      assertArrayEquals(byteArrayOf(9, 8, 7), zip.getInputStream(zip.getEntry("synthesis.wav")).use { it.readBytes() })
    }
    File(source, "metadata.properties").writeText("outcome=completed\naudio_bytes=2\n")
    ZipFile(archiveLatestCapture(captures, File(temporary.root, "exports"))).use { zip ->
      assertEquals(3, zip.size())
    }
  }

  @Test fun inconsistentProviderFileIsSkippedAndPartialFileCanBeSharedButNotSavedAsSuccess() {
    val captures = temporary.newFolder("captures")
    val source = capture(captures, "file", byteArrayOf(1, 2), modified = 1_000, outcome = "cancelled")
    File(source, "synthesis.wav").writeBytes(byteArrayOf(9))
    File(source, "metadata.properties").appendText("source=android_synthesize_to_file\nsynthesis_file_bytes=2\n")
    assertThrows(NoCaptureAvailableException::class.java) {
      archiveLatestCapture(captures, File(temporary.root, "exports"))
    }
    File(source, "metadata.properties").appendText("synthesis_file_bytes=1\n")
    assertTrue(archiveLatestCapture(captures, File(temporary.root, "exports")).isFile)
    assertThrows(NoCaptureAvailableException::class.java) {
      snapshotLatestSynthesisFile(captures, File(temporary.root, "exports"))
    }
  }

  @Test fun audioSnapshotPreservesSourceAndDoesNotSelectAnOlderSuccessAfterPreview() {
    val captures = temporary.newFolder("captures")
    val exports = temporary.newFolder("exports")
    val source = capture(captures, "file", byteArrayOf(1, 2), modified = 1_000)
    File(source, "synthesis.wav").writeBytes(byteArrayOf(9, 8, 7))
    File(source, "metadata.properties").apply {
      appendText("source=android_synthesize_to_file\nsynthesis_file_bytes=3\n")
      setLastModified(1_000)
    }
    val first = snapshotLatestSynthesisFile(captures, exports)
    assertArrayEquals(byteArrayOf(9, 8, 7), first.readBytes())
    assertNotEquals(first, snapshotLatestSynthesisFile(captures, exports))
    capture(captures, "newer-preview", byteArrayOf(1), modified = 2_000)
    assertThrows(NoCaptureAvailableException::class.java) { snapshotLatestSynthesisFile(captures, exports) }
    assertArrayEquals(byteArrayOf(9, 8, 7), first.readBytes())
    assertArrayEquals(byteArrayOf(9, 8, 7), File(source, "synthesis.wav").readBytes())
  }

  @Test fun cancellationRemovesOnlyTheNewAudioSnapshot() {
    val captures = temporary.newFolder("captures")
    val exports = temporary.newFolder("exports")
    val source = capture(captures, "file", byteArrayOf(1, 2), modified = 1_000)
    File(source, "synthesis.wav").writeBytes(ByteArray(32_768))
    File(source, "metadata.properties").appendText("source=android_synthesize_to_file\nsynthesis_file_bytes=32768\n")
    val prior = snapshotLatestSynthesisFile(captures, exports)
    var checks = 0
    assertThrows(CancellationException::class.java) {
      snapshotLatestSynthesisFile(captures, exports) {
        if (++checks == 5) throw CancellationException("cancel")
      }
    }
    assertEquals(listOf(prior), exports.listFiles()!!.toList())
  }

  private fun capture(
    root: File,
    name: String,
    bytes: ByteArray,
    modified: Long,
    outcome: String = "completed",
    declaredBytes: String = bytes.size.toString(),
  ): File = File(root, "capture-$name").apply {
    check(mkdir())
    File(this, "audio.bin").writeBytes(bytes)
    File(this, "events.tsv").writeText("elapsed_ns\tevent\tbytes\n")
    File(this, "metadata.properties").apply {
      writeText("outcome=$outcome\naudio_bytes=$declaredBytes\nencoding=unknown\n")
      check(setLastModified(modified))
    }
  }
}
