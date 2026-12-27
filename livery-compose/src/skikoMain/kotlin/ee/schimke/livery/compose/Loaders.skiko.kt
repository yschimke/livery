package ee.schimke.livery.compose

import okio.ByteString
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font as PlatformFont
import ee.schimke.composeai.rcplayer.compose.RcDisplay
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorInfo
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import org.jetbrains.skia.impl.use

internal actual fun decodeImage(bytes: ByteString, widthPx: Int, heightPx: Int): ImageBitmap {
  var image = Image.makeFromEncoded(bytes.toByteArray())
  repeat(halvings(image.width, image.height, widthPx, heightPx)) { image = image.halved() }
  return image.toComposeImageBitmap()
}

private fun Image.halved(): Image {
  val info = ImageInfo(ColorInfo(ColorType.N32, ColorAlphaType.PREMUL, colorSpace), width / 2, height / 2)
  return Surface.makeRaster(info).use { surface ->
    // An odd last row or column is left out, so that each pixel averages exactly four.
    val source = Rect.makeWH(info.width * 2f, info.height * 2f)
    val target = Rect.makeWH(info.width.toFloat(), info.height.toFloat())
    surface.canvas.drawImageRect(this, source, target, SamplingMode.LINEAR, null, true)
    surface.makeImageSnapshot()
  }
}

internal actual fun fontFrom(sha256: String, bytes: ByteString, weight: FontWeight, style: FontStyle): Font =
  PlatformFont(sha256, bytes.toByteArray(), weight, style)

/** No display is known before a window composes; the first slot's composition records it. */
internal actual fun platformDisplay(): RcDisplay? = null

/** Nothing to defer on desktop, iOS or the web. */
@androidx.compose.runtime.Composable internal actual fun AfterFirstTemplateFrame() = Unit
