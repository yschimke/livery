package ee.schimke.livery.instantiate

import ee.schimke.composeai.rcplayer.edit.RcDisplay
import ee.schimke.composeai.rcplayer.edit.RcTargetProfiles
import ee.schimke.composeai.rcplayer.edit.hasCustomFamily
import ee.schimke.composeai.rcplayer.edit.styledTextAsImages
import ee.schimke.composeai.rcplayer.edit.validateFor
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.composeai.rcplayer.runtime.RcStyledText
import ee.schimke.composeai.rcplayer.runtime.RcTextRasterizer
import ee.schimke.composeai.rcwidget.RcWearFrame
import okio.ByteString.Companion.toByteString

/**
 * Which of a widget's texts to draw as images, and what draws them, for a host whose text renderer
 * can't show their style ([withTextImages]).
 *
 * @property rasterizer draws a text, or answers null for one whose font it hasn't: rc-players'
 *   `RcComposeTextRasterizer` over the template's catalog fonts (`LiveryResources.typefaces`).
 * @property wrapWidthDp the widest a text's slot can be, by its component; null for the container's width inside its
 *   padding. An image wider than its slot is drawn smaller, never cut.
 * @property select the texts to draw, by their style as the watch reads it: those in a font of the
 *   catalog's own by default.
 */
class WidgetTextImages(
  val rasterizer: RcTextRasterizer,
  val wrapWidthDp: (componentId: Int) -> Float? = { null },
  val select: (RcStyledText) -> Boolean = { it.hasCustomFamily() },
)

/**
 * This Glance Wear widget with the texts [texts] selects drawn as images, for a watch with
 * [display] and a widget in [frame]. Each keeps its place, its taps and, for a screen reader, its
 * words. Text the host changes, and text [WidgetTextImages.rasterizer] declines, stays text.
 *
 * This result unchanged when nothing was drawn, or when the document would pass [maxBytes] or hold
 * something the Wear widget profile doesn't: the watch then draws the text its own way.
 */
fun InstantiateResult.Ok.withTextImages(texts: WidgetTextImages, frame: RcWearFrame, display: RcDisplay, maxBytes: Long = Long.MAX_VALUE): InstantiateResult.Ok {
  val inside = (frame.widthDp - 2 * frame.horizontalPaddingDp).coerceAtLeast(1f)
  val drawn = RcDocumentCodec.decode(bytes.toByteArray(), RcWireLimits())
    .styledTextAsImages(RcTargetProfiles.WEAR_WIDGETS, texts.rasterizer, display, { texts.wrapWidthDp(it) ?: inside }, texts.select)
  if (drawn.images.isEmpty() || drawn.document.validateFor(RcTargetProfiles.WEAR_WIDGETS).isNotEmpty()) return this
  val encoded = RcDocumentCodec.encode(drawn.document).toByteString()
  return if (encoded.size > maxBytes) this else copy(bytes = encoded)
}
