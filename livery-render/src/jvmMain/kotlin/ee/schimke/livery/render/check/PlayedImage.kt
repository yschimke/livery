package ee.schimke.livery.render.check

import kotlinx.serialization.Serializable

/** The container a host draws a template in, in dp: a rounded rectangle as large as the picture. */
data class PlayedContainer(val cornerRadiusDp: Float)

/** A box in dp from the template's top left. */
@Serializable
data class PlayedBox(val left: Float, val top: Float, val right: Float, val bottom: Float)

/**
 * The pixels one image of the data's put on screen, after every clip: an avatar's circle rather than
 * its square. In dp from the template's top left; [rows] are the pixel rows it shows in, each as wide
 * as the image is there.
 */
data class PlayedImage(val bounds: PlayedBox, val rows: List<PlayedBox>) {
  companion object {
    /**
     * The images in two pictures of the same template, [a] and [b] (ARGB, [width] wide), that
     * differ only in what its images hold: each connected area that changed is one.
     */
    internal fun between(a: IntArray, b: IntArray, width: Int, density: Float): List<PlayedImage> {
      val left = BooleanArray(a.size) { differs(a[it], b[it]) }
      val stack = ArrayDeque<Int>()
      val images = mutableListOf<PlayedImage>()
      for (start in left.indices) {
        if (!left[start]) continue
        val spans = sortedMapOf<Int, IntRange>()
        left[start] = false
        stack.addLast(start)
        while (stack.isNotEmpty()) {
          val p = stack.removeLast()
          val x = p % width
          val y = p / width
          spans[y] = spans[y]?.let { minOf(it.first, x)..maxOf(it.last, x) } ?: x..x
          fun visit(q: Int) { if (left[q]) { left[q] = false; stack.addLast(q) } }
          if (x > 0) visit(p - 1)
          if (x < width - 1) visit(p + 1)
          if (p >= width) visit(p - width)
          if (p + width < left.size) visit(p + width)
        }
        val rows = spans.map { (y, xs) -> PlayedBox(xs.first / density, y / density, (xs.last + 1) / density, (y + 1) / density) }
        // A pixel or two is an edge drawn differently, not an image.
        if (rows.size / density >= 1f) images += PlayedImage(PlayedBox(rows.minOf { it.left }, rows.first().top, rows.maxOf { it.right }, rows.last().bottom), rows)
      }
      return images
    }

    /** Drawn black in one and white in the other, a pixel at least a quarter covered by the image. */
    private fun differs(a: Int, b: Int): Boolean =
      listOf(16, 8, 0).any { kotlin.math.abs((a shr it and 0xFF) - (b shr it and 0xFF)) >= 64 }
  }
}
