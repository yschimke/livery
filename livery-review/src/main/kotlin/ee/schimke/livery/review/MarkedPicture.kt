package ee.schimke.livery.review

import ee.schimke.livery.render.check.PlayedBox
import java.awt.BasicStroke
import java.awt.Color
import java.awt.RenderingHints
import java.awt.geom.Rectangle2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import okio.ByteString
import okio.ByteString.Companion.toByteString

/**
 * The part of [png] (drawn at [density]) around [bounds], with [bounds] outlined in red and, for a
 * container with rounded corners, its edge in amber, since a picture is drawn as a full rectangle.
 */
internal fun markedPicture(png: ByteString, bounds: PlayedBox, density: Float, cornerRadiusDp: Float): ByteString {
  val picture = ImageIO.read(png.toByteArray().inputStream())
  val all = Rectangle2D.Float(0f, 0f, picture.width / density, picture.height / density)
  // Room around it, and never a sliver: a short word still shows what it sits beside.
  val width = maxOf(bounds.right - bounds.left + 2 * MARGIN_DP, MIN_WIDTH_DP)
  val height = maxOf(bounds.bottom - bounds.top + 2 * MARGIN_DP, MIN_HEIGHT_DP)
  val around = Rectangle2D.Float((bounds.left + bounds.right - width) / 2, (bounds.top + bounds.bottom - height) / 2, width, height)
  val shown = around.createIntersection(all).takeIf { it.width >= 1 && it.height >= 1 } ?: all
  val out = BufferedImage((shown.width * density).toInt().coerceAtLeast(1), (shown.height * density).toInt().coerceAtLeast(1), BufferedImage.TYPE_INT_ARGB)
  val g = out.createGraphics()
  try {
    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    g.drawImage(picture, -(shown.x * density).toInt(), -(shown.y * density).toInt(), null)
    g.scale(density.toDouble(), density.toDouble())
    g.translate(-shown.x, -shown.y)
    if (cornerRadiusDp > 0f) {
      g.stroke = BasicStroke(1f)
      g.color = Color(0xFFB300)
      g.draw(RoundRectangle2D.Float(0.5f, 0.5f, all.width - 1, all.height - 1, 2 * cornerRadiusDp, 2 * cornerRadiusDp))
    }
    g.stroke = BasicStroke(1.5f)
    g.color = Color(0xFF1744)
    g.draw(Rectangle2D.Float(bounds.left - 1, bounds.top - 1, bounds.right - bounds.left + 2, bounds.bottom - bounds.top + 2))
  } finally {
    g.dispose()
  }
  return ByteArrayOutputStream().also { ImageIO.write(out, "png", it) }.toByteArray().toByteString()
}

private const val MARGIN_DP = 16f
private const val MIN_WIDTH_DP = 96f
private const val MIN_HEIGHT_DP = 56f
