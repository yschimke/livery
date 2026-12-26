@file:Suppress("RestrictedApi", "RestrictedApiAndroidX")

package ee.schimke.livery.widgets.wear

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.view.View
import androidx.activity.ComponentActivity
import androidx.collection.MutableIntSet
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.remote.core.CoreDocument
import androidx.compose.remote.core.RemoteComposeBuffer
import androidx.compose.remote.creation.compose.layout.RemoteCollapsibleColumn
import androidx.compose.remote.creation.compose.layout.RemoteFitBox
import androidx.compose.remote.creation.compose.layout.RemoteText
import androidx.compose.remote.creation.compose.modifier.RemoteModifier
import androidx.compose.remote.creation.compose.modifier.alpha
import androidx.compose.remote.creation.compose.state.rc
import androidx.compose.remote.creation.compose.state.rf
import androidx.compose.remote.creation.compose.state.rs
import androidx.compose.remote.player.compose.ExperimentalRemotePlayerApi
import androidx.compose.remote.player.compose.RemoteComposePlayerFlags
import androidx.compose.remote.player.compose.embedded.RcPlayer
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.glance.wear.WearWidgetBrush
import androidx.glance.wear.WearWidgetData
import androidx.glance.wear.WearWidgetDocument
import androidx.glance.wear.core.ContainerInfo
import androidx.glance.wear.core.RendererVersion
import androidx.glance.wear.core.WearWidgetParams
import androidx.glance.wear.core.WearWidgetRawContent
import androidx.glance.wear.core.WidgetInstanceId
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.composeai.rcplayer.compose.RcComposeTextRasterizer
import ee.schimke.composeai.rcplayer.edit.RcTargetProfiles
import ee.schimke.composeai.rcplayer.edit.validateFor
import ee.schimke.composeai.rcplayer.protocol.RcDocument
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcOpcodes
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.livery.client.BindResult
import ee.schimke.livery.client.Clock
import ee.schimke.livery.client.ContractBinder
import ee.schimke.livery.client.FetchResult
import ee.schimke.livery.client.Fetcher
import ee.schimke.livery.client.ImageResolver
import ee.schimke.livery.client.JavaCrypto
import ee.schimke.livery.client.LoadedTemplate
import ee.schimke.livery.client.MemoryBlobStore
import ee.schimke.livery.client.MemoryKeyValueStore
import ee.schimke.livery.client.PlanResult
import ee.schimke.livery.client.RedirectingFetcher
import ee.schimke.livery.client.RenderPlan
import ee.schimke.livery.client.StaticSource
import ee.schimke.livery.client.TemplateRepository
import ee.schimke.livery.client.TrustPolicy
import ee.schimke.livery.instantiate.WidgetTap
import ee.schimke.livery.instantiate.WidgetTextImages
import ee.schimke.livery.protocol.Contract
import ee.schimke.livery.protocol.PlayerCapabilities
import ee.schimke.livery.protocol.Surfaces
import ee.schimke.livery.protocol.Target
import ee.schimke.livery.protocol.TemplateEntry
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment

/** `samples/wear`'s rows as a watch asks a [LiveryWearWidget] for them: planned, captured, and drawn once by AndroidX's Compose player. */
@OptIn(ExperimentalRemotePlayerApi::class)
val LiveryWearWidgetTest by testSuite {
  robolectricTestSuite<LiveryWearWidgetTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35; qualifiers = "w240dp-h240dp-round-xhdpi" },
  )
}

