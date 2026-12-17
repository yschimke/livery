package ee.schimke.livery.render

import okio.ByteString
import okio.ByteString.Companion.toByteString
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.ImageComposeScene
import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import ee.schimke.composeai.rcplayer.compose.LocalRcInspection
import ee.schimke.composeai.rcplayer.compose.RcComposePlayer
import ee.schimke.composeai.rcplayer.compose.RcImageLoader
import ee.schimke.composeai.rcplayer.compose.RcPlayerTheme
import ee.schimke.composeai.rcplayer.compose.RcTypefaceLoader
import ee.schimke.livery.client.Bindings
import ee.schimke.livery.compose.toPlayerValues
import ee.schimke.livery.protocol.Surfaces
import ee.schimke.livery.protocol.Target
import ee.schimke.livery.render.check.PlayedTemplate
import ee.schimke.livery.render.check.TemplateCheck
import org.jetbrains.skia.EncodedImageFormat

/** How to render: the size in dp, the screen density, and the player's theme. */
data class RenderSpec(
  val widthDp: Int,
  val heightDp: Int,
  val density: Float = 2f,
  val dark: Boolean = false,
  /**
   * ARGB drawn behind the template, or null for none (transparent). A template draws over whatever
   * its host puts behind it, so a preview of one without a background of its own needs the
   * surface it will sit on: [CatalogPreviews] passes the theme's `theme.surface`.
   */
  val background: Long? = null,
) {
  init { require(widthDp in 1..4096 && heightDp in 1..4096 && density in 0.5f..4f) { "render size out of range" } }
  val widthPx: Int get() = (widthDp * density).toInt()
  val heightPx: Int get() = (heightDp * density).toInt()

  /**
   * This spec for [TemplateCheck]s on a template for [target]: as drawn, except that a template
   * that grows to fit gets room to grow, as its slot gives it. That is one whose target sets no
   * maximum height, on a surface whose host sizes it by its content (a card in an app's list),
   * drawn at its own size rather than in a host's [frame]. Drawn at a picture's fixed height, a
   * long example's last lines would run out of room that no app takes from it. A widget, a
   * snapshot or a host's container keeps the height it is drawn at, so what it clips is checked.
   */
  fun forChecks(target: Target, frame: String? = null): RenderSpec =
    if (frame == null && target.size.maxHeightDp == null && target.container == null && target.surface !in FIXED_HEIGHT_SURFACES) {
      copy(heightDp = maxOf(heightDp, GROWN_HEIGHT_DP))
    } else {
      this
    }

  private companion object {
    const val GROWN_HEIGHT_DP = 2000
    /** Surfaces whose host, not the content, sets the height. */
    val FIXED_HEIGHT_SURFACES = setOf(Surfaces.LAUNCHER_WIDGET, Surfaces.WEAR_WIDGET, Surfaces.SNAPSHOT)
  }
}

/**
 * Renders a template with its values to a PNG, headless, as the Compose player draws it on a
 * device: the values are in place before the first frame, so the image is what a person sees.
 *
 * For an agent's `render_preview`, a CI preview step or generating a picker's previews. Images
 * come from [images] (by default none, so a template that loads a URL draws its placeholder); write
 * them in first with `livery-instantiate` for an exact widget render.
 */
object TemplateRenderer {
  fun png(
    template: ByteString,
    bindings: Bindings,
    spec: RenderSpec,
    images: RcImageLoader = RcImageLoader.Default,
    typefaces: RcTypefaceLoader = RcTypefaceLoader.Default,
  ): ByteString = render(template, bindings, spec, images, typefaces, played = false).png

  /**
   * What [template] draws at [spec] ([PlayedTemplate]: every node, each text as laid out), for
   * [TemplateCheck]s, with no picture. Use [RenderSpec.forChecks] for the size.
   */
  fun play(
    template: ByteString,
    bindings: Bindings,
    spec: RenderSpec,
    images: RcImageLoader = RcImageLoader.Default,
    typefaces: RcTypefaceLoader = RcTypefaceLoader.Default,
  ): PlayedTemplate = scene(template, bindings, spec, images, typefaces, inspect = true) { _, played -> played!! }

  /** A template drawn: its PNG and, when asked for, what it drew, for [TemplateCheck]s. */
  class Rendered(val png: ByteString, val played: PlayedTemplate?)

  /**
   * [png], and with [played] what the template drew ([PlayedTemplate]: every node, each text as
   * laid out), read from the same frame.
   */
  fun render(
    template: ByteString,
    bindings: Bindings,
    spec: RenderSpec,
    images: RcImageLoader = RcImageLoader.Default,
    typefaces: RcTypefaceLoader = RcTypefaceLoader.Default,
    played: Boolean = true,
  ): Rendered = scene(template, bindings, spec, images, typefaces, inspect = played) { image, p ->
    Rendered((image().encodeToData(EncodedImageFormat.PNG)?.bytes ?: error("PNG encoding failed")).toByteString(), p)
  }

  /** [template] played in a headless scene, two frames in; [read] its image and nodes before it closes. */
  private fun <T> scene(
    template: ByteString,
    bindings: Bindings,
    spec: RenderSpec,
    images: RcImageLoader,
    typefaces: RcTypefaceLoader,
    inspect: Boolean,
    read: (image: () -> org.jetbrains.skia.Image, played: PlayedTemplate?) -> T,
  ): T {
    val values = mutableStateMapOf<String, ee.schimke.composeai.rcplayer.runtime.RcNamedValue>().apply { putAll(bindings.toPlayerValues()) }
    val scene = ImageComposeScene(spec.widthPx, spec.heightPx, Density(spec.density)) {
      // The player tags each node with its component ([LocalRcInspection]), which draws nothing different.
      CompositionLocalProvider(LocalRcInspection provides inspect) {
        RcComposePlayer(
          bytes = template.toByteArray(),
          imageLoader = images,
          modifier = Modifier.fillMaxSize().let { m -> spec.background?.let { m.background(Color(it.toInt())) } ?: m },
          theme = if (spec.dark) RcPlayerTheme.Dark else RcPlayerTheme.Light,
          namedValues = values,
          onEvent = {},
          typefaces = typefaces,
        )
      }
    }
    try {
      // The first frame lays out and decodes; the second draws anything that arrived in it.
      scene.render(0)
      val image = scene.render(FRAME_NANOS)
      return read({ image }, if (inspect) PlayedTemplate.of(scene.semanticsOwners, spec.widthDp, spec.heightDp, spec.density) else null)
    } finally {
      scene.close()
    }
  }

  private const val FRAME_NANOS = 16_000_000L
}
