package ee.schimke.livery.firebase

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.livery.client.ImpressionRecord
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

val FirestoreIdsTest by testSuite {
  test("different records never share a document") {
    assertNotEquals(id("promo/a"), id("promo_a"))
    assertNotEquals(id("a", device = "x-1", at = 2), id("1-2-0-a", device = "x"))
    assertNotEquals(id("a", seq = 0), id("a", seq = 1))
  }

  test("the same record always has the same document") {
    assertEquals(id("promo/a"), id("promo/a"))
    assertEquals(64, id("promo/a").length)
  }
}

private fun id(rule: String, device: String = "phone", at: Long = 1, seq: Int = 0) = impressionDocumentId(ImpressionRecord(rule, at, device, seq))
