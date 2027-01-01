package ee.schimke.livery.render

import okio.ByteString
import okio.ByteString.Companion.toByteString
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.ceil
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.ImageComposeScene
import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import ee.schimke.composeai.rcplayer.compose.ExperimentalRcPlayerApi
import ee.schimke.composeai.rcplayer.compose.LocalRcComponentCoordinates
import ee.schimke.composeai.rcplayer.compose.LocalRcInspection
import ee.schimke.composeai.rcplayer.compose.RcComponentCoordinatesListener
import ee.schimke.composeai.rcplayer.compose.RcComposePlayer
import ee.schimke.composeai.rcplayer.compose.RcImageLoader
import ee.schimke.composeai.rcplayer.compose.RcPlayerTheme
import ee.schimke.composeai.rcplayer.compose.RcTypefaceLoader
import ee.schimke.composeai.rcplayer.protocol.RcBitmapData
import ee.schimke.livery.client.Bindings
import ee.schimke.livery.compose.LiveryImageLoader
import ee.schimke.livery.compose.toPlayerValues
import ee.schimke.livery.protocol.NamedValue
import ee.schimke.livery.protocol.Surfaces
import ee.schimke.livery.protocol.Target
import ee.schimke.livery.render.check.PlacedText
import ee.schimke.livery.render.check.PlayedImage
import ee.schimke.livery.render.check.PlayedTemplate
import ee.schimke.livery.render.check.TemplateCheck
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Surface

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
  /**
   * Drawn as tall as its content, from [minHeightDp] up to [heightDp], as a slot in an app's list
   * lays it out (full width, its own height), rather than filling [heightDp]. See [inSlot].
   */
  val fitHeight: Boolean = false,
  val minHeightDp: Int = 0,
  /** The user's text size, as Android's `fontScale`: 1.3 is 130%. */
  val fontScale: Float = 1f,
  /** Laid out right to left, as on a device set to Arabic or Hebrew. */
  val rtl: Boolean = false,
) {
  init { require(widthDp in 1..4096 && heightDp in 1..4096 && density in 0.5f..4f && fontScale in 0.5f..3f) { "render size out of range" } }
  val widthPx: Int get() = (widthDp * density).toInt()
  val heightPx: Int get() = (heightDp * density).toInt()
  internal val layoutDirection: LayoutDirection get() = if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr

  /**
   * This spec for a template for [target], as its host lays it out. A template that grows to fit
   * is drawn as tall as its content ([fitHeight]): one whose target sets no maximum height, on a
   * surface whose host sizes it by its content (a card in an app's list, a page's header), drawn
   * at its own size rather than in a host's [frame]. At its authored height, a long example would
   * run out of room that no app takes from it, and a short one would sit in room no app gives it.
   * A widget, a snapshot or a host's container keeps the height it is drawn at.
   */
  fun inSlot(target: Target, frame: String? = null): RenderSpec =
    if (frame == null && target.size.maxHeightDp == null && target.container == null && target.surface !in FIXED_HEIGHT_SURFACES) {
      copy(heightDp = maxOf(heightDp, GROWN_HEIGHT_DP), fitHeight = true, minHeightDp = target.size.minHeightDp ?: 0)
    } else {
      this
    }

  /** As [inSlot]: checks read the picture as its host lays it out. */
  @Deprecated("A template is drawn and checked as its host lays it out", ReplaceWith("inSlot(target, frame)"))
  fun forChecks(target: Target, frame: String? = null): RenderSpec = inSlot(target, frame)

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
 *
 * Safe to call from any thread: it draws one template at a time, however many ask. Compose keeps
 * scratch state for the whole process (the layer a clip or shape is worked out in), so scenes drawn
 * at the same time would take each other's clips. For the same reason, don't draw with it while
 * the process draws Compose of its own on another thread, such as a desktop app's window.
 */
object TemplateRenderer {
  private val drawing = ReentrantLock()

  fun png(
    template: ByteString,
    bindings: Bindings,
    spec: RenderSpec,
    images: RcImageLoader = RcImageLoader.Default,
    typefaces: RcTypefaceLoader = RcTypefaceLoader.Default,
  ): ByteString = render(template, bindings, spec, images, typefaces, played = false).png

  /**
   * What [template] draws at [spec] ([PlayedTemplate]: every node, each text as laid out), for
   * [TemplateCheck]s, with no picture. Use [RenderSpec.inSlot] for the size.
   */
  fun play(
    template: ByteString,
    bindings: Bindings,
    spec: RenderSpec,
    images: RcImageLoader = RcImageLoader.Default,
    typefaces: RcTypefaceLoader = RcTypefaceLoader.Default,
  ): PlayedTemplate = scene(template, bindings, spec, images, typefaces, inspect = true) { _, _, played -> played!! }

  /**
   * A template drawn: its PNG, its height in dp (its content's, for a [RenderSpec.fitHeight] spec)
   * and, when asked for, what it drew, for [TemplateCheck]s.
   */
  class Rendered(val png: ByteString, val heightDp: Int, val played: PlayedTemplate?)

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
  ): Rendered = rendered(template, bindings, spec, images, typefaces, played, settled = true)

  /**
   * The first frame [template] draws, as [render] otherwise: what a person sees before anything has
   * run or arrived, and all a host that draws a document once ever shows. An animation is at its
   * start and an image still loading isn't there, so compare what must be there (its texts, its
   * taps) with [render]'s, not the pixels.
   */
  fun firstDraw(
    template: ByteString,
    bindings: Bindings,
    spec: RenderSpec,
    images: RcImageLoader = RcImageLoader.Default,
    typefaces: RcTypefaceLoader = RcTypefaceLoader.Default,
    played: Boolean = true,
  ): Rendered = rendered(template, bindings, spec, images, typefaces, played, settled = false)

  private fun rendered(
    template: ByteString, bindings: Bindings, spec: RenderSpec, images: RcImageLoader, typefaces: RcTypefaceLoader, played: Boolean, settled: Boolean,
  ): Rendered = scene(template, bindings, spec, images, typefaces, inspect = played, settled) { image, heightDp, p ->
    Rendered((image().encodeToData(EncodedImageFormat.PNG)?.bytes ?: error("PNG encoding failed")).toByteString(), heightDp, p)
  }

  /**
   * Where the images [bindings] hold show in [template], each as its own area after every clip
   * ([PlayedImage]): it is drawn with all of them black, then with each in turn white, and what
   * changes is that one's. One input at a time, so an avatar over a picture is still an avatar. An
   * image of the template's own (artwork it embeds, or names by `asset:`) is not one.
   */
  internal fun images(template: ByteString, bindings: Bindings, spec: RenderSpec, images: RcImageLoader, typefaces: RcTypefaceLoader): List<PlayedImage> {
    val asked = ConcurrentHashMap.newKeySet<String>()
    fun pixels(white: String?): Pair<IntArray, Int> =
      scene(template, bindings, spec, FlatImages(bindings, white, asked, images), typefaces, inspect = false) { image, _, _ ->
        val bitmap = image().toComposeImageBitmap()
        IntArray(bitmap.width * bitmap.height).also { bitmap.readPixels(it) } to bitmap.width
      }
    val (black, width) = pixels(null)
    return asked.sorted().flatMap { PlayedImage.between(black, pixels(it).first, width, spec.density) }
  }

  /** Every image the data gives in flat black, but the input [white] names; the rest from [others]. Notes in [asked] each input drawn. */
  private class FlatImages(
    private val bindings: Bindings,
    private val white: String?,
    private val asked: MutableSet<String>,
    private val others: RcImageLoader,
  ) : RcImageLoader {
    override suspend fun load(bitmap: RcBitmapData): ImageBitmap? {
      val url = if (bitmap.encoding == RcBitmapData.ENCODING_URL) bitmap.data.decodeToString() else ""
      if (!url.startsWith(LiveryImageLoader.VALUE_PREFIX)) return others.load(bitmap)
      val input = url.removePrefix(LiveryImageLoader.VALUE_PREFIX)
      if (bindings.values[input] !is NamedValue.Image) return null
      asked += input
      val flat = if (input == white) Color.White else Color.Black
      // The image's own size and transparency, where it is known: a round picture's corners show nothing.
      val source = others.load(bitmap)
        ?: return ImageBitmap(160, 160).also { Canvas(it).drawRect(0f, 0f, 160f, 160f, Paint().apply { color = flat }) }
      return ImageBitmap(source.width, source.height).also {
        Canvas(it).drawImage(source, Offset.Zero, Paint().apply { colorFilter = ColorFilter.tint(flat, BlendMode.SrcIn) })
      }
    }
  }

  /**
   * [template] played in a headless scene, two frames in, or one when not [settled]; [read] its image, its height in dp and
   * its nodes before it closes. A [RenderSpec.fitHeight] spec's picture is cut to its content's height.
   */
  @OptIn(ExperimentalRcPlayerApi::class)
  private fun <T> scene(
    template: ByteString,
    bindings: Bindings,
    spec: RenderSpec,
    images: RcImageLoader,
    typefaces: RcTypefaceLoader,
    inspect: Boolean,
    settled: Boolean = true,
    read: (image: () -> Image, heightDp: Int, played: PlayedTemplate?) -> T,
  ): T = drawing.withLock {
    val values = mutableStateMapOf<String, ee.schimke.composeai.rcplayer.runtime.RcNamedValue>().apply { putAll(bindings.toPlayerValues()) }
    var contentPx = spec.heightPx
    val size = if (spec.fitHeight) {
      // Full width and its own height, as a slot in a list lays it out: no maximum height, so a
      // template that fills what it is given takes its own size, as it does there.
      Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true).heightIn(min = spec.minHeightDp.dp).onSizeChanged { contentPx = it.height }
    } else {
      Modifier.fillMaxSize()
    }
    // Where the player puts each text's lines, which no node says.
    val placed = mutableMapOf<Int, PlacedText>()
    val listener = if (!inspect) null else object : RcComponentCoordinatesListener {
      override fun onPositioned(componentId: Int, coordinates: LayoutCoordinates) = Unit

      override fun onTextLaidOut(componentId: Int, content: LayoutCoordinates, layout: TextLayoutResult) {
        placed[componentId] = PlacedText(content, layout)
      }
    }
    val scene = ImageComposeScene(spec.widthPx, spec.heightPx, Density(spec.density, spec.fontScale)) {
      // The player tags each node with its component ([LocalRcInspection]), which draws nothing different.
      CompositionLocalProvider(LocalLayoutDirection provides spec.layoutDirection, LocalRcInspection provides inspect, LocalRcComponentCoordinates provides listener) {
        RcComposePlayer(
          bytes = template.toByteArray(),
          imageLoader = images,
          modifier = size.let { m -> spec.background?.let { m.background(Color(it.toInt())) } ?: m },
          theme = if (spec.dark) RcPlayerTheme.Dark else RcPlayerTheme.Light,
          namedValues = values,
          onEvent = {},
          typefaces = typefaces,
        )
      }
    }
    try {
      // The first frame lays out and decodes; the second draws anything that arrived in it.
      val first = scene.render(0)
      val drawn = if (settled) scene.render(FRAME_NANOS) else first
      // Whole dp, rounded up, so a picture is its size in dp at its density, as every other is.
      val heightDp = if (spec.fitHeight) ceil(contentPx.coerceIn(1, spec.heightPx) / spec.density).toInt().coerceAtMost(spec.heightDp) else spec.heightDp
      val heightPx = (heightDp * spec.density).toInt()
      val image = if (heightPx == drawn.height) drawn else crop(drawn, heightPx)
      read({ image }, heightDp, if (inspect) PlayedTemplate.of(scene.semanticsOwners, spec.widthDp, heightDp, spec.density, placed) else null)
    } finally {
      scene.close()
    }
  }

  /**
   * Renders [template] as a looping animated GIF when it animates over time (or always when
   * [force] is true). Probes a frame 500 ms after the first to avoid encoding static templates.
   */
  fun renderAnimation(
    template: ByteString,
    bindings: Bindings,
    spec: RenderSpec,
    images: RcImageLoader = RcImageLoader.Default,
    typefaces: RcTypefaceLoader = RcTypefaceLoader.Default,
    durationMs: Long = 2400L,
    fps: Int = 12,
    force: Boolean = false,
  ): ByteString? {
    fun <T> withScene(block: (ImageComposeScene, (Image) -> ByteString) -> T): T = drawing.withLock {
      val values = mutableStateMapOf<String, ee.schimke.composeai.rcplayer.runtime.RcNamedValue>().apply { putAll(bindings.toPlayerValues()) }
      var contentPx = spec.heightPx
      val size = if (spec.fitHeight) {
        Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true).heightIn(min = spec.minHeightDp.dp).onSizeChanged { contentPx = it.height }
      } else {
        Modifier.fillMaxSize()
      }
      val scene = ImageComposeScene(spec.widthPx, spec.heightPx, Density(spec.density, spec.fontScale)) {
        CompositionLocalProvider(LocalLayoutDirection provides spec.layoutDirection, LocalRcInspection provides false) {
          RcComposePlayer(
            bytes = template.toByteArray(),
            imageLoader = images,
            modifier = size.let { m -> spec.background?.let { m.background(Color(it.toInt())) } ?: m },
            theme = if (spec.dark) RcPlayerTheme.Dark else RcPlayerTheme.Light,
            namedValues = values,
            onEvent = {},
            typefaces = typefaces,
          )
        }
      }
      try {
        scene.render(0)
        fun capture(drawn: Image): ByteString {
          val heightDp = if (spec.fitHeight) ceil(contentPx.coerceIn(1, spec.heightPx) / spec.density).toInt().coerceAtMost(spec.heightDp) else spec.heightDp
          val heightPx = (heightDp * spec.density).toInt()
          val img = if (heightPx == drawn.height) drawn else crop(drawn, heightPx)
          return (img.encodeToData(EncodedImageFormat.PNG)?.bytes ?: error("PNG encoding failed")).toByteString()
        }
        block(scene, ::capture)
      } finally {
        scene.close()
      }
    }

    if (!force) {
      val animated = withScene { scene, capture ->
        val frame0 = capture(scene.render(FRAME_NANOS))
        val probe = capture(scene.render(FRAME_NANOS + PROBE_NANOS))
        probe != frame0
      }
      if (!animated) return null
    }

    val safeFps = fps.coerceIn(1, 30)
    val count = (durationMs * safeFps / 1000L).toInt().coerceIn(2, 60)
    val stepNanos = 1_000_000_000L / safeFps
    val frames = withScene { scene, capture ->
      buildList(count) {
        for (i in 0 until count) {
          add(capture(scene.render(FRAME_NANOS + i * stepNanos)))
        }
      }
    }
    return GifEncoder.encode(frames, delayCentiseconds = (100 / safeFps).coerceAtLeast(2))
  }

  /** The top [heightPx] of [image]. */
  private fun crop(image: Image, heightPx: Int): Image =
    Surface.makeRasterN32Premul(image.width, heightPx).use { surface ->
      surface.canvas.drawImage(image, 0f, 0f)
      surface.makeImageSnapshot()
    }

  private const val FRAME_NANOS = 16_000_000L
  private const val PROBE_NANOS = 500_000_000L
}
