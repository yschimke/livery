package ee.schimke.livery.render.check

import kotlin.math.hypot

/**
 * Content that reaches the curved edge of the container its host draws it in, a round watch's most of
 * all, where a row that fits the container's rectangle can still run off its corner.
 *
 * Content is what the data puts there: each text's letters and each image input as it shows (an
 * avatar's circle, not its square). A design's own artwork may follow or cross the edge, and an
 * image that bleeds from one side of the container to the other is a background: neither is found.
 * A template drawn at its own size, in no host's container, has no edge to reach.
 *
 * [clearanceDp] is how far from the curve content must stay (`curved-edge:4`), for a design that
 * draws something along it.
 */
data class CurvedEdge(val clearanceDp: Float = 0f) : TemplateCheck {
  override val id = ID
  override val summary = "text or an image from the data that reaches a round container's curved edge (error)"
  override val readsImages = true

  override fun check(played: PlayedTemplate): List<Finding> {
    val container = played.container ?: return emptyList()
    val edge = Edge(played.widthDp.toFloat(), played.heightDp.toFloat(), container.cornerRadiusDp)
    if (edge.radius <= 0f) return emptyList()
    val texts = played.texts.filter { !it.text?.text.isNullOrBlank() }.mapNotNull { node ->
      finding("\"${node.text!!.text.short()}\"", node, node.letters.map { it.copy(left = it.left + SIDE_BEARING_DP, right = it.right - SIDE_BEARING_DP) }, edge)
    }
    val images = played.images.filterNot { bleeds(it, played) }.mapNotNull { image ->
      val b = image.bounds
      finding("an image", PlayedNode(kind = "Image", left = b.left, top = b.top, right = b.right, bottom = b.bottom), image.rows, edge)
    }
    return texts + images
  }

  private fun finding(what: String, node: PlayedNode, boxes: List<PlayedBox>, edge: Edge): Finding? {
    val points = boxes.flatMap { listOf(it.left to it.top, it.right to it.top, it.left to it.bottom, it.right to it.bottom) }
    val near = points.mapNotNull { (x, y) -> edge.corner(x, y)?.let { it to edge.beyond(x, y) } }
      .filter { (_, beyond) -> beyond > -maxOf(clearanceDp, TOUCH_DP) }
    if (near.isEmpty()) return null
    val corners = near.map { it.first }.distinct().sorted().joinToString(" and ") { it.words }
    val reaches = near.any { it.second > -TOUCH_DP }
    val how = if (reaches) "reaches the curved edge" else "is closer than ${clearanceDp.toString().removeSuffix(".0")} dp to the curved edge"
    return Finding(id, Severity.Error, "$what $how at the $corners", node)
  }

  /** An image across the whole container, or a part of one that shows around what is drawn over it. */
  private fun bleeds(image: PlayedImage, played: PlayedTemplate): Boolean {
    fun PlayedBox.across() = left <= BLEED_DP && right >= played.widthDp - BLEED_DP || top <= BLEED_DP && bottom >= played.heightDp - BLEED_DP
    val b = image.bounds
    if (b.across()) return true
    val holder = played.nodes.filter { n ->
      n.kind?.contains("Image") == true && n.left <= b.left + BLEED_DP && n.top <= b.top + BLEED_DP && n.right >= b.right - BLEED_DP && n.bottom >= b.bottom - BLEED_DP
    }.minByOrNull { it.width * it.height }
    return holder != null && PlayedBox(holder.left, holder.top, holder.right, holder.bottom).across()
  }

  private enum class Corner(val words: String) { TopLeft("top left"), TopRight("top right"), BottomLeft("bottom left"), BottomRight("bottom right") }

  /** The container's outline: its corners are quarter circles no larger than half its shorter side. */
  private class Edge(val width: Float, val height: Float, cornerRadius: Float) {
    val radius = minOf(cornerRadius, width / 2, height / 2)

    /** The corner whose curve ([x], [y]) is beside, or null beside a straight side. */
    fun corner(x: Float, y: Float): Corner? {
      val left = x < radius
      val right = x > width - radius
      val top = y < radius
      val bottom = y > height - radius
      return when {
        top && left -> Corner.TopLeft
        top && right -> Corner.TopRight
        bottom && left -> Corner.BottomLeft
        bottom && right -> Corner.BottomRight
        else -> null
      }
    }

    /** How far past the curve a point beside it is, in dp; negative inside. */
    fun beyond(x: Float, y: Float): Float =
      hypot(x - x.coerceIn(radius, width - radius), y - y.coerceIn(radius, height - radius)) - radius
  }

  companion object {
    const val ID: String = "curved-edge"

    /** This near the curve is at it: content its container clips ends here, and never beyond. */
    private const val TOUCH_DP = 0.25f
    private const val BLEED_DP = 1f

    /** The room a font leaves beside a line's first and last letters. */
    private const val SIDE_BEARING_DP = 1f
  }
}
