package ee.schimke.livery.render.check

import ee.schimke.livery.client.Bindings
import ee.schimke.livery.render.CatalogPreviews
import ee.schimke.livery.render.PreviewCase
import ee.schimke.livery.render.RenderSpec
import ee.schimke.livery.render.TemplateRenderer
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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
