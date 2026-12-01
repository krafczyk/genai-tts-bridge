/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReaderPcmBufferTest {
  @get:Rule val temporary = TemporaryFolder()

  @Test fun exactPcmIsReplayedInFilledChunksAndDeletedAfterClosing() {
    val folder = temporary.newFolder()
    val expected = ByteArray(25_002) { (it % 251).toByte() }
    FileReaderPcmBuffer(folder).use { buffer ->
      buffer.write(expected.copyOfRange(0, 7))
      buffer.write(expected.copyOfRange(7, expected.size))
      assertEquals(expected.size.toLong(), buffer.size)
      buffer.finishWriting()
      val replayed = ByteArrayOutputStream()
      val chunk = ByteArray(8_192)
      val sizes = mutableListOf<Int>()
      while (true) {
        val size = buffer.read(chunk)
        if (size < 0) break
        sizes.add(size)
        replayed.write(chunk, 0, size)
      }
      assertEquals(listOf(8_192, 8_192, 8_192, 426), sizes)
      assertArrayEquals(expected, replayed.toByteArray())
      assertEquals(-1, buffer.read(chunk))
    }
    assertTrue(folder.listFiles().orEmpty().isEmpty())
  }

  @Test fun capRejectsBeforeWritingAndDoesNotTruncateTheAlreadyBufferedPrefix() {
    val folder = temporary.newFolder()
    val buffer = FileReaderPcmBuffer(folder, maximumBytes = 6)
    buffer.use {
      it.write(byteArrayOf(1, 2, 3, 4))
      assertThrows(IOException::class.java) { it.write(byteArrayOf(5, 6, 7, 8)) }
      assertEquals(4L, it.size)
      it.finishWriting()
      val bytes = ByteArray(8)
      assertEquals(4, it.read(bytes))
      assertArrayEquals(byteArrayOf(1, 2, 3, 4), bytes.copyOf(4))
    }
    buffer.close()
    assertTrue(folder.listFiles().orEmpty().isEmpty())
  }

  @Test fun truncatedOrAppendedBackingDataFailsInsteadOfSilentlyEndingOrExtendingAudio() {
    for (physicalSize in listOf(2L, 10L)) {
      val folder = temporary.newFolder()
      FileReaderPcmBuffer(folder).use {
        it.write(ByteArray(8) { index -> index.toByte() })
        it.finishWriting()
        RandomAccessFile(folder.listFiles()!!.single(), "rw").use { file -> file.setLength(physicalSize) }
        assertThrows(IOException::class.java) { it.read(ByteArray(16)) }
      }
      assertTrue(folder.listFiles().orEmpty().isEmpty())
    }
  }

  @Test fun unfinishedBuffersAreDeletedAndUnavailableDirectoriesFailCleanly() {
    val folder = temporary.newFolder()
    val buffer = FileReaderPcmBuffer(folder)
    buffer.write(ByteArray(20_000))
    buffer.close()
    buffer.close()
    assertTrue(folder.listFiles().orEmpty().isEmpty())
    val file = temporary.newFile()
    assertThrows(IOException::class.java) { FileReaderPcmBuffer(file) }
  }

  @Test fun growingReplayDistinguishesTemporaryUnderrunFromSealedEof() {
    val folder = temporary.newFolder()
    FileReaderPcmBuffer(folder).use {
      val bytes = ByteArray(8)
      assertEquals(0, it.read(bytes))
      it.write(byteArrayOf(1, 2))
      assertEquals(2, it.read(bytes))
      assertArrayEquals(byteArrayOf(1, 2), bytes.copyOf(2))
      assertEquals(0, it.read(bytes))
      it.write(byteArrayOf(3, 4, 5, 6))
      it.finishWriting()
      assertEquals(4, it.read(bytes))
      assertArrayEquals(byteArrayOf(3, 4, 5, 6), bytes.copyOf(4))
      assertEquals(-1, it.read(bytes))
      assertThrows(IllegalStateException::class.java) { it.write(byteArrayOf(7, 8)) }
    }
    assertTrue(folder.listFiles().orEmpty().isEmpty())
  }
}
