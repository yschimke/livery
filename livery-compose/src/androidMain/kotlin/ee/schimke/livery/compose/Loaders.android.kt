package ee.schimke.livery.compose

import okio.sink
import okio.buffer
import okio.ByteString
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import ee.schimke.composeai.rcplayer.compose.RcDisplay
import java.io.File

internal actual fun decodeImage(bytes: ByteString, widthPx: Int, heightPx: Int): ImageBitmap {
  val array = bytes.toByteArray()
  val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
  BitmapFactory.decodeByteArray(array, 0, array.size, options)
  options.inJustDecodeBounds = false
  // Only a JPEG is averaged as it is sampled, and by 8 at most; for the rest, sampling skips pixels.
  if (options.outMimeType == "image/jpeg") {
    options.inSampleSize = 1 shl halvings(options.outWidth, options.outHeight, widthPx, heightPx).coerceAtMost(3)
  }
  var bitmap = checkNotNull(BitmapFactory.decodeByteArray(array, 0, array.size, options)) { "not an image" }
  val half = Matrix().apply { setScale(0.5f, 0.5f) }
  repeat(halvings(bitmap.width, bitmap.height, widthPx, heightPx)) {
    // An odd last row or column is left out, so that each pixel averages exactly four.
    bitmap = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width / 2 * 2, bitmap.height / 2 * 2, half, true)
  }
  return bitmap.asImageBitmap()
}

/** Android loads fonts from files: written once per hash to the app's cache (`java.io.tmpdir`). */
internal actual fun fontFrom(sha256: String, bytes: ByteString, weight: FontWeight, style: FontStyle): Font {
  val file = File(System.getProperty("java.io.tmpdir"), "livery-font-$sha256")
  if (!file.isFile || file.length() != bytes.size.toLong()) file.sink().buffer().use { it.write(bytes) }
  return Font(file, weight, style)
}

/**
 * The device's display, before anything has composed: what an app's first composition reads as
 * `LocalDensity` unless it overrides the density, so work prepared ahead of it (a splash screen's
 * `startup`) is the work the first slot looks up.
 */
internal actual fun platformDisplay(): RcDisplay? {
  val resources = android.content.res.Resources.getSystem()
  return RcDisplay(resources.displayMetrics.density, resources.configuration.fontScale)
}
