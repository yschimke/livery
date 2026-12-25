package ee.schimke.livery.capture.cmp

import de.infix.testBalloon.framework.core.testSuite
import androidx.compose.ui.graphics.Color
import ee.schimke.composeai.rccreation.compose.layout.RemoteColumn
import ee.schimke.composeai.rccreation.compose.layout.RemoteText
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxSize
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.composeai.rccreation.compose.modifier.padding
import ee.schimke.composeai.rccreation.compose.state.rc
import ee.schimke.composeai.rccreation.compose.state.rdp
import ee.schimke.composeai.rccreation.compose.state.rs
import ee.schimke.composeai.rccreation.compose.state.rsp
import ee.schimke.composeai.rccreation.compose.text.RemoteTextAlign
import ee.schimke.livery.client.Bindings
import ee.schimke.livery.protocol.Surfaces
import ee.schimke.livery.protocol.Target
import ee.schimke.livery.render.RenderSpec
import ee.schimke.livery.render.TemplateRenderer
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** Where a played text says its letters are (`PlayedNode.letters`) is where its pixels are, however it is aligned. */
val PlayedLettersTest by testSuite {
  for ((name, align) in listOf("start" to RemoteTextAlign.Start, "center" to RemoteTextAlign.Center, "end" to RemoteTextAlign.End)) for (text in listOf("HEH", "HEEEEEEH HEH")) for (pad in listOf(0, 20)) {
    test("letters are where the ink is: $text aligned $name padded $pad") {
      val template = runBlocking {
        LiveryCapture.capture(Target(Surfaces.IN_APP, 7, listOf("androidx")), 100, 60) {
          RemoteColumn(RemoteModifier.fillMaxSize()) {
            RemoteText(text.rs, RemoteModifier.fillMaxWidth().padding(horizontal = pad.rdp), color = Color.Black.rc, fontSize = 14.rsp, textAlign = align)
          }
        }
      }
      val drawn = TemplateRenderer.render(template.bytes, Bindings.EMPTY, RenderSpec(100, 60, background = 0xFFFFFFFF))
      val image = ImageIO.read(drawn.png.toByteArray().inputStream())
      val letters = drawn.played!!.texts.single().letters
      for (line in letters) {
        val rows = (line.top * 2).toInt()..(line.bottom * 2).toInt()
        val ink = (0 until image.width).filter { x -> rows.any { y -> image.getRGB(x, y) and 0xFF < 128 } }
        assertTrue(ink.isNotEmpty(), "$letters: no ink")
        assertTrue(abs(ink.first() / 2f - line.left) <= 2f && abs((ink.last() + 1) / 2f - line.right) <= 2f, "$letters: ink ${ink.first() / 2f}..${(ink.last() + 1) / 2f}")
      }
    }
  }
}
