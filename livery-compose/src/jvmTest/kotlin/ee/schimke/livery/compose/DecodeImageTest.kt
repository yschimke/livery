package ee.schimke.livery.compose

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import de.infix.testBalloon.framework.core.testSuite
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import okio.ByteString
import okio.ByteString.Companion.toByteString

/** What [decodeImage] keeps of a picture for the size a template declares. */
val DecodeImageTest by testSuite {
  val photo = encoded(400, 400) { _, _ -> 0xff3366cc.toInt() }

  for ((declared, kept) in listOf(
    (1 to 1) to (400 to 400), // nothing declared
    (0 to 0) to (400 to 400),
    (96 to 96) to (100 to 100),
    (100 to 100) to (100 to 100),
    (101 to 101) to (200 to 200),
    (256 to 256) to (400 to 400),
    (560 to 560) to (400 to 400), // drawn larger than it is
    (96 to 300) to (400 to 400), // never below either side
  )) test("400 x 400 declared at ${declared.first} x ${declared.second} is kept at ${kept.first} x ${kept.second}") {
    assertEquals(kept, decodeImage(photo, declared.first, declared.second).size())
  }

  test("a picture keeps its shape") {
    assertEquals(200 to 100, decodeImage(encoded(801, 403) { _, _ -> -1 }, 96, 96).size())
  }

  test("halving averages pixels instead of skipping them") {
    // One-pixel black and white columns: skipping would leave all black or all white.
    val pixels = decodeImage(encoded(64, 64) { x, _ -> if (x % 2 == 0) 0xff000000.toInt() else -1 }, 16, 16).toPixelMap()
    for (x in 0 until 16) assertTrue(abs(pixels[x, 8].red - 0.5f) < 0.02f, "column $x is ${pixels[x, 8]}")
  }

  test("transparency and colour survive") {
    val pixels = decodeImage(encoded(64, 64) { x, _ -> if (x < 32) 0 else 0xff3366cc.toInt() }, 16, 16).toPixelMap()
    assertEquals(0f, pixels[2, 8].alpha)
    assertEquals(Color(0xff3366cc), pixels[13, 8])
  }
}

private fun ImageBitmap.size() = width to height

private fun encoded(width: Int, height: Int, argb: (x: Int, y: Int) -> Int): ByteString {
  val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
  for (y in 0 until height) for (x in 0 until width) image.setRGB(x, y, argb(x, y))
  return ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray().toByteString()
}
