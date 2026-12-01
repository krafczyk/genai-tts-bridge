/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderDiagnosticsTest {
  @Test fun boundedHistoryEvictsOldRequestsAndIgnoresLateUpdatesForThem() {
    val trace = ReaderTraceStore(capacity = 2, nanoTime = { 0L })
    val first = trace.begin(10, 100, 100, true)
    trace.begin(20, 120, 100, true)
    trace.begin(30, 160, 100, true)
    trace.voice(first, "en-us-x-star02")
    trace.finish(first, ReaderResult.PROVIDER_TIMEOUT, -4)
    val report = trace.render("test")
    assertTrue(report.contains("request_count=3\nretained_requests=2\n"))
    assertFalse(report.contains("request.1."))
    assertTrue(report.contains("request.2.text_length=20\n"))
    assertTrue(report.contains("request.3.text_length=30\n"))
    assertFalse(report.contains("en-us-x-star02"))
    assertFalse(report.contains("result=PROVIDER_TIMEOUT"))
  }

  @Test fun runningSnapshotSeparatesProviderDonePlaybackAndTerminalAcceptance() {
    val time = AtomicLong(0)
    val trace = ReaderTraceStore(nanoTime = time::get)
    val id = trace.begin(507, 100, 100, true)
    trace.voice(id, "en-us-x-star02")
    trace.provider(id, FileSynthesisEvent.Format(CaptureAudioFormat(24_000, 1, "pcm_s16le")))
    trace.provider(id, FileSynthesisEvent.Audio(byteArrayOf(1, 2, 3, 4)))
    time.set(1_000_000)
    val started = trace.phase(id, ReaderPhase.OUTPUT_AUDIO)
    time.set(4_000_000)
    trace.outputReturned(id, started, 4)
    trace.waited(id, 1_000_000)
    time.set(5_000_000)
    trace.provider(id, FileSynthesisEvent.Done)
    val running = trace.render("test")
    assertTrue(running.contains("result=RUNNING\n"))
    assertTrue(running.contains("provider_done_ms=5\n"))
    assertTrue(running.contains("provider_closed_ms=unknown\n"))
    assertTrue(running.contains("callback_done_accepted=unknown\n"))
    assertTrue(running.contains("provider_bytes=4\n"))
    assertTrue(running.contains("forwarded_bytes=4\n"))
    assertTrue(running.contains("output_callback_ms=3\n"))
    assertTrue(running.contains("provider_wait_ms=1\n"))
    time.set(6_000_000)
    trace.providerClosed(id, false)
    trace.callbackDone(id, true)
    trace.finish(id, ReaderResult.SUCCESS)
    time.set(100_000_000)
    val finished = trace.render("test")
    assertTrue(finished.contains("elapsed_ms=6\n"))
    assertTrue(finished.contains("result=SUCCESS\n"))
    assertTrue(finished.contains("provider_closed_ms=6\n"))
    assertTrue(finished.contains("callback_done_accepted=true\n"))
  }

  @Test fun concurrentProviderAndOutputCountsAreNotLost() {
    val trace = ReaderTraceStore(nanoTime = { 0L })
    val id = trace.begin(507, 100, 100, true)
    val executor = Executors.newFixedThreadPool(2)
    try {
      val provider = executor.submit {
        repeat(500) { trace.provider(id, FileSynthesisEvent.Audio(byteArrayOf(1, 2))) }
      }
      val output = executor.submit { repeat(500) { trace.outputReturned(id, 0L, 2) } }
      provider.get(5, TimeUnit.SECONDS)
      output.get(5, TimeUnit.SECONDS)
      val report = trace.render("test")
      assertTrue(report.contains("provider_bytes=1000\n"))
      assertTrue(report.contains("provider_chunks=500\n"))
      assertTrue(report.contains("forwarded_bytes=1000\n"))
    } finally {
      executor.shutdownNow()
    }
  }
}
