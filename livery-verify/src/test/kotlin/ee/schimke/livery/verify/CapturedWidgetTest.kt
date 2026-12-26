@file:Suppress("RestrictedApi", "RestrictedApiAndroidX")

package ee.schimke.livery.verify

import android.app.Activity
import androidx.compose.remote.creation.compose.layout.RemoteArrangement as AndroidxArrangement
import androidx.compose.remote.creation.compose.layout.RemoteColumn as AndroidxColumn
import androidx.compose.remote.creation.compose.layout.RemoteText as AndroidxText
import androidx.compose.remote.creation.compose.modifier.RemoteModifier as AndroidxModifier
import androidx.compose.remote.creation.compose.modifier.background as androidxBackground
import androidx.compose.remote.creation.compose.modifier.clickable as androidxClickable
import androidx.compose.remote.creation.compose.modifier.fillMaxSize as androidxFillMaxSize
import androidx.compose.remote.creation.compose.modifier.padding as androidxPadding
import androidx.compose.remote.creation.compose.state.rc as androidxRc
import androidx.compose.remote.creation.compose.state.rdp as androidxRdp
import androidx.compose.remote.creation.compose.state.rsp as androidxRsp
import androidx.compose.remote.creation.compose.text.RemoteFontWeight as AndroidxFontWeight
import androidx.compose.ui.graphics.Color
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.composeai.rccreation.compose.layout.RemoteArrangement
import ee.schimke.composeai.rccreation.compose.layout.RemoteCanvas
import ee.schimke.composeai.rccreation.compose.layout.RemoteColumn
import ee.schimke.composeai.rccreation.compose.layout.RemoteOffset
import ee.schimke.composeai.rccreation.compose.layout.RemoteSize
import ee.schimke.composeai.rccreation.compose.layout.RemoteText
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.background
import ee.schimke.composeai.rccreation.compose.modifier.clickable
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxSize
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.composeai.rccreation.compose.modifier.height
import ee.schimke.composeai.rccreation.compose.modifier.padding
import ee.schimke.composeai.rccreation.compose.state.RemoteColor
import ee.schimke.composeai.rccreation.compose.state.RemotePaint
import ee.schimke.composeai.rccreation.compose.state.rc
import ee.schimke.composeai.rccreation.compose.state.rdp
import ee.schimke.composeai.rccreation.compose.state.rf
import ee.schimke.composeai.rccreation.compose.state.rsp
import ee.schimke.composeai.rccreation.compose.text.RemoteFontWeight
import ee.schimke.composeai.rcplayer.protocol.RcDocument
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcHeader
import ee.schimke.composeai.rcplayer.protocol.RcHeaderValue
import ee.schimke.composeai.rcplayer.protocol.RcOpcodes
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.livery.capture.CapturedTemplate
import ee.schimke.livery.capture.CatalogContracts
import ee.schimke.livery.capture.DesignFolder
import ee.schimke.livery.capture.LiveryCapture as AndroidxCapture
import ee.schimke.livery.capture.LiveryValues as AndroidxValues
import ee.schimke.livery.capture.cmp.LiveryCapture
import ee.schimke.livery.capture.cmp.LiveryValues
import ee.schimke.livery.client.BindResult
import ee.schimke.livery.client.ContractBinder
import ee.schimke.livery.instantiate.InstantiateResult
import ee.schimke.livery.instantiate.TemplateInstantiator
import ee.schimke.livery.protocol.Contract
import ee.schimke.livery.protocol.SizeRange
import ee.schimke.livery.protocol.Surfaces
import ee.schimke.livery.protocol.Target
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.robolectric.Robolectric

/**
 * A launcher widget template captured through each binding, played on Android 16's own widget
 * player the way a widget provider publishes it: what makes a `widgets` capture from
 * `livery-capture-cmp`, which has no AndroidX `Profile` to capture with, a document the launcher
 * accepts. The same tile is written twice, once per creation API; an app can hold both.
 */
val CapturedWidgetTest by testSuite {
  robolectricTestSuite<CapturedWidgetTestContent>("API 36", testConfig = TestConfig.robolectric { sdk = 36 })
}

