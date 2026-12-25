package ee.schimke.livery.client

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

val CrashGuardTest by testSuite {
  test("a hash armed when the process ended is quarantined next time") {
    val store = MemoryKeyValueStore()
    CrashGuard(store).arm("a")
    val next = CrashGuard(store)
    assertTrue(next.isQuarantined("a"))
    // And on every launch after, until the catalog stops asking for it.
    assertTrue(CrashGuard(store).isQuarantined("a"))
  }

  test("a hash that drew is not quarantined") {
    val store = MemoryKeyValueStore()
    val guard = CrashGuard(store)
    guard.arm("a")
    guard.drawn("a")
    assertFalse(CrashGuard(store).isQuarantined("a"))
    assertEquals(null, store.get(CrashGuard.DRAWING))
  }

  test("only the first draw of a process is armed") {
    val store = MemoryKeyValueStore()
    val guard = CrashGuard(store)
    guard.arm("a")
    guard.drawn("a")
    guard.arm("a")
    assertFalse(CrashGuard(store).isQuarantined("a"))
  }

  test("the quarantine read in a process does not grow with that processes markers") {
    val store = MemoryKeyValueStore()
    val guard = CrashGuard(store)
    assertEquals(emptySet(), guard.quarantined())
    guard.arm("b")
    // "b" is drawing in this process, not a crash of an earlier one.
    assertFalse(guard.isQuarantined("b"))
  }

  test("the quarantine is bounded") {
    val store = MemoryKeyValueStore()
    repeat(5) { i -> CrashGuard(store, maxQuarantined = 3).also { it.arm("t$i") } }
    assertEquals(setOf("t2", "t3", "t4"), CrashGuard(store, maxQuarantined = 3).quarantined())
  }

  test("clear forgets every hash") {
    val store = MemoryKeyValueStore()
    CrashGuard(store).arm("a")
    CrashGuard(store).clear()
    assertFalse(CrashGuard(store).isQuarantined("a"))
  }

  test("another app version starts with no quarantine") {
    val store = MemoryKeyValueStore()
    CrashGuard(store, appVersion = "41").arm("a")
    assertTrue(CrashGuard(store, appVersion = "41").isQuarantined("a"))
    assertFalse(CrashGuard(store, appVersion = "42").isQuarantined("a"), "the update may have fixed the player")
    assertFalse(CrashGuard(store, appVersion = "42").isQuarantined("a"))
  }

  test("a crash in the new version is quarantined again") {
    val store = MemoryKeyValueStore()
    CrashGuard(store, appVersion = "41").arm("a")
    CrashGuard(store, appVersion = "42").arm("a")
    assertTrue(CrashGuard(store, appVersion = "42").isQuarantined("a"))
  }

  test("the same version keeps its quarantine") {
    val store = MemoryKeyValueStore()
    CrashGuard(store, appVersion = "41").arm("a")
    repeat(3) { assertTrue(CrashGuard(store, appVersion = "41").isQuarantined("a")) }
  }

  test("no version keeps the quarantine across versions") {
    val store = MemoryKeyValueStore()
    CrashGuard(store, appVersion = "41").arm("a")
    assertTrue(CrashGuard(store).isQuarantined("a"))
  }

  test("only a drawn hash needs no claim") {
    val guard = CrashGuard(MemoryKeyValueStore())
    assertFalse(guard.hasDrawn("a"))
    guard.arm("a")
    assertFalse(guard.hasDrawn("a"), "armed by another card is not drawn")
    guard.drawn("a")
    assertTrue(guard.hasDrawn("a"))
  }

  test("joining takes a claim only on an armed hash") {
    val guard = CrashGuard(MemoryKeyValueStore())
    assertFalse(guard.tryJoin("a"), "no card holds a claim to join")
    guard.arm("a")
    assertTrue(guard.tryJoin("a"))
  }

  test("a joined claim keeps the marker after the first card leaves") {
    val store = MemoryKeyValueStore()
    val guard = CrashGuard(store)
    guard.arm("a")
    assertTrue(guard.tryJoin("a"))
    // The card that armed it leaves before drawing; the one that joined is still about to draw.
    guard.release("a")
    assertTrue(CrashGuard(store).isQuarantined("a"))
  }

  test("a released claim is not quarantined") {
    val store = MemoryKeyValueStore()
    val guard = CrashGuard(store)
    assertTrue(guard.arm("a"))
    guard.release("a")
    assertEquals(null, store.get(CrashGuard.DRAWING))
    assertFalse(CrashGuard(store).isQuarantined("a"))
  }

  test("a hash stays armed while any claim on it holds") {
    val store = MemoryKeyValueStore()
    val guard = CrashGuard(store)
    // Two slots about to draw the same template; one leaves before its card draws.
    guard.arm("a")
    guard.arm("a")
    guard.release("a")
    assertTrue(CrashGuard(store).isQuarantined("a"), "the other card was still about to draw")
  }

  test("a hash that drew has no claim to release") {
    val store = MemoryKeyValueStore()
    val guard = CrashGuard(store)
    guard.arm("a")
    guard.drawn("a")
    assertFalse(guard.arm("a"))
    guard.release("a")
    assertFalse(CrashGuard(store).isQuarantined("a"))
  }
}
