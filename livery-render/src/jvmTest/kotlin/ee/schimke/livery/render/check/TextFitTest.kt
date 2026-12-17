package ee.schimke.livery.render.check

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ee.schimke.livery.client.Bindings
import ee.schimke.livery.protocol.SizeRange
import ee.schimke.livery.protocol.Surfaces
import ee.schimke.livery.protocol.Target
import ee.schimke.livery.render.CatalogPreviews
import ee.schimke.livery.render.PreviewCase
import ee.schimke.livery.render.RenderSpec
import ee.schimke.livery.render.TemplateRenderer
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import okio.ByteString.Companion.toByteString

/** [TextFit] on the sample catalog's templates, played as the review plays them. */
class TextFitTest {
  private val samples = File(requireNotNull(System.getProperty("livery.samples")) { "run through Gradle: gradle/sample-catalogs.gradle.kts" })
  private val out by lazy { Files.createTempDirectory("checks").toFile().also { CatalogPreviews.render(samples, it, draw = false) } }
  private val poll by lazy {
    CatalogPreviews.cases(samples).cases.first { it.design == "poll-card" && it.example == "open" && it.mode == "light" && it.frame == null }
  }

  private fun played(c: PreviewCase, widthDp: Int = c.widthDp): PlayedTemplate =
    TemplateRenderer.render(out.resolve(c.document).readBytes().toByteString(), Bindings(c.values), RenderSpec(widthDp, c.heightDp)).played!!

  @Test fun aPollAtItsOwnSizeFits() {
    val played = played(poll)
    assertTrue(played.texts.any { it.text?.text == "TypeScript" }, "the poll's texts are each a node: ${played.texts}")
    assertEquals(emptyList(), TextFit.check(played))
  }

  /** Too narrow, the poll's last row runs past its bottom and a percentage is squeezed to a sliver. */
  @Test fun aPollTooNarrowIsClipped() {
    val findings = TextFit.check(played(poll, widthDp = 120))
    val clipped = findings.filter { it.severity == Severity.Error }.map { it.node?.text?.text }
    assertTrue("TypeScript" in clipped && "21%" in clipped, findings.joinToString("\n") { it.message })
    val typeScript = findings.first { it.node?.text?.text == "TypeScript" }
    assertEquals("\"TypeScript\" is clipped: shows \"…\" of 1 line, with no ellipsis", typeScript.message)
    assertEquals("CoreText", typeScript.node?.kind)
  }

  /** A text its box cuts off entirely is still checked: clipped, with nothing of it showing. */
  @Test fun aTextClippedAwayIsClipped() {
    val scene = ImageComposeScene(200, 40, Density(2f)) {
      Box(Modifier.size(100.dp, 20.dp).clipToBounds()) {
        Column(Modifier.wrapContentHeight(Alignment.Top, unbounded = true)) {
          BasicText("Shown")
          Spacer(Modifier.height(40.dp))
          BasicText("Gone")
        }
      }
    }
    val played = try {
      scene.render(0)
      PlayedTemplate.of(scene.semanticsOwners, 100, 20, 2f)
    } finally {
      scene.close()
    }
    val gone = played.texts.single { it.text!!.text == "Gone" }
    assertTrue(gone.text!!.clipped && gone.text!!.shown == "…" && gone.top >= 40f, gone.toString())
    assertTrue(TextFit.check(played).any { it.severity == Severity.Error && it.node == gone })
  }

  /**
   * Drawn at its picture's height, the banner's long example runs out of room and its call to
   * action is cut through; in a slot it grows to fit, and so does it for a check.
   */
  @Test fun aCardThatCanGrowIsCheckedWithRoomToGrow() {
    val c = CatalogPreviews.cases(samples).cases.first { it.design == "banner-classic" && it.example == "long" && it.mode == "light" && it.frame == null }
    val rc = out.resolve(c.document).readBytes().toByteString()
    val spec = RenderSpec(c.widthDp, c.heightDp)
    val atItsHeight = TextFit.check(TemplateRenderer.render(rc, Bindings(c.values), spec).played!!)
    assertEquals(listOf("Eighteen chars cta"), atItsHeight.map { it.node?.text?.text }, atItsHeight.toString())
    val grown = spec.forChecks(c.target)
    assertTrue(grown.heightDp > c.heightDp, "banner-classic's in-app target sets no maximum height: $grown")
    assertEquals(emptyList(), TextFit.check(TemplateRenderer.play(rc, Bindings(c.values), grown)))
  }

