@file:Suppress("RestrictedApi", "RestrictedApiAndroidX")

package ee.schimke.livery.capture

import androidx.compose.remote.creation.compose.state.rs
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.livery.capture.samples.BannerClassic
import ee.schimke.livery.capture.samples.PollCard
import ee.schimke.livery.capture.samples.QuantityStepper
import ee.schimke.livery.protocol.SizeRange
import ee.schimke.livery.protocol.Surfaces
import ee.schimke.livery.protocol.Target
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.runBlocking
import org.robolectric.RuntimeEnvironment

/**
 * The sample catalogs' designs captured through AndroidX's creation API. Their Kotlin is
 * livery-capture-cmp's `samples/SampleDesigns.kt`, compiled here against AndroidX's packages
 * (`generateAndroidxSamples`), with the same contracts, targets and sizes as that module's
 * `SampleCatalogs`: one template, authored through both bindings.
 */
val SampleDesignsTest by testSuite {
  robolectricTestSuite<SampleDesignsTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35; qualifiers = "mdpi" },
  )
}

internal class SampleDesignsTestContent : RobolectricTestSuiteContent({
  test("captures banner classic") {
    runBlocking {
      val contract = LiveryCapture.contract(catalog, "promo/banner@1")
      val target = Target(Surfaces.IN_APP, 7, listOf("androidx"), size = SizeRange(minWidthDp = 280, maxWidthDp = 840))
      val templates = mapOf("in-app" to LiveryCapture.capture(context, target, 360, 160, source = mapOf("design" to "banner-classic")) { BannerClassic(LiveryValues(contract)) })
      assertEquals(listOf("cta", "dismiss"), templates.getValue("in-app").emits)
      SampleCatalogs.write("catalog", "banner-classic", templates)
      val launcher = LiveryCapture.capture(context, target.asLauncher(), 360, 160) { BannerClassic(LiveryValues(contract)) }
      SampleCatalogs.writeLauncher("catalog", "banner-classic", launcher)

    }
  }

  test("captures poll card") {
    runBlocking {
      val contract = LiveryCapture.contract(catalog, "social/poll@1")
      val target = Target(Surfaces.IN_APP, 7, listOf("androidx"), size = SizeRange(minWidthDp = 280, maxWidthDp = 600))
      val templates = mapOf("in-app" to LiveryCapture.capture(context, target, 360, 280, source = mapOf("design" to "poll-card")) { PollCard(LiveryValues(contract)) })
      assertEquals(listOf("vote"), templates.getValue("in-app").emits)
      SampleCatalogs.write("catalog", "poll-card", templates)
      val launcher = LiveryCapture.capture(context, target.asLauncher(), 360, 280) { PollCard(LiveryValues(contract)) }
      SampleCatalogs.writeLauncher("catalog", "poll-card", launcher)

    }
  }

  test("captures quantity stepper") {
    runBlocking {
      val contract = LiveryCapture.contract(twoWay, "shop/quantity@1")
      val target = Target(Surfaces.IN_APP, 7, listOf("androidx"), size = SizeRange(minWidthDp = 240, maxWidthDp = 600))
      val templates = mapOf("in-app" to LiveryCapture.capture(context, target, 360, 80, source = mapOf("design" to "quantity-stepper")) { QuantityStepper(LiveryValues(contract)) })
      assertEquals(listOf("setQuantity"), templates.getValue("in-app").emits)
      SampleCatalogs.write("two-way", "quantity-stepper", templates)
      val launcher = LiveryCapture.capture(context, target.asLauncher(), 360, 80) { QuantityStepper(LiveryValues(contract)) }
      SampleCatalogs.writeLauncher("two-way", "quantity-stepper", launcher)

    }
  }

  test("set checks the action and the inputs type") {
    val v = LiveryValues(LiveryCapture.contract(twoWay, "shop/quantity@1"))
    assertEquals(
      "shop/quantity@1 action 'setQuantity' sets quantity, a int, not string",
      assertFailsWith<IllegalArgumentException> { v.set("setQuantity", "3".rs) }.message,
    )
  }
})

private val catalog = File("../samples/catalog")
private val twoWay = File("../samples/two-way")
private val context get() = RuntimeEnvironment.getApplication()

/** The same design as a launcher widget (the `widgets` profile: `widgetsProfile`). */
private fun Target.asLauncher() = Target(Surfaces.LAUNCHER_WIDGET, rcApiLevel, listOf("widgets"), size = size)
