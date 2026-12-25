package ee.schimke.livery.instantiate

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testScope
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.composeai.rcplayer.protocol.RcBitmapData
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcDrawBitmap
import ee.schimke.composeai.rcplayer.protocol.RcFloatWord
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.livery.client.Bindings
import ee.schimke.livery.protocol.NamedValue
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.Base64
import javax.imageio.ImageIO
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import okio.ByteString.Companion.toByteString

val ImageSizesTest by testSuite(testConfig = TestConfig.testScope(isEnabled = false)) {
  test("jpeg and gif") {
    assertEquals(ImageSize(300, 170), imageSize(encoded("jpg")))
    assertEquals(ImageSize(300, 170), imageSize(encoded("gif")))
  }

  test("a jpegs other segments are skipped") {
    val jpeg = encoded("jpg")
    // An APP1 segment whose content looks like a frame header, then a fill byte before the next marker.
    val app1 = byteArrayOf(-1, 0xe1.toByte(), 0, 11, -1, 0xc0.toByte(), 0, 8, 8, 0, 1, 0, 1, -1)
    assertEquals(ImageSize(300, 170), imageSize(jpeg.copyOf(2) + app1 + jpeg.copyOfRange(2, jpeg.size)))
  }

  /** The first bytes of 300 × 170 files libwebp wrote. */
  test("every kind of webp") {
    assertEquals(ImageSize(300, 170), imageSize(base64("UklGRqAAAABXRUJQVlA4IJQAAABwDgCdASosAaoAP83m8XO/uDOsoCgD")), "lossy")
    assertEquals(ImageSize(300, 170), imageSize(base64("UklGRiYAAABXRUJQVlA4TBkAAAAvK0EqAAdQniKXov8BAUni//9URP/T")), "lossless")
    assertEquals(ImageSize(300, 170), imageSize(base64("UklGRs4AAABXRUJQVlA4WAoAAAAQAAAAKwEAqQAAQUxQSBMAAAABB1Ct")), "extended")
  }

  test("anything else has no size") {
    assertNull(imageSize(encoded("png")), "the embedding reads a PNG's")
    assertNull(imageSize(ByteArray(0)))
    assertNull(imageSize("<svg/>".encodeToByteArray()))
    val jpeg = encoded("jpg")
    for (n in 0..160) imageSize(jpeg.copyOf(n)) // cut short: no size, and nothing thrown
    assertNull(imageSize(jpeg.copyOf(20)))
    assertNull(imageSize("RIFF0000WEBPVP8 ".encodeToByteArray()))
  }

  /** A template declares 1 × 1 for an image it draws by URL; players that crop to that drew one pixel of a photo. */
  test("a fetched photo is embedded at its own size") {
    val tile = RcDocumentCodec.decode(object {}.javaClass.getResource("/demo-tile.rc")!!.readBytes(), RcWireLimits())
    val photo = RcBitmapData(900, 1, 1, RcBitmapData.TYPE_PNG_8888, RcBitmapData.ENCODING_URL, "livery:value/photo".encodeToByteArray())
    val edge = RcFloatWord.literal(0f) to RcFloatWord.literal(100f)
    val draw = RcDrawBitmap(photo.imageId, edge.first, edge.first, edge.second, edge.second, contentDescriptionId = 0)
    val template = RcDocumentCodec.encode(tile.copy(operations = tile.operations + photo + draw)).toByteString()
    for (format in listOf("jpg", "png")) {
      val bytes = encoded(format)
      val out = TemplateInstantiator { _, _, _ -> bytes.toByteString() }
        .instantiate(template, Bindings(mapOf("photo" to NamedValue.Image("https://cdn.example/a"))), 100, 100)
      val document = RcDocumentCodec.decode(assertIs<InstantiateResult.Ok>(out).bytes.toByteArray(), RcWireLimits())
      val embedded = document.operations.filterIsInstance<RcBitmapData>().single { it.data.contentEquals(bytes) }
      assertEquals(RcBitmapData.ENCODING_INLINE to (300 to 170), embedded.encoding to (embedded.width to embedded.height), format)
    }
  }
}

private fun encoded(format: String) = ByteArrayOutputStream()
  .also { assertTrue(ImageIO.write(BufferedImage(300, 170, BufferedImage.TYPE_INT_RGB), format, it)) }.toByteArray()

private fun base64(text: String) = Base64.getDecoder().decode(text)
