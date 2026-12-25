package ee.schimke.livery.render

import de.infix.testBalloon.framework.core.testSuite
import okio.ByteString.Companion.toByteString
import ee.schimke.livery.client.Bindings
import ee.schimke.livery.protocol.NamedValue
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

val TemplateRendererTest by testSuite {
  test("renders a png at the requested size") {
    val png = render("On", true)
    val image = ImageIO.read(png.toByteArray().inputStream())
    assertEquals(400, image.width); assertEquals(200, image.height)
    val colours = (0 until image.width step 8).flatMap { x -> (0 until image.height step 8).map { y -> image.getRGB(x, y) } }.toSet()
    assertTrue(colours.size > 1, "not a blank image")
    System.getProperty("livery.render.out")?.let { File(it).apply { mkdirs() }.resolve("tile-on.png").writeBytes(png.toByteArray()) }
  }

  test("the values are in the first image") {
    assertNotEquals(render("On", true), render("Off", false), "different values draw differently")
  }
}

private val tile by lazy { object {}.javaClass.getResource("/demo-tile.rc")!!.readBytes().toByteString() }

private fun render(state: String, on: Boolean) = TemplateRenderer.png(
  tile,
  Bindings(mapOf("light.kitchen.state" to NamedValue.Str(state), "light.kitchen.is_on" to NamedValue.B(on))),
  RenderSpec(widthDp = 200, heightDp = 100, density = 2f, dark = true),
)
