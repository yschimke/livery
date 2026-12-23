package ee.schimke.livery.instantiate

import ee.schimke.composeai.rcplayer.protocol.RcBitmapData
import ee.schimke.composeai.rcplayer.protocol.RcDocument

/**
 * This document with each URL bitmap that [images] has bytes for declared at those bytes' own size.
 *
 * A template declares a placeholder size for an image it draws by URL (1 × 1), and rc-player-edit's
 * embedding corrects it for a PNG only. A player that crops to the declared size (the TypeScript one)
 * then drew a single pixel of a JPEG or WebP, stretched over the image's whole box.
 */
internal fun RcDocument.withImageSizes(images: Map<String, ByteArray>): RcDocument = copy(
  operations = operations.map { op ->
    if (op !is RcBitmapData || op.encoding != RcBitmapData.ENCODING_URL) return@map op
    val size = images[op.data.decodeToString()]?.let(::imageSize) ?: return@map op
    op.copy(width = size.width, height = size.height)
  },
)

internal data class ImageSize(val width: Int, val height: Int)

/**
 * The size a JPEG, WebP or GIF header declares; null for anything else (a PNG included, whose size the
 * embedding reads) and for a size a document can't hold. Never throws: the bytes come from the network.
 * EXIF orientation isn't read, so a JPEG a decoder turns on its side has its sides swapped here.
 */
internal fun imageSize(bytes: ByteArray): ImageSize? {
  val size = runCatching { jpegSize(bytes) ?: webpSize(bytes) ?: gifSize(bytes) }.getOrNull()
  return size?.takeIf { it.width in 1..0xffff && it.height in 1..0xffff }
}

private fun ByteArray.u8(at: Int): Int = this[at].toInt() and 0xff

private fun ByteArray.u16be(at: Int): Int = (u8(at) shl 8) or u8(at + 1)

private fun ByteArray.u16le(at: Int): Int = u8(at) or (u8(at + 1) shl 8)

private fun ByteArray.u24le(at: Int): Int = u16le(at) or (u8(at + 2) shl 16)

private fun ByteArray.ascii(at: Int, text: String): Boolean =
  size >= at + text.length && text.indices.all { u8(at + it) == text[it].code }

/** From the frame header (SOF0–SOF15), which follows any number of other segments. */
private fun jpegSize(b: ByteArray): ImageSize? {
  if (b.size < 4 || b.u8(0) != 0xff || b.u8(1) != 0xd8) return null
  var at = 2
  while (at + 9 <= b.size) {
    if (b.u8(at) != 0xff) return null
    val marker = b.u8(at + 1)
    when (marker) {
      0xff -> at++ // a fill byte before a marker
      0x01, in 0xd0..0xd7 -> at += 2 // no length follows
      0xd9, 0xda -> return null // the image data, with no frame header before it
      // The same range holds the Huffman (C4) and arithmetic (CC) tables and a reserved marker (C8).
      in 0xc0..0xcf -> {
        if (marker != 0xc4 && marker != 0xc8 && marker != 0xcc) return ImageSize(b.u16be(at + 7), b.u16be(at + 5))
        at += 2 + b.u16be(at + 2)
      }
      else -> at += 2 + b.u16be(at + 2)
    }
  }
  return null
}

/** From the first chunk: lossy (`VP8 `), lossless (`VP8L`) or extended (`VP8X`, its canvas). */
private fun webpSize(b: ByteArray): ImageSize? {
  if (!b.ascii(0, "RIFF") || !b.ascii(8, "WEBP")) return null
  return when {
    b.ascii(12, "VP8 ") -> ImageSize(b.u16le(26) and 0x3fff, b.u16le(28) and 0x3fff)
    b.ascii(12, "VP8L") -> {
      val bits = b.u16le(21) or (b.u16le(23) shl 16)
      ImageSize((bits and 0x3fff) + 1, ((bits ushr 14) and 0x3fff) + 1)
    }
    b.ascii(12, "VP8X") -> ImageSize(b.u24le(24) + 1, b.u24le(27) + 1)
    else -> null
  }
}

private fun gifSize(b: ByteArray): ImageSize? =
  if (b.ascii(0, "GIF87a") || b.ascii(0, "GIF89a")) ImageSize(b.u16le(6), b.u16le(8)) else null