@OptIn(ExperimentalRemotePlayerApi::class)
internal class LiveryWearWidgetTestContent : RobolectricTestSuiteContent({
  testFixture { SampleRows() } asContextForEach {
    for (name in listOf("pixel", "galaxy")) test("the $name container is planned and captured at the size it reports") {
      val params = container(name)
      val widget = Rows()
      val drawn = document(capture(widget, params))
      assertEquals(params.widthDp to params.heightDp, widget.slots.single().frame.let { it.widthDp to it.heightDp })
      assertEquals((params.widthDp * 2).toInt() to (params.heightDp * 2).toInt(), drawn.size())
      assertEquals(LiveryWearWidget.frameOf(params), LiveryWearWidget.canvasOf(params))
    }

    /** What it plans, lays out and writes in the header is the whole tile the host paints, widened once. */
    test("a compatibility tile is planned and captured at the size it is painted") {
      val widget = Rows()
      val raw = capture(widget, tile)
      val slot = widget.slots.single()
      assertEquals(181.6f, slot.frame.widthDp, 0.001f)
      assertEquals(130.2272f, slot.frame.heightDp, 0.001f)
      assertEquals(slot.frame, LiveryWearWidget.canvasOf(tile))
      assertEquals(181 to 130, slot.query(contract.ref).let { it.widthDp to it.heightDp })
      // The same document as an ordinary container of that size gets: layout, constants and header.
      val whole = params(ContainerInfo.CONTAINER_TYPE_LARGE, tile.widthDp + 16f, tile.heightDp + 16f, 8f, 8f, 26f)
      assertContentEquals(capture(Rows(), whole).rcDocument, raw.rcDocument)

      // The app's fallback is drawn over the whole tile too.
      val fallback = capture(Rows().also { it.fails = true }, tile)
      assertEquals(document(raw).size(), document(fallback).size())
    }

    /** The rows each container has room for, `WearRows` counting 30 dp a row, 2 dp between them and the padding. */
    for ((name, room) in mapOf("pixel" to 2, "galaxy" to 3, "tile" to 3)) test("every text with room is there on the first draw on $name") {
      val rows = listOf("First", "Second", "Third")
      val params = container(name)
      val all = Played(capture(Rows(), params)).keep(name)
      fun ink(text: String) = all.differs(Played(capture(Rows(data = without(text)), params)))
      for (text in rows.take(room) + "Hall 1") assertTrue(ink(text) > 20, "\"$text\" isn't on the first draw")
      for (text in rows.drop(room)) assertEquals(0, ink(text), "there is no room for \"$text\"")
    }

    test("every tap has its intent") {
      val raw = capture(Rows(), galaxy)
      @Suppress("DEPRECATION") val intents = raw.extras.getParcelable<Bundle>(LiveryWearWidget.PENDING_INTENTS)
      assertEquals(setOf("0"), intents?.keySet())
    }

    /** A renderer too old for the template asks to be updated, in operations it has. */
    for (name in listOf("pixel", "galaxy", "tile", "small")) test("a template the renderer is too old for asks to update it on $name") {
      val prompt = capture(Rows(fadedTemplate()), container(name))
      assertTrue(asksToUpdate in textOf(prompt))
      val listed = RendererVersion.SAFE_FALLBACK_SUPPORTED_OPERATIONS
      assertEquals(emptyList(), document(prompt).operations.map { it.opcode }.filter { it !in listed })
      Played(prompt).keep("update-$name")
    }

    test("a renderer new enough for the template draws it") {
      val template = fadedTemplate()
      val drawn = capture(Rows(template), galaxy.renderedBy(newest))
      assertTrue("Faded" in textOf(drawn) && asksToUpdate !in textOf(drawn))
      assertTrue(document(drawn).operations.any { it.opcode == RcOpcodes.MODIFIER_GRAPHICS_LAYER })
      // One that lists what it has is held to that, as the Play Store's 1.6.5 does.
      val listed = RendererVersion.SAFE_FALLBACK_SUPPORTED_OPERATIONS
      val updated = RendererVersion(1, 6, 5, MutableIntSet().apply { addAll(listed); add(RcOpcodes.MODIFIER_GRAPHICS_LAYER) })
      assertTrue(asksToUpdate !in textOf(capture(Rows(template), galaxy.renderedBy(updated))))
      assertTrue(asksToUpdate in textOf(capture(Rows(template), galaxy.renderedBy(RendererVersion(1, 6, 5, listed)))))
      // Core text isn't listed either, and the old renderer draws it.
      assertTrue(asksToUpdate !in textOf(capture(Rows(), galaxy)))
    }

    /** Glance Wear throws for a fallback the renderer is too old for; any other failure is the app's to hear of. */
    test("a fallback the renderer is too old for asks to update it") {
      assertTrue(asksToUpdate in textOf(capture(Failing(faded), galaxy)))
      assertTrue("Faded" in textOf(capture(Failing(faded), galaxy.renderedBy(newest))))
      val broken = object : WearWidgetData {
        override suspend fun captureRawContent(context: Context, params: WearWidgetParams, isPreview: Boolean): WearWidgetRawContent = error("the app's own")
      }
      assertEquals("the app's own", assertFailsWith<IllegalStateException> { capture(Failing(broken), galaxy) }.message)
    }

    /** Text drawn as images keeps its taps, extras and words; what can't be drawn, or won't fit, leaves the widget as it was. */
    test("text can be drawn with the apps fonts") {
      val rasterizer = RcComposeTextRasterizer(context)
      val plain = capture(Rows(), galaxy)
      val drawn = capture(DrawnText({ WidgetTextImages(rasterizer) { it.text == "First" } }), galaxy)
      val before = document(plain).operations.groupingBy { it.opcode }.eachCount()
      val after = document(drawn).operations.groupingBy { it.opcode }.eachCount()
      assertEquals((before[RcOpcodes.DATA_BITMAP] ?: 0) + 1, after[RcOpcodes.DATA_BITMAP], "one text, one image")
      assertEquals(before[RcOpcodes.HOST_NAMED_ACTION], after[RcOpcodes.HOST_NAMED_ACTION])
      assertEquals(emptyList(), document(drawn).validateFor(RcTargetProfiles.WEAR_WIDGETS))
      assertEquals(document(plain).header, document(drawn).header)
      assertEquals(plain.extras.keySet(), drawn.extras.keySet())
      assertEquals(plain.widgetTitle, drawn.widgetTitle)
      assertTrue("First" in String(drawn.rcDocument, Charsets.ISO_8859_1), "a screen reader still has the words")
      val missing = Played(capture(Rows(data = without("First")), galaxy))
      assertTrue(Played(drawn).keep("galaxy-drawn-text").differs(missing) > 20, "the drawn text is on the first draw")

      // By default only a font of the catalog's own is drawn, and these rows name none.
      assertContentEquals(plain.rcDocument, capture(DrawnText({ WidgetTextImages(rasterizer) }), galaxy).rcDocument)
      assertContentEquals(plain.rcDocument, capture(DrawnText({ WidgetTextImages({ null }) { true } }), galaxy).rcDocument, "no font to draw it with")
      assertContentEquals(plain.rcDocument, capture(DrawnText({ error("no fonts") }), galaxy).rcDocument)
      val most = plain.rcDocument.size.toLong()
      assertContentEquals(plain.rcDocument, capture(DrawnText({ WidgetTextImages(rasterizer) { true } }, most), galaxy).rcDocument, "over the budget")
      assertNotEquals(plain.rcDocument.size, drawn.rcDocument.size)
    }

    /**
     * The two layouts a design picks its rows with, alone, against the operations Glance Wear takes a
     * renderer to have when it doesn't list its own. FitBox is among them, so a capture holds it and
     * its text; a watch still drew a blank body for one (Confetti #2188), which only a watch's
     * renderer can show: this is the document to try there. CollapsibleColumn isn't among them, and
     * Glance Wear won't capture it, so a widget that needs it fails here rather than on the watch.
     */
    test("adaptive layouts against the renderers own list") {
      fun raw(content: WearWidgetDocument) = runBlocking { content.captureRawContent(context, galaxy, false) }
      val listed = RendererVersion.SAFE_FALLBACK_SUPPORTED_OPERATIONS
      val fit = raw(WearWidgetDocument(WearWidgetBrush.Companion) { RemoteFitBox { RemoteText("Fits".rs, color = Color.White.rc) } })
      assertTrue(listed.contains(RcOpcodes.LAYOUT_FIT_BOX) && document(fit).operations.any { it.opcode == RcOpcodes.LAYOUT_FIT_BOX })
      val empty = raw(WearWidgetDocument(WearWidgetBrush.Companion) { RemoteFitBox { RemoteText(" ".rs, color = Color.White.rc) } })
      assertTrue(Played(fit).keep("fit-box").differs(Played(empty)) > 20, "AndroidX's player draws it")

      // Core text isn't listed either. Glance Wear writes the older text layout for its own text;
      // Livery's document keeps core text, as rc-players' Wear profile has it.
      assertTrue(!listed.contains(RcOpcodes.CORE_TEXT))
      assertTrue(document(fit).operations.none { it.opcode == RcOpcodes.CORE_TEXT })
      assertTrue(document(capture(Rows(), galaxy)).operations.any { it.opcode == RcOpcodes.CORE_TEXT })

      assertTrue(!listed.contains(RcOpcodes.LAYOUT_COLLAPSIBLE_COLUMN))
      assertFailsWith<RuntimeException> {
        raw(WearWidgetDocument(WearWidgetBrush.Companion) { RemoteCollapsibleColumn { RemoteText("Fits".rs, color = Color.White.rc) } })
      }
    }
  }
})

