package ee.schimke.livery.render

import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageTypeSpecifier
import javax.imageio.metadata.IIOMetadataNode

/**
 * Encodes a sequence of PNG frames into a looping animated GIF using the JVM's built-in ImageIO
 * GIF writer (no external tools required).
 */
object GifEncoder {
  fun encode(pngFrames: List<ByteString>, delayCentiseconds: Int = 8): ByteString {
    require(pngFrames.isNotEmpty()) { "no frames to encode" }
    val out = ByteArrayOutputStream()
    val writer = ImageIO.getImageWritersByFormatName("gif").asSequence().firstOrNull()
      ?: error("no GIF ImageWriter available on this JVM")
    val decoded = pngFrames.mapIndexed { index, png ->
      ImageIO.read(ByteArrayInputStream(png.toByteArray()))
        ?: error("failed to decode PNG frame $index")
    }
    val canvasW = decoded.maxOf { it.width }
    val canvasH = decoded.maxOf { it.height }
    ImageIO.createImageOutputStream(out).use { ios ->
      writer.output = ios
      val param = writer.defaultWriteParam
      writer.prepareWriteSequence(null)
      for ((index, raw) in decoded.withIndex()) {
        val rgb = BufferedImage(canvasW, canvasH, BufferedImage.TYPE_INT_RGB).apply {
          val g = createGraphics()
          g.color = Color.WHITE
          g.fillRect(0, 0, canvasW, canvasH)
          g.drawImage(raw, 0, 0, null)
          g.dispose()
        }
        val metadata = writer.getDefaultImageMetadata(ImageTypeSpecifier.createFromRenderedImage(rgb), param)
        val formatName = metadata.nativeMetadataFormatName
        val root = metadata.getAsTree(formatName) as IIOMetadataNode
        val gce = node(root, "GraphicControlExtension")
        gce.setAttribute("disposalMethod", "none")
        gce.setAttribute("userInputFlag", "FALSE")
        gce.setAttribute("transparentColorFlag", "FALSE")
        gce.setAttribute("delayTime", delayCentiseconds.coerceAtLeast(2).toString())
        gce.setAttribute("transparentColorIndex", "0")
        if (index == 0) {
          val appExtensions = node(root, "ApplicationExtensions")
          val loop = IIOMetadataNode("ApplicationExtension").apply {
            setAttribute("applicationID", "NETSCAPE")
            setAttribute("authenticationCode", "2.0")
            userObject = byteArrayOf(0x1, 0x0, 0x0)
          }
          appExtensions.appendChild(loop)
        }
        metadata.setFromTree(formatName, root)
        writer.writeToSequence(IIOImage(rgb, null, metadata), param)
      }
      writer.endWriteSequence()
    }
    writer.dispose()
    return out.toByteArray().toByteString()
  }

  private fun node(root: IIOMetadataNode, name: String): IIOMetadataNode {
    for (i in 0 until root.length) {
      val item = root.item(i)
      if (item.nodeName.equals(name, ignoreCase = true)) return item as IIOMetadataNode
    }
    return IIOMetadataNode(name).also { root.appendChild(it) }
  }
}
