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

  @Test fun anotherAppVersionStartsWithNoQuarantine() = runTest {
    val store = MemoryKeyValueStore()
    CrashGuard(store, appVersion = "41").arm("a")
    assertTrue(CrashGuard(store, appVersion = "41").isQuarantined("a"))
    assertFalse(CrashGuard(store, appVersion = "42").isQuarantined("a"), "the update may have fixed the player")
    assertFalse(CrashGuard(store, appVersion = "42").isQuarantined("a"))
  }

  @Test fun aCrashInTheNewVersionIsQuarantinedAgain() = runTest {
    val store = MemoryKeyValueStore()
    CrashGuard(store, appVersion = "41").arm("a")
    CrashGuard(store, appVersion = "42").arm("a")
    assertTrue(CrashGuard(store, appVersion = "42").isQuarantined("a"))
  }

  @Test fun theSameVersionKeepsItsQuarantine() = runTest {
    val store = MemoryKeyValueStore()
    CrashGuard(store, appVersion = "41").arm("a")
    repeat(3) { assertTrue(CrashGuard(store, appVersion = "41").isQuarantined("a")) }
  }

  @Test fun noVersionKeepsTheQuarantineAcrossVersions() = runTest {
    val store = MemoryKeyValueStore()
    CrashGuard(store, appVersion = "41").arm("a")
    assertTrue(CrashGuard(store).isQuarantined("a"))
  }

  @Test fun onlyADrawnHashNeedsNoClaim() = runTest {
    val guard = CrashGuard(MemoryKeyValueStore())
    assertFalse(guard.hasDrawn("a"))
    guard.arm("a")
    assertFalse(guard.hasDrawn("a"), "armed by another card is not drawn")
    guard.drawn("a")
    assertTrue(guard.hasDrawn("a"))
  }

  @Test fun joiningTakesAClaimOnlyOnAnArmedHash() = runTest {
    val guard = CrashGuard(MemoryKeyValueStore())
    assertFalse(guard.tryJoin("a"), "no card holds a claim to join")
    guard.arm("a")
    assertTrue(guard.tryJoin("a"))
  }

  @Test fun aJoinedClaimKeepsTheMarkerAfterTheFirstCardLeaves() = runTest {
    val store = MemoryKeyValueStore()
    val guard = CrashGuard(store)
    guard.arm("a")
    assertTrue(guard.tryJoin("a"))
    // The card that armed it leaves before drawing; the one that joined is still about to draw.
    guard.release("a")
    assertTrue(CrashGuard(store).isQuarantined("a"))
  }

  @Test fun aReleasedClaimIsNotQuarantined() = runTest {
    val store = MemoryKeyValueStore()
    val guard = CrashGuard(store)
    assertTrue(guard.arm("a"))
    guard.release("a")
    assertEquals(null, store.get(CrashGuard.DRAWING))
    assertFalse(CrashGuard(store).isQuarantined("a"))
  }

  @Test fun aHashStaysArmedWhileAnyClaimOnItHolds() = runTest {
    val store = MemoryKeyValueStore()
    val guard = CrashGuard(store)
    // Two slots about to draw the same template; one leaves before its card draws.
    guard.arm("a")
    guard.arm("a")
    guard.release("a")
    assertTrue(CrashGuard(store).isQuarantined("a"), "the other card was still about to draw")
  }

  @Test fun aHashThatDrewHasNoClaimToRelease() = runTest {
    val store = MemoryKeyValueStore()
    val guard = CrashGuard(store)
    guard.arm("a")
    guard.drawn("a")
    assertFalse(guard.arm("a"))
    guard.release("a")
    assertFalse(CrashGuard(store).isQuarantined("a"))
  }
}
