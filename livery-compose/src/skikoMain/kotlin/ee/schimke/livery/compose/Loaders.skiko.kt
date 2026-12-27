package ee.schimke.livery.compose

import okio.ByteString
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font as PlatformFont
import ee.schimke.composeai.rcplayer.compose.RcDisplay
import org.jetbrains.skia.Image

/** Skia's own decoder has no sampling here: the picture is decoded whole, then halved ([decodeImage]). */
internal actual fun decodeSampled(bytes: ByteString, minWidthPx: Int, minHeightPx: Int): ImageBitmap =
  Image.makeFromEncoded(bytes.toByteArray()).toComposeImageBitmap()

internal actual fun fontFrom(sha256: String, bytes: ByteString, weight: FontWeight, style: FontStyle): Font =
  PlatformFont(sha256, bytes.toByteArray(), weight, style)

/** No display is known before a window composes; the first slot's composition records it. */
internal actual fun platformDisplay(): RcDisplay? = null

/** Nothing to defer on desktop, iOS or the web. */
@androidx.compose.runtime.Composable internal actual fun AfterFirstTemplateFrame() = Unit