internal class CapturedWidgetTestContent : RobolectricTestSuiteContent({
  testFixture {
    object {
      val activity: Activity = Robolectric.buildActivity(Activity::class.java).setup().get()

      fun androidxTile(): CapturedTemplate = runBlocking {
        AndroidxCapture.capture(activity, launcher, 200, 100) {
          val v = AndroidxValues(contract)
          AndroidxColumn(
            AndroidxModifier.androidxFillMaxSize().androidxBackground(Color(0xFF1D1B20).androidxRc).androidxClickable(v.action("toggle")).androidxPadding(12.androidxRdp),
            verticalArrangement = AndroidxArrangement.spacedBy(4.androidxRdp),
          ) {
            AndroidxText(v.string("name"), color = Color.White.androidxRc, fontSize = 16.androidxRsp, fontWeight = AndroidxFontWeight.Bold)
            AndroidxText(v.string("state"), color = v.color("theme.primary", Color(0xFFD0BCFF)), fontSize = 14.androidxRsp)
          }
        }
      }

      fun played(template: CapturedTemplate, example: String, density: Float): IntArray = runBlocking {
        val bindings = assertIs<BindResult.Ok>(ContractBinder.bind(contract, contract.examples.getValue(example))).bindings
        val (w, h) = (200 * density).toInt() to (100 * density).toInt()
        val document = assertIs<InstantiateResult.Ok>(TemplateInstantiator { _, _, _ -> null }.instantiate(template.bytes, bindings, w, h, numericActions = true)).bytes
        val outcome = assertIs<PlatformWidgetPlayer.Outcome.Played>(PlatformWidgetPlayer.play(activity, document.toByteArray(), w, h), "$example plays")
        IntArray(w * h).also { outcome.image.getPixels(it, 0, w, 0, 0, w, h) }
      }
    }
  } asContextForEach {
    test("a cmp captured launcher widget plays on the platform player") {
      runBlocking {
        val tile = cmpTile()
        assertEquals(listOf("name", "state", "theme.primary"), tile.reads)
        assertEquals(listOf("toggle"), tile.emits)
        // Each of the contract's examples, written in as the widget provider writes it, then played.
        assertEquals(emptyList(), WidgetCatalogCheck.launcherWidgets(activity, catalogOf(tile), density = 2f))
        // And as it is, with none of rc-widget-launcher's recovery before the player.
        assertEquals(emptyList(), WidgetCatalogCheck.launcherWidgets(activity, catalogOf(tile), density = 2f, recover = false))
        // Text is the TextLayout Android 16 reads, never the CoreText (239) it fails a document on.
        val operations = RcDocumentCodec.decode(tile.bytes.toByteArray(), RcWireLimits()).operations.map { it.opcode }
        assertTrue(RcOpcodes.CORE_TEXT !in operations && RcOpcodes.LAYOUT_TEXT in operations, operations.toString())

      }
    }

    test("the contract has examples") { assertTrue(StatusTile.contract.examples.isNotEmpty()) }

    for (example in StatusTile.contract.examples.keys) for (density in listOf(1f, 2f)) {
      test("example '$example' at ${density}x draws what the androidx capture draws") {
        val cmp = played(cmpTile(), example, density)
        val androidx = played(androidxTile(), example, density)
        val text = androidx.count { it == 0xFFFFFFFF.toInt() }
        assertTrue(text > 20, "the AndroidX capture drew its white text ($text pixels)")
        assertEquals(0, cmp.indices.count { cmp[it] != androidx[it] }, "of ${cmp.size} pixels draw differently on the platform player")
      }
    }

    /**
     * The capture profile does what AndroidX's `widgetsProfile` does: the tile written through each
     * binding has the same header (the widgets and experimental profiles, no paint measuring, the same
     * size and version) and the same set of operations. (The writers differ in the order and number of
     * some, as BindingAgreementTest's report shows for the in-app captures, so counts are not compared.)
     */
    test("the launcher captures have the same header and operations") {
      val androidx = RcDocumentCodec.decode(androidxTile().bytes.toByteArray(), RcWireLimits())
      val cmp = RcDocumentCodec.decode(cmpTile().bytes.toByteArray(), RcWireLimits())
      // rc-players' writer also declares measure version 5 (header key 17), which AndroidX's alpha
      // writer leaves out; the rest of the header must agree (rc-players' own parity harness does the same).
      val measureVersions = cmp.header.properties.filter { it.key == RcHeader.FEATURE_MEASURE_VERSION }.map { it.value }
      assertEquals(listOf<RcHeaderValue>(RcHeaderValue.IntValue(RcHeader.MEASURE_VERSION_COMPOSITIONAL)), measureVersions, "the CMP capture's measure version")
      assertEquals(androidx.header, cmp.header.copy(properties = cmp.header.properties.filter { it.key != RcHeader.FEATURE_MEASURE_VERSION }), "the header")
      // alpha23's `clickable` also writes an empty AccessibilitySemantics (250), which androidx-main's, and so
      // rc-players', writes only for a role (rc-players' MIGRATING_CREATION.md, and its AndroidxPlayerParityTest).
      val withoutSemantics = { document: RcDocument -> document.operations.map { it.opcode }.toSortedSet() - RcOpcodes.ACCESSIBILITY_SEMANTICS }
      assertEquals(withoutSemantics(androidx), withoutSemantics(cmp), "the operations")
    }

    /**
     * Under a profile without `CoreText` the writer names a paint's font axis once, as a `wght` text
     * in the first canvas that paints, and later canvases read it. A launcher's player has to draw
     * the second canvas too, as it is handed over and after `rc-widget-launcher`'s recovery.
     */
    for (recover in listOf(true, false)) test("a second canvas plays on the platform player with recover=$recover") {
      runBlocking {
        val template = runBlocking {
          LiveryCapture.capture(launcher, 200, 100) {
            RemoteColumn(RemoteModifier.fillMaxSize()) {
              for (color in listOf(Color.Red, Color.Green)) {
                RemoteCanvas(RemoteModifier.fillMaxWidth().height(40.rdp)) {
                  drawRect(RemotePaint { this.color = RemoteColor(color) }, RemoteOffset(0f.rf, 0f.rf), RemoteSize(200f.rf, 40f.rf))
                }
              }
            }
          }
        }
        val bindings = assertIs<BindResult.Ok>(ContractBinder.bind(contract, contract.examples.getValue("on"))).bindings
        val document = assertIs<InstantiateResult.Ok>(TemplateInstantiator { _, _, _ -> null }.instantiate(template.bytes, bindings, 400, 200, numericActions = true)).bytes
        val outcome = assertIs<PlatformWidgetPlayer.Outcome.Played>(PlatformWidgetPlayer.play(activity, document.toByteArray(), 400, 200, recover = recover))
        val pixels = IntArray(400 * 200).also { outcome.image.getPixels(it, 0, 400, 0, 0, 400, 200) }
        val red = pixels.count { it == 0xFFFF0000.toInt() }
        val green = pixels.count { it == 0xFF00FF00.toInt() }
        assertTrue(red > 4000 && green > 4000, "both canvases draw (red $red, green $green)")

      }
    }
  }
})