  /** A widget, a snapshot or a host's container is checked at the height it is drawn at. */
  @Test fun aFixedHostKeepsItsHeightForChecks() {
    val spec = RenderSpec(192, 192)
    assertEquals(spec, spec.forChecks(Target(Surfaces.WEAR_WIDGET, 7)))
    assertEquals(spec, spec.forChecks(Target(Surfaces.WEAR_WIDGET, 7, container = "wear:large")))
    assertEquals(spec, spec.forChecks(Target(Surfaces.LAUNCHER_WIDGET, 7)))
    assertEquals(spec, spec.forChecks(Target(Surfaces.SNAPSHOT, 7)))
    assertEquals(spec, spec.forChecks(Target(Surfaces.IN_APP, 7), frame = "pixel"))
    assertEquals(spec, spec.forChecks(Target(Surfaces.IN_APP, 7, size = SizeRange(maxHeightDp = 300))))
    assertTrue(spec.forChecks(Target(Surfaces.IN_APP, 7)).heightDp > spec.heightDp)
  }

  /** A measurer as the player's: a scene first, which registers Compose's text for the JVM. */
  private val measurer by lazy {
    ImageComposeScene(1, 1).close()
    TextMeasurer(createFontFamilyResolver(), Density(2f), LayoutDirection.Ltr)
  }

  private fun layout(text: String, widthPx: Int, maxLines: Int = Int.MAX_VALUE): TextLayoutResult =
    measurer.measure(text, TextStyle(fontSize = 14.sp), TextOverflow.Ellipsis, maxLines = maxLines, constraints = Constraints(maxWidth = widthPx))

  /** A parent that shows fewer lines than an ellipsized text laid out hides its ellipsis: clipped. */
  @Test fun anEllipsizedTextAParentCutsIsClipped() {
    val title = "A session title long enough to wrap onto three lines and then some more words"
    val l = layout(title, widthPx = 200, maxLines = 3)
    assertTrue((0 until l.lineCount).any { l.isLineEllipsized(it) }, "lays out with an ellipsis")
    val whole = PlayedText.of(title, l, l.size.width.toFloat(), l.size.height.toFloat())
    assertTrue(whole.ellipsized && !whole.clipped, whole.toString())
    val oneLine = PlayedText.of(title, l, l.size.width.toFloat(), l.getLineBottom(0))
    assertTrue(oneLine.ellipsized && oneLine.clipped, oneLine.toString())
    assertEquals(title.take(l.getLineEnd(0, visibleEnd = true)).trimEnd() + "…", oneLine.shown)
  }

  /** A parent narrower than a line cuts its end off: clipped, though the text's own layout fits. */
  @Test fun aParentNarrowerThanALineClipsIt() {
    val l = layout("Kitchen", widthPx = 1000)
    assertFalse(PlayedText.of("Kitchen", l, l.size.width.toFloat(), l.size.height.toFloat()).clipped)
    val cut = PlayedText.of("Kitchen", l, l.getLineRight(0) / 2, l.size.height.toFloat())
    assertTrue(cut.clipped && !cut.ellipsized, cut.toString())
  }

  /** An ellipsis is what a design may mean: a warning, with what shows. */
  @Test fun anEllipsisIsAWarning() {
    val node = PlayedNode(left = 0f, top = 0f, right = 100f, bottom = 40f,
      text = PlayedText("A session title that runs on", "A session title…", lines = 2, ellipsized = true, clipped = false))
    val findings = TextFit.check(PlayedTemplate(100, 40, listOf(node)))
    assertEquals(listOf(Finding("text-fit", Severity.Warning, "\"A session title that runs on\" is cut to \"A session title…\"", node)), findings)
  }

  @Test fun checksAreNamedById() {
    assertEquals(listOf(TextFit), TemplateChecks.named(" text-fit, "))
    assertEquals(TemplateChecks.all, TemplateChecks.named("all"))
    assertEquals(emptyList(), TemplateChecks.named(""))
    assertTrue(assertFailsWith<IllegalArgumentException> { TemplateChecks.named("contrast") }.message!!.contains("text-fit"))
  }
}
