package ee.schimke.livery.share

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.roundToInt

/** The width a picture is captured at unless a call says otherwise: sharp in a chat or a feed on any phone. */
const val DEFAULT_SNAPSHOT_WIDTH_PX: Int = 1200

/**
 * What a composable marked with [cardSnapshot] draws, to capture as a picture. The composable is on
 * screen as usual (a share preview, a card in a list): [capture] takes what it shows then, its
 * images as loaded as they are there, and an animation at the frame it is on.
 */
@Stable
class CardSnapshot internal constructor(internal val layer: GraphicsLayer, private val context: GraphicsContext) {
  /** Whether the composable has drawn, so there is something to [capture]. Compose state: a button may be enabled by it. */
  var isReady: Boolean by mutableStateOf(false)
    internal set

  /**
   * The composable as a picture [widthPx] wide and as tall as its shape makes it. Its drawing is
   * replayed at that size, not its pixels enlarged, so text and shapes are sharp however narrow it
   * is on screen. [background] goes behind it: without one, whatever the composable leaves clear
   * (outside rounded corners) is transparent, which apps that turn pictures into JPEGs show black.
   *
   * Call it from the main thread, once the composable has drawn ([isReady]).
   */
  suspend fun capture(widthPx: Int = DEFAULT_SNAPSHOT_WIDTH_PX, background: Color = Color.Unspecified): ImageBitmap {
    val drawn = layer.size
    check(drawn != IntSize.Zero) { "nothing drawn yet: put Modifier.cardSnapshot on a composable that is on screen" }
    val size = scaledTo(drawn, widthPx)
    val scaled = context.createGraphicsLayer()
    try {
      scaled.record(Density(1f), LayoutDirection.Ltr, size) {
        if (background.isSpecified) drawRect(background)
        scale(size.width / drawn.width.toFloat(), size.height / drawn.height.toFloat(), Offset.Zero) { drawLayer(layer) }
      }
      return scaled.toImageBitmap()
    } finally {
      context.releaseGraphicsLayer(scaled)
    }
  }

  /** [capture], encoded as a PNG: what a [SharedCard] carries. */
  suspend fun capturePng(widthPx: Int = DEFAULT_SNAPSHOT_WIDTH_PX, background: Color = Color.Unspecified): ByteArray =
    encodePng(capture(widthPx, background))
}

/** A [CardSnapshot] for one composable: pass it to [cardSnapshot]. */
@Composable
fun rememberCardSnapshot(): CardSnapshot {
  val layer = rememberGraphicsLayer()
  val context = LocalGraphicsContext.current
  return remember(layer, context) { CardSnapshot(layer, context) }
}

/** Keeps what this composable draws in [snapshot], and draws it as it would without. */
fun Modifier.cardSnapshot(snapshot: CardSnapshot): Modifier = drawWithContent {
  snapshot.layer.record { this@drawWithContent.drawContent() }
  // The layer's own size isn't state, so what reads isReady is told here.
  if (snapshot.layer.size != IntSize.Zero) snapshot.isReady = true
  drawLayer(snapshot.layer)
}

/** The longest side a picture may have: the texture limit of the GPUs that draw it. */
internal const val MAX_SIDE_PX = 4096

/** [drawn] at [widthPx] wide with its shape kept, narrower where its height would pass [MAX_SIDE_PX]. */
internal fun scaledTo(drawn: IntSize, widthPx: Int): IntSize {
  require(widthPx in 1..MAX_SIDE_PX) { "a picture is 1 to $MAX_SIDE_PX px wide, not $widthPx" }
  val factor = minOf(widthPx / drawn.width.toFloat(), MAX_SIDE_PX / drawn.height.toFloat())
  return IntSize((drawn.width * factor).roundToInt().coerceAtLeast(1), (drawn.height * factor).roundToInt().coerceAtLeast(1))
}

/** [image] as a PNG, encoded off the main thread where the platform has another. */
internal expect suspend fun encodePng(image: ImageBitmap): ByteArray