/** In an object, as the suite reads it while its tests are registered. */
private object StatusTile {
  val samples: File = File("../samples/catalog")
  val contract: Contract = CatalogContracts.contract(samples, "live/status-tile@1")
}

private val samples: File get() = StatusTile.samples
private val contract: Contract get() = StatusTile.contract
private val launcher by lazy { Target(Surfaces.LAUNCHER_WIDGET, 7, listOf("widgets"), size = SizeRange(minWidthDp = 200, minHeightDp = 100)) }

private fun cmpTile(): CapturedTemplate = runBlocking {
  LiveryCapture.capture(launcher, 200, 100) {
    val v = LiveryValues(contract)
    RemoteColumn(
      RemoteModifier.fillMaxSize().background(Color(0xFF1D1B20).rc).clickable(v.action("toggle")).padding(12.rdp),
      verticalArrangement = RemoteArrangement.spacedBy(4.rdp),
    ) {
      RemoteText(v.string("name"), color = Color.White.rc, fontSize = 16.rsp, fontWeight = RemoteFontWeight.Bold)
      RemoteText(v.string("state"), color = v.color("theme.primary", Color(0xFFD0BCFF)), fontSize = 14.rsp)
    }
  }
}

/** A catalog source tree holding [template] as `tile/launcher`, with the sample contract and its examples. */
private fun catalogOf(template: CapturedTemplate): File {
  val catalog = Files.createTempDirectory("catalog").toFile()
  File(catalog, "contracts").mkdirs()
  File(samples, "contracts/status-tile.json").copyTo(File(catalog, "contracts/status-tile.json"))
  val design = File(catalog, "designs/tile").apply { mkdirs() }
  File(design, "design.json").writeText("""{ "id": "tile", "contract": "live/status-tile@1", "title": "Tile" }""")
  DesignFolder(design).write(mapOf("launcher" to template))
  return catalog
}
