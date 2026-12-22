package ee.schimke.livery.capture.cmp

import ee.schimke.livery.capture.CapturedTemplate
import ee.schimke.livery.capture.CatalogContracts
import ee.schimke.livery.capture.DesignFolder
import ee.schimke.livery.capture.cmp.fixtures.WearRows
import ee.schimke.livery.capture.cmp.fixtures.WearRowsSmall
import ee.schimke.livery.capture.cmp.fixtures.WearRowsVariant
import ee.schimke.livery.capture.cmp.samples.BannerClassic
import ee.schimke.livery.capture.cmp.samples.PollCard
import ee.schimke.livery.capture.cmp.samples.QuantityStepper
import ee.schimke.livery.protocol.SizeRange
import ee.schimke.livery.protocol.Surfaces
import ee.schimke.livery.protocol.Target
import java.io.File

/**
 * The sample catalogs' Compose-authored designs (`samples/SampleDesigns.kt`), each with its
 * catalog, contract, target and capture size, and where they go. The repository commits their
 * Kotlin, never their `.rc`: `:livery-capture-cmp:captureSamples` runs the `Sample*Test`s with
 * `livery.capture.out` set, and `:livery-capture-cmp:sampleCatalogs` lays the captures over
 * `samples/<catalog>/` in `livery-capture-cmp/build/samples/`, which every test, the CLI checks and
 * CI read. In the ordinary tests the property is unset, and a sample is captured and checked but
 * not written.
 */
internal object SampleCatalogs {
  /** The hand-written sample source trees (`samples/`), from this module's directory. */
  val source = File("../samples")

  /**
   * The target a sample is captured for: the in-app one the catalog holds, or, for
   * `BindingAgreementTest`'s comparison of the two bindings' launcher profiles, the same design as
   * a launcher widget. Never written into a catalog.
   */
  private fun target(launcher: Boolean, size: SizeRange) =
    if (launcher) Target(Surfaces.LAUNCHER_WIDGET, 7, listOf("widgets"), size = size) else Target(Surfaces.IN_APP, 7, listOf("androidx"), size = size)

  suspend fun bannerClassic(launcher: Boolean = false): CapturedTemplate {
    val contract = CatalogContracts.contract(File(source, "catalog"), "promo/banner@1")
    val target = target(launcher, SizeRange(minWidthDp = 280, maxWidthDp = 840))
    return LiveryCapture.capture(target, 360, 160, source = mapOf("design" to "banner-classic")) { BannerClassic(LiveryValues(contract)) }
  }

  suspend fun pollCard(launcher: Boolean = false): CapturedTemplate {
    val contract = CatalogContracts.contract(File(source, "catalog"), "social/poll@1")
    val target = target(launcher, SizeRange(minWidthDp = 280, maxWidthDp = 600))
    return LiveryCapture.capture(target, 360, 280, source = mapOf("design" to "poll-card")) { PollCard(LiveryValues(contract)) }
  }

  suspend fun quantityStepper(launcher: Boolean = false): CapturedTemplate {
    val contract = CatalogContracts.contract(File(source, "two-way"), "shop/quantity@1")
    val target = target(launcher, SizeRange(minWidthDp = 240, maxWidthDp = 600))
    return LiveryCapture.capture(target, 360, 80, source = mapOf("design" to "quantity-stepper")) { QuantityStepper(LiveryValues(contract)) }
  }

  /** `samples/wear`'s designs, some of them broken on purpose (`fixtures/WearRows.kt`): captured at a round 240 dp screen's containers. */
  suspend fun wearRows(variant: WearRowsVariant): Map<String, CapturedTemplate> {
    val contract = CatalogContracts.contract(File(source, "wear"), "review/rows@1")
    fun target(container: String) = Target(Surfaces.WEAR_WIDGET, 7, listOf("glance-wear"), container = container, theme = Target.baked(dark = true))
    val from = mapOf("design" to "rows")
    val large = LiveryCapture.capture(target("wear:large"), 160, 136, source = from) { WearRows(LiveryValues(contract), variant) }
    if (variant != WearRowsVariant.Sound) return mapOf("wear-large" to large)
    return mapOf("wear-large" to large, "wear-small" to LiveryCapture.capture(target("wear:small"), 200, 60, source = from) { WearRowsSmall(LiveryValues(contract)) })
  }

  fun write(catalog: String, design: String, templates: Map<String, CapturedTemplate>) {
    val out = System.getProperty("livery.capture.out") ?: return
    DesignFolder(File(out, "$catalog/designs/$design")).write(templates)
  }
}
