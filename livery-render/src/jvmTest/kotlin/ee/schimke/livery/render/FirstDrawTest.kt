package ee.schimke.livery.render

import de.infix.testBalloon.framework.core.testSuite
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import ee.schimke.composeai.rcplayer.compose.RcImageLoader
import ee.schimke.livery.client.Bindings
import ee.schimke.livery.render.check.PlayedNode
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import okio.ByteString
import okio.ByteString.Companion.toByteString

/**
 * [TemplateRenderer.firstDraw] of `samples/wear`'s rows in a watch's containers: what must be there
 * from the start is, and what may arrive later is all that tells it from [TemplateRenderer.render].
 * `LiveryWearWidgetTest` asks the same of the document Glance Wear captures, on Android.
 */
val FirstDrawTest by testSuite {
  testSuite("the first draw has every text and tap") {
    val cases = CatalogPreviews.cases(samples, WearFrames.Review, fontScales = WearFrames.FontScales).cases.filter { it.design == "rows" && it.frame != null && it.locale == null }
    test("covers enough frames and font sizes") { assertTrue(cases.size > 8) }
    for (case in cases) {
      test(CatalogPreviews.id(case)) {
        val name = CatalogPreviews.id(case)
        val spec = RenderSpec(case.widthDp, case.heightDp, fontScale = case.fontScale)
        val document = CatalogPreviews.onCanvas(samples.resolve("designs/${case.design}/${case.template}.rc").readBytes().toByteString(), case.target, spec)
        val first = TemplateRenderer.firstDraw(document, Bindings(case.values), spec, late)
        val settled = TemplateRenderer.render(document, Bindings(case.values), spec, late)
        fun must(nodes: List<PlayedNode>) = nodes.filter { it.text != null || it.clickable }.map { listOf(it.text?.text, it.clickable, it.left, it.top, it.right, it.bottom) }
        val texts = first.played!!.texts
        assertTrue(texts.isNotEmpty() && first.played!!.nodes.any { it.clickable }, name)
        assertEquals(must(settled.played!!.nodes), must(first.played!!.nodes), name)

        // Each text's own ink, not only its place: more than one colour where it is.
        val picture = first.png.pixels()
        for (t in texts) {
          val scale = picture.width.toFloat() / case.widthDp
          val inside = { v: Float, most: Int -> (v * scale).toInt().coerceIn(0, most) }
          val colours = (inside(t.top, picture.height) until inside(t.bottom, picture.height)).flatMap { y ->
            (inside(t.left, picture.width) until inside(t.right, picture.width)).map { x -> picture.getRGB(x, y) }
          }.toSet()
          assertTrue(colours.size > 4, "$name: \"${t.text!!.text}\" is drawn")
        }
      }
    }
  }

  /** A picture that arrives later is no fault: the pixels differ, and what must be there doesn't. */
  test("a late image only changes pixels") {
    val case = CatalogPreviews.cases(samples, WearFrames.Review).cases.single { it.design == "rows" && it.template == "wear-large" && it.frame == "galaxy" && it.example == "default" }
    val spec = RenderSpec(case.widthDp, case.heightDp)
    val document = CatalogPreviews.onCanvas(samples.resolve("designs/rows/wear-large.rc").readBytes().toByteString(), case.target, spec)
    val first = TemplateRenderer.firstDraw(document, Bindings(case.values), spec, late)
    val settled = TemplateRenderer.render(document, Bindings(case.values), spec, late)
    assertNotEquals(first.png, settled.png)
    fun green(png: ByteString) = png.pixels().let { p -> (0 until p.height).sumOf { y -> (0 until p.width).count { x -> p.getRGB(x, y) == Color.Green.value.shr(32).toInt() } } }
    assertEquals(0, green(first.png))
    assertTrue(green(settled.png) > 100)
  }
}

private val samples by lazy { File(requireNotNull(System.getProperty("livery.samples.wear")) { "run through Gradle: gradle/sample-catalogs.gradle.kts" }) }

private val green by lazy { ImageBitmap(16, 16).also { Canvas(it).drawRect(0f, 0f, 16f, 16f, Paint().apply { color = Color.Green }) } }

/** Every image arrives in the second frame, as one that isn't in memory may: the first drawn frame is one it waits for too. */
private val late = RcImageLoader { withFrameNanos {}; withFrameNanos { green } }

private fun ByteString.pixels() = ImageIO.read(toByteArray().inputStream())
