package ee.schimke.livery.render.check

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testScope
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.composeai.rcplayer.compose.RcImageLoader
import ee.schimke.livery.client.Bindings
import ee.schimke.livery.protocol.NamedValue
import ee.schimke.livery.render.CatalogPreviews
import ee.schimke.livery.render.PreviewCase
import ee.schimke.livery.render.RenderSpec
import ee.schimke.livery.render.TemplateRenderer
import ee.schimke.livery.render.WearFrames
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import okio.ByteString
import okio.ByteString.Companion.toByteString

/**
 * [TextFit] and [CurvedEdge] on `samples/wear`: rows that fit every container a watch gives them,
 * and the same rows with a label cut by its column and an avatar past the curve.
 */
val WearRowsTest by testSuite(testConfig = TestConfig.testScope(isEnabled = true, timeout = 10.minutes)) {
  test("every container is drawn at every text size") {
    val large = listOf("pixel-204dp", "pixel", "galaxy-216dp", "galaxy", "compact-204dp", "compact", "rectangle", "tile")
    fun frames(template: String) = cases.filter { it.design == "rows" && it.template == template && it.example == "long" && it.fontScale == 1.3f }.map { it.frame }
    assertEquals(large, frames("wear-large"))
    assertEquals(large - "tile", frames("wear-small"))
    val round = case("rows", "galaxy-216dp")
    assertEquals(150 to 120, round.widthDp to round.heightDp)
    assertEquals(listOf(29f, 16f), listOf("horizontal", "vertical").map { (round.values["wear.container.${it}_padding"] as NamedValue.F).value })
    val tile = case("rows", "tile")
    assertEquals(181 to 130, tile.widthDp to tile.heightDp)
    assertEquals(cases.size, cases.map { CatalogPreviews.id(it) }.toSet().size, "a case's id is its own")
    assertEquals("rows/wear-large/default/dark/galaxy/font-130", CatalogPreviews.id(case("rows", "galaxy", fontScale = 1.3f)))
  }

  test("rows that fit pass in every container") {
    assertEquals(emptyMap(), errors("rows"))
  }

  /** A picture behind the rows and artwork along the edge are the design's own, and so is a row it hides. */
  test("a background and edge artwork pass") {
    assertEquals(emptyMap(), errors("rows-artwork"))
    val hidden = case("rows-artwork", "galaxy-216dp")
    val spec = RenderSpec(hidden.widthDp, hidden.heightDp)
    val texts = TemplateRenderer.play(CatalogPreviews.onCanvas(document(hidden), hidden.target, spec), Bindings(hidden.values), spec).texts.map { it.text!!.text }
    assertTrue("Second" in texts && "Third" !in texts, "the third row has no room and is hidden: $texts")
  }

  /** A title at its contract's limit ends in "…", which the design chose: a warning, never an error. */
  test("an ellipsis stays a warning") {
    val c = case("rows", "galaxy", example = "long")
    val findings = CatalogPreviews.check(c, document(c), allChecks)
    assertEquals(3, findings.size, findings.toString())
    assertTrue(findings.all { it.check == "text-fit" && it.severity == Severity.Warning }, findings.toString())
  }

  test("a label its column cuts is clipped") {
    val found = errors("rows-clipped").getValue("wear-large/default/dark/galaxy")
    assertEquals(listOf("text-fit"), found.map { it.check }, found.toString())
    assertEquals("Hall 1", found.single().node?.text?.text)
    // Cut by its column with room below: nothing at the picture's own bottom edge says so.
    assertTrue(found.single().node!!.bottom <= 136 - 16, found.toString())
  }

  test("an avatar past the curve is found") {
    val found = errors("rows-edge").getValue("wear-large/default/dark/galaxy")
    assertEquals(listOf("an image reaches the curved edge at the bottom left"), found.map { it.message })
    assertEquals("curved-edge", found.single().check)
    assertEquals(emptyMap(), errors("rows-edge", listOf(TextFit)), "only the curve finds it")
    // A picture behind the rows is a background; the avatar over it is not.
    assertEquals(found.map { it.message }, errors("rows-artwork-edge")["wear-large/default/dark/galaxy"]?.map { it.message })
  }

  /** The two pictures a reviewer would compare: only the labels' words differ, so what changed is their ink. */
  test("the clipped label loses pixel rows") {
    fun bands(design: String): List<Int> {
      val c = case(design, "galaxy")
      fun draw(label: String): BufferedImage {
        val values = c.values.mapValues { (name, v) -> if (name.endsWith(".label")) NamedValue.Str(label) else v }
        return ImageIO.read(CatalogPreviews.draw(c.copy(values = values), document(c)).png.toByteArray().inputStream())
      }
      val a = draw("Hall 1")
      val b = draw("Room 3")
      val ink = (0 until a.height).filter { y -> (0 until a.width).any { a.getRGB(it, y) != b.getRGB(it, y) } }
      return ink.fold(mutableListOf<IntRange>()) { bands, y ->
        if (bands.isEmpty() || y > bands.last().last + 2) bands += y..y else bands[bands.lastIndex] = bands.last().first..y
        bands
      }.map { it.count() }
    }
    val whole = bands("rows")
    assertEquals(3, whole.size, whole.toString())
    assertTrue(whole.max() - whole.min() <= 1, "three whole labels: $whole")
    val cut = bands("rows-clipped")
    assertEquals(whole.take(2), cut.take(2))
    assertTrue(cut.size == 3 && cut.last() < whole.last() - 2, "the last label is cut through: $cut of $whole")
  }

  /** A picture with transparent edges counts only where it shows: here the side of it that is inside the curve. */
  test("an images transparency is not content") {
    val c = case("rows-edge", "galaxy")
    val dot = RcImageLoader { _ -> ImageBitmap(160, 160).also { Canvas(it).drawCircle(Offset(150f, 80f), 10f, Paint()) } }
    val far = CatalogPreviews.check(c, document(c), listOf(CurvedEdge()), images = dot)
    assertEquals(emptyList(), far, "only a dot at the avatar's inner side shows")
    val none = RcImageLoader { _ -> null }
    assertEquals(1, CatalogPreviews.check(c, document(c), listOf(CurvedEdge()), images = none).size, "an image no loader has is taken as opaque")
  }

  /** The clearance is a design's own: rows that stay off the curve can still be nearer it than one asks for. */
  test("clearance is configurable") {
    val c = case("rows", "galaxy")
    assertEquals(emptyList(), CatalogPreviews.check(c, document(c), TemplateChecks.named("curved-edge:4")))
    val far = CatalogPreviews.check(c, document(c), TemplateChecks.named("curved-edge:20"))
    assertTrue(far.any { it.message.startsWith("an image is closer than 20 dp to the curved edge at the ") }, far.toString())
  }
}