/** The sample rows, the watches that ask for them, and the widgets that answer: new for each test. */
@OptIn(ExperimentalRemotePlayerApi::class)
private class SampleRows {
  val context: Context = RuntimeEnvironment.getApplication()
  val samples = File(requireNotNull(System.getProperty("livery.samples.wear")) { "run through Gradle: gradle/sample-catalogs.gradle.kts" })
  val contract = Json { ignoreUnknownKeys = true }.decodeFromString(Contract.serializer(), File(samples, "contracts/rows.json").readText())
  val committed = File(samples, "designs/rows/wear-large.rc").readBytes().toByteString()

  fun params(type: Int, width: Float, height: Float, horizontal: Float, vertical: Float, radius: Float) =
    WearWidgetParams(WidgetInstanceId("widgets", 1), type, width, height, horizontal, vertical, radius)

  val pixel = params(ContainerInfo.CONTAINER_TYPE_LARGE, 200f, 108f, 8f, 8f, 26f)
  val galaxy = params(ContainerInfo.CONTAINER_TYPE_LARGE, 160f, 136f, 35f, 16f, 999f)

  /** As API 37's compatibility tile reports it on a 240 dp round watch. */
  val tile = params(ContainerInfo.CONTAINER_TYPE_TILE_COMPAT, 165.6f, 114.2272f, 8f, 8f, 26f)
  val small = params(ContainerInfo.CONTAINER_TYPE_SMALL, 200f, 60f, 8f, 8f, 26f)

