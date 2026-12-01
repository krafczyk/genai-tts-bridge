/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import android.speech.tts.SynthesisCallback
import android.speech.tts.TextToSpeech
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderErrorCallbackTest {
  @Test fun failureBeforeStartDispatchesErrorWithoutFabricatingAudio() {
    val callback = Callback()
    val thread = Thread.currentThread().id
    finishReaderError(callback, TextToSpeech.ERROR_OUTPUT)
    assertEquals(listOf("error:-5", "done"), callback.calls)
    assertEquals(listOf(TextToSpeech.ERROR_OUTPUT), callback.deliveredErrors)
    assertTrue(callback.hasFinished())
    assertEquals(setOf(thread), callback.threads.toSet())
  }

  @Test fun failureAfterStartKeepsErrorStatusWhenFinalizing() {
    val callback = Callback(started = true)
    finishReaderError(callback, TextToSpeech.ERROR_SYNTHESIS)
    assertEquals(listOf("error:-3", "done"), callback.calls)
    assertEquals(listOf(TextToSpeech.ERROR_SYNTHESIS), callback.deliveredErrors)
  }

  @Test fun callerStopAndAlreadyFinishedCallbacksAreLeftAlone() {
    val stopped = Callback()
    finishReaderError(stopped, TextToSpeech.STOPPED)
    assertTrue(stopped.calls.isEmpty())
    val finished = Callback(finished = true)
    finishReaderError(finished, TextToSpeech.ERROR_SERVICE)
    assertTrue(finished.calls.isEmpty())
  }

  @Test fun errorThatFinishesCallbackDoesNotReceiveSecondTerminalCall() {
    val callback = Callback(finishOnError = true)
    finishReaderError(callback, TextToSpeech.ERROR_SERVICE)
    assertEquals(listOf("error:-4"), callback.calls)
    finishReaderError(callback, TextToSpeech.ERROR_SYNTHESIS)
    assertEquals(listOf("error:-4"), callback.calls)
  }

  private class Callback(
    private var started: Boolean = false,
    private var finished: Boolean = false,
    private val finishOnError: Boolean = false,
  ) : SynthesisCallback {
    val calls = mutableListOf<String>()
    val threads = mutableListOf<Long>()
    val deliveredErrors = mutableListOf<Int>()
    private var status = TextToSpeech.SUCCESS
    private fun record(call: String) { calls.add(call); threads.add(Thread.currentThread().id) }
    override fun getMaxBufferSize() = 8_192
    override fun hasStarted() = started
    override fun hasFinished() = finished
    override fun start(sampleRateInHz: Int, audioFormat: Int, channelCount: Int): Int {
      record("start")
      started = true
      return TextToSpeech.SUCCESS
    }
    override fun audioAvailable(buffer: ByteArray, offset: Int, length: Int): Int {
      record("audio")
      return TextToSpeech.SUCCESS
    }
    override fun error() = error(TextToSpeech.ERROR_SYNTHESIS)
    override fun error(errorCode: Int) {
      record("error:$errorCode")
      status = errorCode
      if (finishOnError) { finished = true; deliveredErrors.add(status) }
    }
    override fun done(): Int {
      record("done")
      finished = true
      if (status != TextToSpeech.SUCCESS) deliveredErrors.add(status)
      return TextToSpeech.SUCCESS
    }
  }
}
