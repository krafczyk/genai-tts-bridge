/* SPDX-License-Identifier: Apache-2.0 */
package org.genaitts.bridge

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class LazySpeechClientTest {
  @Test fun idleAndRepeatedCleanupNeverOpenAClient() {
    var created = 0
    val owner = LazySpeechClient({ true }) { created++; Client() }
    assertNull(owner.peek())
    owner.close()
    owner.close()
    assertEquals(0, created)
    val first = owner.get()
    assertSame(first, owner.get())
    owner.close()
    owner.close()
    assertEquals(1, first.closes)
    assertNull(owner.peek())
    owner.get()
    assertEquals(2, created)
    owner.close()
  }

  @Test fun suspensionRejectsExistingAndNewClientsUntilExplicitEnablement() {
    var enabled = false
    var created = 0
    val owner = LazySpeechClient({ enabled }) { created++; Client() }
    assertThrows(IllegalStateException::class.java) { owner.get() }
    assertEquals(0, created)
    enabled = true
    val first = owner.get()
    enabled = false
    assertThrows(IllegalStateException::class.java) { owner.get() }
    assertSame(first, owner.peek())
    owner.close()
    assertEquals(1, first.closes)
    assertThrows(IllegalStateException::class.java) { owner.get() }
    assertEquals(1, created)
  }

  @Test fun failedCreationAndCloseDoNotLeaveReusableBrokenClients() {
    var attempts = 0
    val owner = LazySpeechClient({ true }) {
      attempts++
      if (attempts == 1) throw IOException("construction failure")
      Client(failClose = true)
    }
    assertThrows(IOException::class.java) { owner.get() }
    assertNull(owner.peek())
    val client = owner.get()
    assertThrows(IOException::class.java) { owner.close() }
    assertNull(owner.peek())
    owner.close()
    assertEquals(1, client.closes)
  }

  private class Client(private val failClose: Boolean = false) : AutoCloseable {
    var closes = 0
    override fun close() { closes++; if (failClose) throw IOException("close failure") }
  }
}
