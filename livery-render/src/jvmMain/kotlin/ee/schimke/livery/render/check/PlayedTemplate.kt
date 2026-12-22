package ee.schimke.livery.render.check

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.toSize
import ee.schimke.composeai.rcplayer.compose.RcComponentIdKey
import ee.schimke.composeai.rcplayer.compose.RcComponentKindKey
import kotlinx.serialization.Serializable

/**
 * What a template drew when it was played: every node of its semantics tree, in dp, with each
 * text as the player laid it out. A [TemplateCheck] reads only this, so a check needs no player,
 * and a new check needs nothing new from the renderer unless it looks at something no node says.
 */
data class PlayedTemplate(
  val widthDp: Int,
  val heightDp: Int,
  val nodes: List<PlayedNode>,
  /** The host's container it was drawn in; null at the template's own size. */
  val container: PlayedContainer? = null,
  /** The image inputs as they show, for a check that [reads them][TemplateCheck.readsImages]. */
  val images: List<PlayedImage> = emptyList(),
) {
  val texts: List<PlayedNode> get() = nodes.filter { it.text != null }

  companion object {
    /**
     * The nodes of [owners] (a scene's semantics, unmerged: each text its own node) at [density].
     * A node with no area was laid out but not drawn (hidden, or squeezed to nothing), so it isn't
     * one, except a text laid out with a size whose parents clip all of it: a label that a box cut
     * off entirely, with nothing of it left to see. Nor is a node that was measured and not placed:
     * the player's trial layouts, still there after a first frame.
     */
    fun of(owners: Collection<SemanticsOwner>, widthDp: Int, heightDp: Int, density: Float): PlayedTemplate = of(owners, widthDp, heightDp, density, emptyMap())

    /** As above, with each text's [letters][PlayedNode.letters] from where the player [placed] it, by component. */
    internal fun of(owners: Collection<SemanticsOwner>, widthDp: Int, heightDp: Int, density: Float, placed: Map<Int, PlacedText>): PlayedTemplate =
      PlayedTemplate(
        widthDp,
        heightDp,
        owners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) }
          .filter { it.layoutInfo.isPlaced }
          .filter { it.boundsInRoot.width > 0f && it.boundsInRoot.height > 0f || it.clippedAway() }
          .map { it.played(density, placed) },
      )

    private fun SemanticsNode.played(density: Float, placed: Map<Int, PlacedText>): PlayedNode {
      // Where it shows; for a text clipped away, where it was laid out, with nothing of it showing.
      val shown = boundsInRoot.takeIf { it.width > 0f && it.height > 0f }
      val b = shown ?: Rect(positionInRoot, size.toSize())
      return PlayedNode(
        componentId = config.getOrNull(RcComponentIdKey),
        kind = config.getOrNull(RcComponentKindKey),
        left = b.left / density, top = b.top / density, right = b.right / density, bottom = b.bottom / density,
        clickable = config.getOrNull(SemanticsActions.OnClick) != null,
        text = config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }?.let { text ->
          layout()?.let { PlayedText.of(text, it, visibleWidthPx = shown?.width ?: 0f, visibleHeightPx = shown?.height ?: 0f) }
        },
        letters = config.getOrNull(RcComponentIdKey)?.let { placed[it] }?.letters(density).orEmpty(),
      )
    }

    /** A text with a size of its own that its parents show none of. */
    private fun SemanticsNode.clippedAway(): Boolean =
      size.width > 0 && size.height > 0 && !config.getOrNull(SemanticsProperties.Text).isNullOrEmpty()

    private fun SemanticsNode.layout(): TextLayoutResult? {
      val results = mutableListOf<TextLayoutResult>()
      config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
      return results.firstOrNull()
    }
  }
}

/** One node a template drew: where, in dp from the template's top left, and what it is. */
@Serializable
data class PlayedNode(
  /** The Remote Compose component it is, when the player says (it does for a checked render). */
  val componentId: Int? = null,
  /** The component's kind, as the player names it (`Text`, `Box`, …). */
  val kind: String? = null,
  val left: Float,
  val top: Float,
  val right: Float,
  val bottom: Float,
  val clickable: Boolean = false,
  /** Its text as laid out, for a text node. */
  val text: PlayedText? = null,
  /** For a text node, where the letters of each line that shows are. */
  val letters: List<PlayedBox> = emptyList(),
) {
  val width: Float get() = right - left
  val height: Float get() = bottom - top
}

