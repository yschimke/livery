package ee.schimke.livery.render

import de.infix.testBalloon.framework.core.testSuite
import okio.ByteString.Companion.toByteString
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.assertEquals

val GifEncoderTest by testSuite {
  test("normalizes varying frame heights to max canvas size") {
    val gif = GifEncoder.encode(
      listOf(
        png(60, 30, Color.RED),
        png(60, 70, Color.GREEN),
        png(60, 45, Color.BLUE),
      ),
      delayCentiseconds = 10,
    )
    assertEquals("GIF89a", gif.substring(0, 6).utf8())
    val reader = ImageIO.getImageReadersByFormatName("gif").next()
    ImageIO.createImageInputStream(ByteArrayInputStream(gif.toByteArray())).use { iis ->
      reader.input = iis
      assertEquals(3, reader.getNumImages(true))
      for (i in 0 until 3) {
        assertEquals(60, reader.getWidth(i))
        assertEquals(70, reader.getHeight(i))
      }
    }
    reader.dispose()
  }
}

private fun png(width: Int, height: Int, color: Color) = ByteArrayOutputStream().use { out ->
  val img = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB).apply {
    val g = createGraphics()
    g.color = color
    g.fillRect(0, 0, width, height)
    g.dispose()
  }
  ImageIO.write(img, "png", out)
  out.toByteArray().toByteString()
}
