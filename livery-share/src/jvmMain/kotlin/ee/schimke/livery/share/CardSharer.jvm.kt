package ee.schimke.livery.share

import androidx.compose.runtime.Composable
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.image.BufferedImage
import javax.imageio.ImageIO

/** The desktop has no share sheet: the card goes on the clipboard, to paste as a picture or as its message. */
@Composable actual fun rememberCardSharer(): CardSharer = ClipboardSharer

private val ClipboardSharer = CardSharer { card, shareAs ->
  try {
    Toolkit.getDefaultToolkit().systemClipboard.setContents(card.toTransferable(shareAs), null)
    ShareResult.Copied
  } catch (_: IllegalStateException) {
    // Another application holds the clipboard.
    ShareResult.Failed
  } catch (_: java.awt.HeadlessException) {
    ShareResult.Failed
  }
}

/** Offers the picture first, so an app that takes both pastes it, and the message where only text goes. */
internal fun SharedCard.toTransferable(shareAs: ShareAs): Transferable {
  val picture = png?.takeIf { shareAs == ShareAs.Image }?.let { opaque(ImageIO.read(it.inputStream())) }
  val data = buildMap<DataFlavor, Any> {
    picture?.let { put(DataFlavor.imageFlavor, it) }
    put(DataFlavor.stringFlavor, message)
  }
  return object : Transferable {
    override fun getTransferDataFlavors() = data.keys.toTypedArray()
    override fun isDataFlavorSupported(flavor: DataFlavor) = flavor in data
    override fun getTransferData(flavor: DataFlavor) = data[flavor] ?: throw UnsupportedFlavorException(flavor)
  }
}

/** AWT's clipboard drops a picture with transparency on some platforms (it writes a JPEG or BMP). */
private fun opaque(image: BufferedImage): BufferedImage =
  BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_RGB).also {
    val g = it.createGraphics()
    g.drawImage(image, 0, 0, java.awt.Color.WHITE, null)
    g.dispose()
  }