  /** By name, for a test made for several of them. */
  fun container(name: String) = mapOf("pixel" to pixel, "galaxy" to galaxy, "tile" to tile, "small" to small).getValue(name)

  fun document(raw: WearWidgetRawContent): RcDocument = RcDocumentCodec.decode(raw.rcDocument, RcWireLimits())
  fun RcDocument.size() = header.width to header.height

  open inner class Rows(private val template: ByteString = committed, private val data: (JsonObject) -> JsonObject = { it }) : LiveryWearWidget() {
    val slots = mutableListOf<WearWidgetSlot>()
    var fails = false

    override suspend fun plan(context: Context, slot: WearWidgetSlot): PlanResult {
      slots += slot
      if (fails) return PlanResult.Fallback("for the test")
      val target = Target(Surfaces.WEAR_WIDGET, 7, container = WearWidgetSlot.CONTAINER_LARGE)
      val entry = TemplateEntry("a".repeat(64), template.size.toLong(), "rows", contract.ref, target)
      val bound = ContractBinder.bind(contract, data(contract.examples.getValue("default"))) as BindResult.Ok
      return PlanResult.Ready(RenderPlan(LoadedTemplate(entry, null, template, LoadedTemplate.Origin.Bundled, contract), contract, bound.bindings))
    }

    override fun images(context: Context): ImageResolver {
      val none = Fetcher { _, _ -> error("no network") }
      val repository = TemplateRepository(
        StaticSource("https://catalog.example/"), none, JavaCrypto, TrustPolicy.AllowUnsigned, MemoryBlobStore(), MemoryKeyValueStore(), Clock { 0 },
        listOf(PlayerCapabilities(Surfaces.WEAR_WIDGET, 7, setOf(PROFILE))),
      )
      val offline = object : RedirectingFetcher {
        override suspend fun get(url: String, etag: String?): FetchResult = error("no network")
        override suspend fun get(url: String, etag: String?, maxBytes: Long, allowRedirect: (String) -> Boolean): FetchResult = error("no network")
      }
      val red = ByteArrayOutputStream().also { out ->
        Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.RED) }.compress(Bitmap.CompressFormat.PNG, 100, out)
      }.toByteArray().toByteString()
      return ImageResolver(repository, offline, JavaCrypto, app = { _, _, _ -> red })
    }

    override fun tapIntent(context: Context, instanceId: Int, index: Int, tap: WidgetTap): PendingIntent =
      PendingIntent.getBroadcast(context, index, Intent(tap.action), PendingIntent.FLAG_IMMUTABLE)

    override fun fallback(context: Context, slot: WearWidgetSlot, reason: String): WearWidgetData =
      WearWidgetDocument(WearWidgetBrush.Companion) { RemoteText("Fallback".rs) }
  }

  fun capture(widget: LiveryWearWidget, params: WearWidgetParams): WearWidgetRawContent = runBlocking { widget.provideWidgetDataAsRawContent(context, params) }

  /**
   * The document as AndroidX's Compose player draws it the first time it is asked to: one
   * composition, one layout and one draw, with no frame run after it. (Its View player draws
   * nothing of these, `docs/benchmarks/PLAYERS.md`.)
   *
   * The player is given the operations rc-players takes a Wear widget's renderer to have, as a
   * renderer gives its own. By the document's profile alone AndroidX's player knows no core text,
   * which Livery's widgets hold, and refuses the document.
   */
  inner class Played(private val raw: WearWidgetRawContent) {
    private val size = document(raw).size()
    val first: Bitmap = Bitmap.createBitmap(size.first, size.second, Bitmap.Config.ARGB_8888)

    init {
      RemoteComposePlayerFlags.isEmbeddedPlayerEnabled = true
      val buffer = RemoteComposeBuffer.fromInputStream(ByteArrayInputStream(raw.rcDocument))
      buffer.setVersion(RcTargetProfiles.WEAR_WIDGETS.apiLevel, RcTargetProfiles.WEAR_WIDGETS.profiles, RcTargetProfiles.WEAR_WIDGETS.supportedOpcodes)
      val document = CoreDocument().apply { initFromBuffer(buffer) }
      val controller = Robolectric.buildActivity(ComponentActivity::class.java).create()
      val view = player(controller.get(), document)
      controller.get().setContentView(view)
      controller.start().resume().visible()
      view.measure(View.MeasureSpec.makeMeasureSpec(size.first, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(size.second, View.MeasureSpec.EXACTLY))
      view.layout(0, 0, size.first, size.second)
      view.draw(Canvas(first))
      controller.pause().stop().destroy()
    }

    /** With `-Plivery.render.out`, keeps the picture, and the document to try on a watch. */
    fun keep(name: String) = apply {
      System.getProperty("livery.render.out")?.let { File(it, "wear-widgets").apply { mkdirs() } }?.let { dir ->
        File(dir, "$name.png").outputStream().use { first.compress(Bitmap.CompressFormat.PNG, 100, it) }
        File(dir, "$name.rc").writeBytes(raw.rcDocument)
      }
    }

    /** How many pixels two first draws differ in: what only one of them shows. */
    fun differs(other: Played): Int = (0 until first.height).sumOf { y -> (0 until first.width).count { x -> first.getPixel(x, y) != other.first.getPixel(x, y) } }
  }

  fun player(activity: ComponentActivity, document: CoreDocument): View =
    ComposeView(activity).apply { setContent { RcPlayer(document = document, modifier = Modifier.fillMaxSize()) } }

  fun without(text: String) = { data: JsonObject -> Json.decodeFromString(JsonObject.serializer(), data.toString().replace("\"$text\"", "\" \"")) }

  /** These params as a watch with [renderer] sends them. */
  fun WearWidgetParams.renderedBy(renderer: RendererVersion) =
    WearWidgetParams(instanceId, containerType, widthDp, heightDp, horizontalPaddingDp, verticalPaddingDp, cornerRadiusDp, renderer)

  /** Holds a graphics layer, which the renderer Wear OS 7 shipped with doesn't list, and draws nothing for. */
  val faded = WearWidgetDocument(WearWidgetBrush.Companion) { RemoteText("Faded".rs, modifier = RemoteModifier.alpha(0.5f.rf), color = Color.White.rc) }

  val newest = RendererVersion.MAX_RENDERER_VERSION

  /** A template holding an operation an old renderer lacks. */
  fun fadedTemplate() = runBlocking { faded.captureRawContent(context, galaxy.renderedBy(newest), false) }.rcDocument.toByteString()
  fun textOf(raw: WearWidgetRawContent) = String(raw.rcDocument, Charsets.ISO_8859_1)
  val asksToUpdate = "ProtoLayout Renderer"

  inner class Failing(private val content: WearWidgetData) : Rows() {
    init {
      fails = true
    }

    override fun fallback(context: Context, slot: WearWidgetSlot, reason: String) = content
  }

  inner class DrawnText(private val texts: () -> WidgetTextImages, private val most: Long = DEFAULT_MAX_BYTES) : Rows() {
    override val documentMaxBytes: Long get() = most
    override suspend fun textImages(context: Context, slot: WearWidgetSlot, plan: RenderPlan) = texts()
  }
}
