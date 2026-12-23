package ee.schimke.livery.share

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

internal actual suspend fun encodePng(image: ImageBitmap): ByteArray = withContext(Dispatchers.Default) {
  val skia = Image.makeFromBitmap(image.asSkiaBitmap())
  try {
    skia.encodeToData(EncodedImageFormat.PNG)?.bytes ?: error("PNG encoding failed")
  } finally {
    skia.close()
  }
}
