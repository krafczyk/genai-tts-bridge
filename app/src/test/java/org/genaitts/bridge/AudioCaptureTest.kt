/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import java.io.File
import java.util.Properties
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AudioCaptureTest {
  @get:Rule val temporary = TemporaryFolder()

  @Test fun preservesChunkOrderAndRecordsMonotonicTimingsWithoutAssumingFormat() {
    val directory = temporary.newFolder()
    var now = 100L
    AudioCapture(directory, "en-US", "star02", 12) { now }.use { capture ->
      now = 150
      capture.status("START")
      now = 200
      capture.audio(byteArrayOf(0, -1, 2))
      now = 250
      capture.audio(byteArrayOf(3, 4))
      now = 300
      capture.status("DONE")
      capture.outcome = "completed"
    }
    assertArrayEquals(byteArrayOf(0, -1, 2, 3, 4), File(directory, "audio.bin").readBytes())
    assertEquals(
      "elapsed_ns\tevent\tbytes\n50\tSTART\t0\n100\taudio\t3\n150\taudio\t2\n200\tDONE\t0\n",
      File(directory, "events.tsv").readText(),
    )
    val metadata = metadata(directory)
    assertEquals("5", metadata.getProperty("audio_bytes"))
    assertEquals("2", metadata.getProperty("audio_chunks"))
    assertEquals("completed", metadata.getProperty("outcome"))
    assertEquals("unknown", metadata.getProperty("sample_rate_hz"))
    assertEquals("unknown", metadata.getProperty("channels"))
    assertEquals("unknown", metadata.getProperty("encoding"))
    assertNull(metadata.getProperty("requested_speech_rate"))
  }

  @Test fun interruptedCapturePreservesPartialAudioWithoutClaimingCompletion() {
    val directory = temporary.newFolder()
    assertThrows(IllegalStateException::class.java) {
      AudioCapture(directory, "en-US", "star04", 5).use {
        it.audio(byteArrayOf(1, 2))
        error("interrupted")
      }
    }
    assertEquals("interrupted", metadata(directory).getProperty("outcome"))
    assertArrayEquals(byteArrayOf(1, 2), File(directory, "audio.bin").readBytes())
  }

  @Test fun closeIsIdempotentAndClosedCaptureRejectsFurtherWrites() {
    val directory = temporary.newFolder()
    val capture = AudioCapture(directory, "en-US", "star05", 0)
    capture.outcome = "cancelled"
    capture.close()
    capture.close()
    assertEquals("cancelled", metadata(directory).getProperty("outcome"))
    assertThrows(IllegalStateException::class.java) { capture.audio(byteArrayOf(1)) }
  }

  @Test fun malformedStatusCannotInjectFakeEvents() {
    AudioCapture(temporary.newFolder(), "en-US", "star08", 0).use { capture ->
      assertThrows(IllegalArgumentException::class.java) { capture.status("DONE\naudio\t999") }
    }
  }

  private fun metadata(directory: File): Properties = Properties().apply {
    File(directory, "metadata.properties").inputStream().use { load(it) }
  }
}