/** A text as the player laid it out: how much of it shows, and how the rest was cut. */
@Serializable
data class PlayedText(
  val text: String,
  /** What a person sees: the text up to the last line that shows whole, with "…" when cut. */
  val shown: String,
  val lines: Int,
  /** The text was laid out with an ellipsis: its lines ran out (`maxLines`), so the design chose to cut it. */
  val ellipsized: Boolean,
  /**
   * The text was cut with no ellipsis: its box (or a parent's) is shorter or narrower than its
   * lines, so a line shows in part or not at all (an ellipsis among them). Never a design's choice.
   */
  val clipped: Boolean,
  /**
   * The characters no font this machine has can draw, each once, which show as empty boxes: neither
   * the text's own font nor any the system falls back to. Apart from [cut]: a text may be either.
   */
  val missingGlyphs: List<String> = emptyList(),
) {
  val cut: Boolean get() = ellipsized || clipped

  companion object {
    /**
     * [layout] of [text], drawn in a box [visibleWidthPx] by [visibleHeightPx] after its parents'
     * clips. Clipping is measured apart from the ellipsis: an ellipsized title whose parent shows
     * fewer lines than it laid out is clipped too, and its ellipsis never shows.
     */
    fun of(text: String, layout: TextLayoutResult, visibleWidthPx: Float, visibleHeightPx: Float): PlayedText {
      val count = layout.lineCount
      val ellipsized = (0 until count).any { layout.isLineEllipsized(it) }
      // The lines that show: inside the text's own box and inside what its parents let show. A
      // player sizes the box with its own font metrics, which can put a line's bottom a pixel or
      // two below it (a tall face, a font's padding) with nothing cut; a line counts as cut when
      // more of it than that is outside.
      val room = minOf(layout.size.height.toFloat(), visibleHeightPx)
      val whole = (0 until count).count { line ->
        val height = layout.getLineBottom(line) - layout.getLineTop(line)
        layout.getLineBottom(line) - room <= maxOf(SLACK_PX, height * LINE_SLACK)
      }
      // Across: a line that shows is wider than what its parents let show. The node's box is its
      // lines' width, not its layout's (centred text sits inside a wider layout), so a line's
      // width is compared, not where it sits, with the same allowance for the player's metrics.
      val tooWide = (0 until whole).any { line ->
        val height = layout.getLineBottom(line) - layout.getLineTop(line)
        layout.getLineRight(line) - layout.getLineLeft(line) - visibleWidthPx > maxOf(SLACK_PX, height * LINE_SLACK)
      }
      val visibleEnd = if (whole == 0) 0 else layout.getLineEnd(whole - 1, visibleEnd = true)
      val clipped = whole < count || tooWide || layout.didOverflowWidth ||
        (!ellipsized && visibleEnd < text.trimEnd().length)
      val cut = ellipsized || clipped
      return PlayedText(text, if (cut) text.take(visibleEnd).trimEnd() + "…" else text, count, ellipsized, clipped, missingGlyphs(text, layout))
    }

    /** Past its box, a line may reach this much of its height, or [SLACK_PX], and still show. */
    private const val LINE_SLACK = 0.2f
    private const val SLACK_PX = 2f
  }
}

/**
 * A text the player placed: its [layout], and the box it is laid out in, inside the component's
 * padding. A text node's own box is the component's, which says neither where aligned lines start
 * nor how far down the first one is.
 */
internal class PlacedText(private val content: LayoutCoordinates, private val layout: TextLayoutResult) {
  /**
   * Where each line's letters are, from their capitals' tops to the baseline: a line's own box
   * holds room above and below them that nothing is drawn in. Cut to what the parents' clips show.
   */
  fun letters(density: Float): List<PlayedBox> {
    if (!content.isAttached) return emptyList()
    val shown = content.boundsInRoot()
    return (0 until layout.lineCount).mapNotNull { line ->
      val size = layout.layoutInput.style.fontSize
      val capitals = CAP_HEIGHT * if (size.isSp) with(layout.layoutInput.density) { size.toPx() } else layout.getLineBottom(line) - layout.getLineTop(line)
      val baseline = layout.getLineBaseline(line)
      val start = content.localToRoot(Offset(layout.getLineLeft(line), baseline - capitals))
      val end = content.localToRoot(Offset(layout.getLineRight(line), baseline))
      val box = Rect(start, end).intersect(shown)
      if (box.width <= 0f || box.height <= 0f) null
      else PlayedBox(box.left / density, box.top / density, box.right / density, box.bottom / density)
    }
  }

  private companion object {
    /** A capital's height, as a share of the font size: 0.7 or so in most faces. */
    const val CAP_HEIGHT = 0.7f
  }
}
