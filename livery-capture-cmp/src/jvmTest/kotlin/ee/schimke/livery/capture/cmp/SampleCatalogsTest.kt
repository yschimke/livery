package ee.schimke.livery.capture.cmp

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testScope
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.composeai.rccreation.compose.state.rs
import ee.schimke.livery.capture.cmp.fixtures.WearRowsVariant
import ee.schimke.livery.capture.CatalogContracts
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * Captures the sample catalogs' Compose-authored designs on the plain JVM, and, under
 * `./gradlew :livery-capture-cmp:sampleCatalogs`, writes them into the built sample catalogs.
 */
val SampleCatalogsTest by testSuite(testConfig = TestConfig.testScope(isEnabled = false)) {
  test("captures banner classic") {
    val templates = mapOf("in-app" to SampleCatalogs.bannerClassic())
    assertEquals(listOf("cta", "dismiss"), templates.getValue("in-app").emits)
    SampleCatalogs.write("catalog", "banner-classic", templates)
  }

  test("captures poll card") {
    val templates = mapOf("in-app" to SampleCatalogs.pollCard())
    assertEquals(listOf("vote"), templates.getValue("in-app").emits)
    SampleCatalogs.write("catalog", "poll-card", templates)
  }

  test("captures quantity stepper") {
    val templates = mapOf("in-app" to SampleCatalogs.quantityStepper())
    assertEquals(listOf("setQuantity"), templates.getValue("in-app").emits)
    SampleCatalogs.write("two-way", "quantity-stepper", templates)
  }

  test("captures wear rows") {
    val designs = mapOf(
      "rows" to WearRowsVariant.Sound, "rows-clipped" to WearRowsVariant.ClippedLabel,
      "rows-edge" to WearRowsVariant.EdgeAvatar, "rows-artwork" to WearRowsVariant.Artwork,
      "rows-artwork-edge" to WearRowsVariant.EdgeAvatarOverArtwork,
    )
    designs.forEach { (design, variant) ->
      val templates = SampleCatalogs.wearRows(variant)
      assertEquals(listOf("open"), templates.getValue("wear-large").emits)
      SampleCatalogs.write("wear", design, templates)
    }
  }

  test("set checks the action and the inputs type") {
    val v = LiveryValues(CatalogContracts.contract(File(SampleCatalogs.source, "two-way"), "shop/quantity@1"))
    assertEquals(
      "shop/quantity@1 action 'setQuantity' sets quantity, a int, not string",
      assertFailsWith<IllegalArgumentException> { v.set("setQuantity", "3".rs) }.message,
    )
  }
}
