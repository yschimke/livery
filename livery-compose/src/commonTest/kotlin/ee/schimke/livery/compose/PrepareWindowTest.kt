package ee.schimke.livery.compose

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertTrue

val PrepareWindowTest by testSuite {
  test("ahead of the last visible item") {
    assertEquals(0..11, prepareWindow(first = 0, last = 3, count = 100, ahead = 8, behind = 0))
  }

  test("behind the first visible item too") {
    assertEquals(5..21, prepareWindow(first = 10, last = 13, count = 100, ahead = 8, behind = 5))
  }

  test("clipped to the items there are") {
    assertEquals(0..4, prepareWindow(first = 0, last = 2, count = 5, ahead = 8, behind = 3))
  }

  test("clipped at the start") {
    assertEquals(0..9, prepareWindow(first = 1, last = 1, count = 100, ahead = 8, behind = 4))
  }

  test("nothing when there are no items") {
    assertTrue(prepareWindow(first = 0, last = 0, count = 0, ahead = 8, behind = 0).isEmpty())
  }

  test("before the list has laid out it starts at the top") {
    assertEquals(0..8, prepareWindow(first = 0, last = 0, count = 50, ahead = 8, behind = 0))
  }

  test("a window past the end is empty") {
    assertTrue(prepareWindow(first = 20, last = 22, count = 10, ahead = 8, behind = 0).isEmpty())
  }
}
