/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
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

class CaptureTextBundleTest {
  @get:Rule val temporary = TemporaryFolder()

  @Test fun textAttachmentLosslesslyRecoversZipWithMatchingSizeAndChecksum() {
    val archive = archive(ByteArray(4097) { it.toByte() })
    val original = archive.readBytes()
    val bundle = createCaptureTextBundle(archive, temporary.newFolder("exports"))
    val text = bundle.readText(Charsets.US_ASCII)
    val parts = text.split("\n\n", limit = 2)
    val lines = parts[0].lines()
    assertEquals("GENAI_TTS_CAPTURE_TEXT_V1", lines.first())
    val header = lines.drop(1).associate { it.substringBefore('=') to it.substringAfter('=') }
    val decoded = Base64.getMimeDecoder().decode(parts[1])
    assertArrayEquals(original, decoded)
    assertEquals(original.size.toString(), header["archive_bytes"])
    val digest = MessageDigest.getInstance("SHA-256").digest(decoded)
      .joinToString("") { "%02x".format(it.toInt() and 255) }
    assertEquals(digest, header["archive_sha256"])
    assertEquals("base64", header["payload_encoding"])
    assertEquals(4, lines.size)
    assertTrue(text.all { it.code < 128 })
    assertTrue(parts[1].lines().all { it.length <= 76 })
    assertTrue(bundle.name.endsWith(".txt"))
    assertArrayEquals(original, archive.readBytes())
  }

  @Test fun missingSourceDoesNotCreateDestination() {
    val exports = File(temporary.root, "exports")
    assertThrows(IOException::class.java) {
      createCaptureTextBundle(File(temporary.root, "missing.zip"), exports)
    }
    assertFalse(exports.exists())
  }

  @Test fun cancellationDuringHashingCreatesNoPartialTextFile() {
    val archive = archive(ByteArray(16_384) { it.toByte() })
    val exports = temporary.newFolder("exports")
    var checks = 0
    assertThrows(CancellationException::class.java) {
      createCaptureTextBundle(archive, exports) {
        if (++checks == 2) throw CancellationException("cancel hash")
      }
    }
    assertTrue(exports.listFiles()!!.isEmpty())
    assertTrue(archive.isFile)
  }

  @Test fun cancellationDuringEncodingDeletesOnlyNewPartialBundle() {
    val archive = archive(ByteArray(16_384) { it.toByte() })
    val original = archive.readBytes()
    val exports = temporary.newFolder("exports")
    val previous = File(exports, "previous.txt").apply { writeText("previous export") }
    assertThrows(CancellationException::class.java) {
      createCaptureTextBundle(archive, exports) {
        if (exports.listFiles()!!.any { it.name.startsWith("capture-text-") }) {
          throw CancellationException("cancel encode")
        }
      }
    }
    assertEquals(listOf(previous), exports.listFiles()!!.toList())
    assertEquals("previous export", previous.readText())
    assertArrayEquals(original, archive.readBytes())
  }

  @Test fun changedArchiveIsRejectedEvenWhenItsLengthIsUnchanged() {
    val archive = archive(byteArrayOf(1, 2, 3))
    val exports = temporary.newFolder("exports")
    var changed = false
    assertThrows(IOException::class.java) {
      createCaptureTextBundle(archive, exports) {
        if (!changed && exports.listFiles()!!.any { it.name.startsWith("capture-text-") }) {
          changed = true
          val modified = archive.readBytes()
          modified[0] = (modified[0].toInt() xor 1).toByte()
          archive.writeBytes(modified)
        }
      }
    }
    assertTrue(changed)
    assertTrue(exports.listFiles()!!.isEmpty())
  }

  @Test fun repeatedExportPreservesPreviouslyPreparedTextBundle() {
    val archive = archive(byteArrayOf(1, 2, 3))
    val exports = temporary.newFolder("exports")
    val first = createCaptureTextBundle(archive, exports)
    val original = first.readBytes()
    val second = createCaptureTextBundle(archive, exports)
    assertNotEquals(first, second)
    assertArrayEquals(original, first.readBytes())
    assertTrue(second.isFile)
  }

  @Test fun invalidDestinationDoesNotModifyArchive() {
    val archive = archive(byteArrayOf(1, 2, 3))
    val original = archive.readBytes()
    assertThrows(IOException::class.java) {
      createCaptureTextBundle(archive, temporary.newFile("not-a-directory"))
    }
    assertArrayEquals(original, archive.readBytes())
  }

  private fun archive(bytes: ByteArray): File = temporary.newFile("capture.zip").apply {
    ZipOutputStream(outputStream()).use { zip ->
      zip.putNextEntry(ZipEntry("audio.bin"))
      zip.write(bytes)
      zip.closeEntry()
      zip.putNextEntry(ZipEntry("metadata.properties"))
      zip.write("outcome=completed\nencoding=unknown\n".toByteArray())
      zip.closeEntry()
    }
  }
}
