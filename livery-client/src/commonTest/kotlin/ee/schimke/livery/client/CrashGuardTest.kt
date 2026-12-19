package ee.schimke.livery.client

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class CrashGuardTest {
  @Test fun aHashArmedWhenTheProcessEndedIsQuarantinedNextTime() = runTest {
    val store = MemoryKeyValueStore()
    CrashGuard(store).arm("a")
    val next = CrashGuard(store)
    assertTrue(next.isQuarantined("a"))
    // And on every launch after, until the catalog stops asking for it.
    assertTrue(CrashGuard(store).isQuarantined("a"))
  }

  @Test fun aHashThatDrewIsNotQuarantined() = runTest {
    val store = MemoryKeyValueStore()
    val guard = CrashGuard(store)
    guard.arm("a")
    guard.drawn("a")
    assertFalse(CrashGuard(store).isQuarantined("a"))
    assertEquals(null, store.get(CrashGuard.DRAWING))
  }

  @Test fun onlyTheFirstDrawOfAProcessIsArmed() = runTest {
    val store = MemoryKeyValueStore()
    val guard = CrashGuard(store)
    guard.arm("a")
    guard.drawn("a")
    guard.arm("a")
    assertFalse(CrashGuard(store).isQuarantined("a"))
  }

  @Test fun theQuarantineReadInAProcessDoesNotGrowWithThatProcessesMarkers() = runTest {
    val store = MemoryKeyValueStore()
    val guard = CrashGuard(store)
    assertEquals(emptySet(), guard.quarantined())
    guard.arm("b")
    // "b" is drawing in this process, not a crash of an earlier one.
    assertFalse(guard.isQuarantined("b"))
  }

  @Test fun theQuarantineIsBounded() = runTest {
    val store = MemoryKeyValueStore()
    repeat(5) { i -> CrashGuard(store, maxQuarantined = 3).also { it.arm("t$i") } }
    assertEquals(setOf("t2", "t3", "t4"), CrashGuard(store, maxQuarantined = 3).quarantined())
  }

  @Test fun clearForgetsEveryHash() = runTest {
    val store = MemoryKeyValueStore()
    CrashGuard(store).arm("a")
    CrashGuard(store).clear()
    assertFalse(CrashGuard(store).isQuarantined("a"))
  }
}
