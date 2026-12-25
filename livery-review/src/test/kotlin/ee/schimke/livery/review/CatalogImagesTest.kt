package ee.schimke.livery.review

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testScope
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.livery.publisher.compareTrees
import ee.schimke.composeai.rcplayer.protocol.RcBitmapData
import ee.schimke.livery.client.Bindings
import ee.schimke.livery.protocol.NamedValue
import ee.schimke.livery.publisher.CompatibilityCheck
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

val CatalogImagesTest by testSuite(testConfig = TestConfig.testScope(isEnabled = false)) {
  testFixture {
    object {
      val catalog = CompatibilityCheck.compareTrees(sample, Files.createTempDirectory("empty").toFile()).after!!

      // banner-bold ships assets/hero.png.
      val hero = catalog.manifest.assets.first { it.kind == ee.schimke.livery.protocol.AssetKind.Image }.sha256
    }
  } asContextForEach {
    test("an asset is drawn from the catalog") {
      val image = assertNotNull(CatalogImages(catalog, Bindings(emptyMap())).load(url("asset:$hero")))
      assertEquals(true, image.width > 0)
    }

    test("an image value goes through the example") {
      val bindings = Bindings(mapOf("hero" to NamedValue.Image("asset:$hero")))
      assertNotNull(CatalogImages(catalog, bindings).load(url("livery:value/hero")))
      assertNull(CatalogImages(catalog, Bindings(emptyMap())).load(url("livery:value/hero")), "no value, no image")
    }

    test("a templates fonts come from the catalog") {
      val banner = catalog.manifest.templates.single { it.designId == "banner-bold" }
      val fonts = CatalogFonts.forTemplate(catalog, banner)
      kotlin.test.assertTrue("Placeholder Sans" in fonts.families, fonts.families.toString())
      val tile = catalog.manifest.templates.first { it.designId == "tile-default" }
      kotlin.test.assertTrue("Placeholder Sans" !in CatalogFonts.forTemplate(catalog, tile).families)
    }

    test("an asset the catalog lacks draws nothing") {
      assertNull(CatalogImages(catalog, Bindings(emptyMap())).load(url("asset:" + "0".repeat(64))))
    }
  }
}

private val sample by lazy { File(requireNotNull(System.getProperty("livery.samples")) { "run through Gradle: gradle/sample-catalogs.gradle.kts" }).canonicalFile }

private fun url(u: String) = RcBitmapData(imageId = 1, width = 10, height = 10, type = 0, encoding = RcBitmapData.ENCODING_URL, data = u.encodeToByteArray())