private val samples by lazy { File(requireNotNull(System.getProperty("livery.samples.wear")) { "run through Gradle: gradle/sample-catalogs.gradle.kts" }) }

private val keep by lazy { System.getProperty("livery.render.out")?.let { File(it, "wear") } }

/** Its translations are `LocalesTest`'s. */
private val cases by lazy { CatalogPreviews.cases(samples, WearFrames.Review, fontScales = WearFrames.FontScales).cases.filter { it.locale == null } }

private val allChecks = listOf(TextFit, CurvedEdge())

private fun document(c: PreviewCase): ByteString = samples.resolve("designs/${c.design}/${c.template}.rc").readBytes().toByteString()

/** What the checks find in [design]'s cases in a host's container, by case and only where they find something. */
private fun errors(design: String, checks: List<TemplateCheck> = allChecks): Map<String, List<Finding>> =
  cases.filter { it.design == design && it.frame != null }.associate { c ->
    val drawn = CatalogPreviews.draw(c, document(c), checks = checks)
    keep?.resolve(CatalogPreviews.id(c) + ".png")?.apply { parentFile.mkdirs() }?.writeBytes(drawn.png.toByteArray())
    where(c) to drawn.findings.filter { it.severity == Severity.Error }
  }.filterValues { it.isNotEmpty() }

private fun where(c: PreviewCase) = CatalogPreviews.id(c).substringAfter('/')

private fun case(design: String, frame: String, example: String = "default", fontScale: Float = 1f) =
  cases.single { it.design == design && it.template == "wear-large" && it.frame == frame && it.example == example && it.fontScale == fontScale }
