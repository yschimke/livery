package ee.schimke.livery.render

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testScope
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.livery.client.Bindings
import ee.schimke.livery.protocol.NamedValue
import ee.schimke.livery.render.check.CurvedEdge
import ee.schimke.livery.render.check.MissingGlyphs
import ee.schimke.livery.render.check.PlayedTemplate
import ee.schimke.livery.render.check.Severity
import ee.schimke.livery.render.check.TextFit
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import okio.ByteString
import okio.ByteString.Companion.toByteString

/**
 * `samples/wear`'s rows in English, French, Arabic, Hindi and Japanese, in every container a watch
 * gives them and at 100% and 130% text, with this module's own fonts (`src/jvmTest/fonts`).
 */
val LocalesTest by testSuite(testConfig = TestConfig.testScope(isEnabled = true, timeout = 10.minutes)) {
  test("an examples name says its language") {
    assertEquals(listOf(null, null, "ar", "pt-BR", null, null), listOf("long", "user@", "long@ar", "default@pt-BR", "a@b c", "a@1").map(CatalogPreviews::localeOf))
    assertEquals(listOf(true, true, true, false, false, true, false), listOf("ar", "he", "fa-IR", "hi", "ja", "pa-Arab", "ar-Latn").map(CatalogPreviews::isRtl))
    assertEquals(setOf(null, "fr", "ar", "hi", "ja"), cases.map { it.locale }.toSet())
  }

  /**
   * The rows are counted at 30 sp each, which Latin's lines fit in. Arabic's, Hindi's and Japanese's
   * are taller, so the last row is cut in some containers, and [TextFit] says so: what an English
   * review can't. Nothing crosses the curve and no glyph is missing in any language.
   */
  test("a row counted for english is cut in a taller script") {
    val errors = cases.flatMap { c ->
      val drawn = CatalogPreviews.draw(c, document(c), checks = listOf(TextFit, CurvedEdge(), MissingGlyphs))
      keep?.resolve(CatalogPreviews.id(c) + ".png")?.apply { parentFile.mkdirs() }?.writeBytes(drawn.png.toByteArray())
      drawn.findings.filter { it.severity == Severity.Error }.map { c.locale to it }
    }
    assertEquals(setOf("ar", "hi", "ja"), errors.map { it.first }.toSet(), "English and French fit every container")
    assertEquals(setOf(TextFit.id), errors.map { it.second.check }.toSet())
  }

  /** What a screen reader is given of the rows that show is the data, whole and in its own order, however a title is cut. */
  testSuite("a screen reader has the whole text") {
    for (c in cases.filter { it.template == "wear-large" && it.frame == "galaxy" && it.fontScale == 1f }) {
      test(c.example) {
        val data = (0..2).flatMap { i -> listOf("title", "label").map { (c.values.getValue("rows.$i.$it") as NamedValue.Str).value } }
        val read = play(c).texts.map { it.text!!.text }
        assertTrue(read.size >= 3, c.example)
        assertEquals(data.take(read.size), read, c.example)
      }
    }
  }

  /** Right to left, a row starts at the right: the mirror of the same rows left to right. */
  test("arabic is laid out right to left") {
    val arabic = case("default@ar")
    assertTrue(arabic.rtl)
    val end = arabic.widthDp - 35f - 16f - 6f // the container's padding, the avatar and the gap
    play(arabic).texts.forEach { assertEquals(end, it.right, 1f, "\"${it.text!!.text}\" ends beside the avatar") }
    play(case("default@hi")).texts.forEach { assertEquals(35f + 16f + 6f, it.left, 1f) }
  }

  /** A character no font has is that check's finding and no other's: the text is whole and fits. */
  test("a missing glyph is not a clipped line") {
    val c = case("default")
    val played = play(c, c.values + ("rows.0.title" to NamedValue.Str("Key \u13A0\u13B5"))) // Cherokee: not among the tests' fonts
    val found = MissingGlyphs.check(played).single()
    assertEquals(Severity.Error, found.severity)
    assertTrue("U+13A0" in found.message && "U+13B5" in found.message && "U+004B" !in found.message, found.message)
    assertEquals(emptyList(), TextFit.check(played))
    assertEquals(emptyList(), MissingGlyphs.check(play(case("default@fr"))), "a combining accent is drawn")
  }
}

private val samples by lazy { File(requireNotNull(System.getProperty("livery.samples.wear")) { "run through Gradle: gradle/sample-catalogs.gradle.kts" }) }

private val keep by lazy { System.getProperty("livery.render.out")?.let { File(it, "locales") } }

private val cases by lazy { CatalogPreviews.cases(samples, WearFrames.Review, fontScales = WearFrames.FontScales).cases.filter { it.design == "rows" && it.frame != null } }

private fun document(c: PreviewCase): ByteString = samples.resolve("designs/${c.design}/${c.template}.rc").readBytes().toByteString()

private fun case(example: String, frame: String = "galaxy") = cases.single { it.template == "wear-large" && it.frame == frame && it.example == example && it.fontScale == 1f }

private fun play(c: PreviewCase, values: Map<String, NamedValue> = c.values): PlayedTemplate {
  val spec = RenderSpec(c.widthDp, c.heightDp, fontScale = c.fontScale, rtl = c.rtl)
  return TemplateRenderer.play(CatalogPreviews.onCanvas(document(c), c.target, spec), Bindings(values), spec)
}
