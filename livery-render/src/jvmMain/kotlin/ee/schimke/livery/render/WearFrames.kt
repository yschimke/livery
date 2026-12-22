package ee.schimke.livery.render

import ee.schimke.composeai.rcwidget.RcWearContainerType
import ee.schimke.composeai.rcwidget.RcWearFrame
import ee.schimke.composeai.rcwidget.RcWearHost

/** A container a Wear widget is drawn in, by the name its pictures and findings carry (`galaxy-216dp`). */
data class WearFrame(val name: String, val frame: RcWearFrame)

/** The containers a Wear widget is checked in, and at what font scales. */
object WearFrames {
  /** The user's text size: as designed, and one step up. */
  val FontScales: List<Float> = listOf(1f, 1.3f)

  /**
   * Every container shape a watch gives a widget. Each is the drawing canvas, with the padding
   * inside it: a round 240 dp screen's Large container is 160 × 136 dp, not 240 dp wide.
   *
   * - `pixel`, `pixel-204dp` (squircle) and `galaxy`, `galaxy-216dp` (round): `RcWearHost.Previews`,
   *   the frames of Glance Wear's own previews up to 1.0.0-alpha24.
   * - `compact`, `compact-204dp`: the squircle from alpha25, with deeper insets. The older one
   *   stays, for the watches that still report it.
   * - `rectangle`: a host with square corners.
   * - `tile`: a widget shown through API 37's compatibility tile. Its host reports 165.6 ×
   *   114.2272 dp and paints 8 dp more on every side, so the canvas is 181.6 × 130.2272 dp. Those
   *   were measured on one host; its corner radius wasn't, and is the squircle's here.
   */
  val Review: List<WearFrame> = of(
    RcWearHost.Previews + listOf(
      host("Compact 204dp", small = frame(163f, 44f, 10f, 10f, 32f), large = frame(163f, 104f, 10f, 10f, 32f)),
      host("Compact", small = frame(195f, 44f, 10f, 10f, 32f), large = frame(195f, 104f, 10f, 10f, 32f)),
      host("Rectangle", small = frame(192f, 60f, 16f, 12f, 0f), large = frame(168f, 112f, 32f, 16f, 0f)),
    ),
  ) + WearFrame("tile", RcWearFrame(RcWearContainerType.LARGE, 165.6f + 2 * TILE_EDGE_DP, 114.2272f + 2 * TILE_EDGE_DP, 8f, 8f, 26f))

  /** Both containers of each of [hosts], named for the host. */
  fun of(hosts: List<RcWearHost>): List<WearFrame> = hosts.flatMap { h ->
    listOf(h.small, h.large).map { WearFrame(CatalogPreviews.frameName(h.name), it) }
  }

  private const val TILE_EDGE_DP = 8f

  private fun frame(width: Float, height: Float, horizontal: Float, vertical: Float, corner: Float) =
    RcWearFrame(RcWearContainerType.LARGE, width, height, horizontal, vertical, corner)

  private fun host(name: String, small: RcWearFrame, large: RcWearFrame) =
    RcWearHost(name, small.copy(type = RcWearContainerType.SMALL), large)
}
