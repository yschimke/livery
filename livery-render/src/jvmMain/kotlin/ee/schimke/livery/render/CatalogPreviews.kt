package ee.schimke.livery.render

import okio.ByteString
import okio.ByteString.Companion.toByteString
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import ee.schimke.composeai.rcplayer.compose.RcFontVariations
import ee.schimke.composeai.rcplayer.compose.RcImageLoader
import ee.schimke.composeai.rcplayer.compose.RcTypefaceLoader
import ee.schimke.composeai.rcplayer.protocol.RcBitmapData
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcHeader
import ee.schimke.composeai.rcplayer.protocol.RcHeaderValue
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.composeai.rcwidget.RcWearContainer
import ee.schimke.composeai.rcwidget.RcWearContainerType
import ee.schimke.composeai.rcwidget.RcWearFrame
import ee.schimke.composeai.rcwidget.RcWearHost
import ee.schimke.livery.client.BindResult
import ee.schimke.livery.client.Bindings
import ee.schimke.livery.client.ContractBinder
import ee.schimke.livery.compose.material3.toLiveryTheme
import ee.schimke.livery.protocol.Contract
import ee.schimke.livery.protocol.Design
import ee.schimke.livery.protocol.NamedValue
import ee.schimke.livery.protocol.Surfaces
import ee.schimke.livery.protocol.Target
import ee.schimke.livery.protocol.ThemePack
import ee.schimke.livery.protocol.ThemeRoles
import ee.schimke.livery.publisher.FontFile
import ee.schimke.livery.publisher.TemplateSpec
import ee.schimke.livery.render.check.Finding
import ee.schimke.livery.render.check.PlayedContainer
import ee.schimke.livery.render.check.PlayedTemplate
import ee.schimke.livery.render.check.TemplateCheck
import ee.schimke.livery.render.check.TemplateChecks
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.system.exitProcess
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** One picture of a template: drawn with one of its contract's examples, in one [mode]. */
@Serializable
data class CatalogPreview(
  val design: String,
  val template: String,
  val surface: String,
  val example: String,
  /** `light` or `dark` (Material 3's baseline scheme in that mode), or `theme-<id>` for a theme pack. */
  val mode: String,
  /** Relative to the index: `<design>/<template>/<example>/<mode>.png`, or `<mode>/<frame>.png` in a [frame] (`<mode>/<frame>/font-130.png` at 130% text). */
  val file: String,
  val widthDp: Int,
  val heightDp: Int,
  /** The Wear widget host whose container it is drawn in ([PreviewCase.frame]); null at the document's own size. */
  val frame: String? = null,
  /** What the [TemplateCheck]s asked for found in it; empty when none were. */
  val findings: List<Finding> = emptyList(),
  /** The user's text size it is drawn at ([PreviewCase.fontScale]). */
  val fontScale: Float = 1f,
)

/**
 * A mode of the caller's own for every host-themed template, beside `light`, `dark` and the tree's
 * theme packs: a [theme] its app pushes that no pack holds (a user's dynamic colour scheme, through
 * `ColorScheme.toLiveryTheme()`), or values a demo recolours with. The page behind it is the
 * theme's `theme.surface`, else the mode's.
 */
data class PreviewMode(val name: String, val dark: Boolean, val theme: Bindings) {
  init {
    require(name !in setOf("light", "dark") && !name.startsWith("theme-")) { "'$name' is a built-in mode's name" }
  }
}

/** Something a preview couldn't be drawn for: an example that doesn't bind, a missing contract. */
@Serializable
data class PreviewProblem(val design: String, val template: String?, val example: String?, val message: String)

@Serializable
data class PreviewIndex(val previews: List<CatalogPreview>, val problems: List<PreviewProblem>)

/**
 * One cell of a catalog's preview matrix as data, for any renderer: play [document] at [widthDp] ×
 * [heightDp] on a player for [target] (its surface, profiles, container and theme), in [dark] mode,
 * with [values] bound (the example's data and the mode's `theme.*` roles, named as the contract
 * names them: a player resolves a bare name to its `USER:` value), over [background]. An image value
 * is the example's reference; a renderer that won't fetch draws a placeholder.
 */
@Serializable
data class PreviewCase(
  val design: String,
  val template: String,
  val example: String,
  val mode: String,
  val target: Target,
  /** Relative to `cases.json`: `documents/<design>/<template>.rc`, the template's own bytes. */
  val document: String,
  val widthDp: Int,
  val heightDp: Int,
  val dark: Boolean,
  /** ARGB behind the template. */
  val background: Long,
  val values: Map<String, NamedValue>,
  /**
   * The Wear widget host whose container this case is drawn in (its name as a [CatalogPreviews.segment]
   * of lower case words, `pixel`): [widthDp] × [heightDp] is that container's and [values] hold the
   * `wear.container.*` values the watch writes in. Null for a case at the document's own size.
   */
  val frame: String? = null,
  /** The user's text size, as Android's `fontScale`: 1.3 is 130%. */
  val fontScale: Float = 1f,
) {
  /** The language the example's data is in ([CatalogPreviews.localeOf]), a BCP 47 tag; null when its name says none. */
  val locale: String? get() = CatalogPreviews.localeOf(example)

  /** Whether that language is written right to left, so the case is laid out so. */
  val rtl: Boolean get() = locale?.let(CatalogPreviews::isRtl) == true
}

/** A catalog's [PreviewCase]s and what couldn't become one: `cases.json`. */
@Serializable
data class PreviewCases(val cases: List<PreviewCase>, val problems: List<PreviewProblem>)

/**
 * Every template in a catalog source tree, drawn the way it will be seen, with nothing written by
 * hand: for each design's templates, each of its contract's examples, in each mode its target
 * allows, at the size it was made for, over the surface it sits on. What the tree already says
 * decides all of it ([cases]):
 *
 * - **Data**: the contract's `examples`, each bound through [ContractBinder], the device's gate. An
 *   example that doesn't bind is a [PreviewProblem], not a picture.
 * - **Modes**: a `host`-themed template in `light` and `dark`, each with Material 3's baseline
 *   scheme bound to the `theme.*` roles (as an app pushes its own), and under each of the tree's
 *   theme packs (each JSON file in `themes/`, as `theme-<id>`); a `baked:<mode>` template once, in
 *   that mode, with nothing bound.
 * - **Size**: the document's own (the size it was captured at), kept inside its target's range;
 *   a document without one gets its surface's usual size.
 * - **Wear widgets** also in each host's container of the template's kind (`wearHosts`, a [frame]):
 *   its size, with the `wear.container.*` padding and corner radius the watch writes in, so a
 *   design is seen on every watch it will play on.
 * - **Background**: the scheme's surface, or the theme pack's `theme.surface`, else the mode's
 *   (black on a watch): a template without a background of its own draws over its host's, never
 *   over nothing.
 * - **Fonts** from `fonts/fonts.json`; **images** as one placeholder, so previews never touch the
 *   network.
 *
 * [render] writes the matrix as data (`cases.json` and the documents it names, for a renderer on
 * the platform's own players) and, unless told not to, draws each case with Compose Multiplatform's
 * player on Skia ([TemplateRenderer]): `<design>/<template>/<example>/<mode>.png`, `previews.json`
 * ([PreviewIndex]) and an `index.html` that shows them all.
 */
object CatalogPreviews {
  private val json = Json { ignoreUnknownKeys = true }
  private val pretty = Json { prettyPrint = true; encodeDefaults = true }

  /** The source tree's preview matrix, and what couldn't become a case. Reads only; draws nothing. */
  fun cases(source: File, wearHosts: List<RcWearHost> = RcWearHost.All, modes: List<PreviewMode> = emptyList()): PreviewCases =
    cases(source, WearFrames.of(wearHosts), modes)

  /** As above, with a Wear widget in each of [frames] of its kind, at each of [fontScales]. */
  fun cases(source: File, frames: List<WearFrame>, modes: List<PreviewMode> = emptyList(), fontScales: List<Float> = listOf(1f)): PreviewCases {
    require(source.resolve("designs").isDirectory) { "$source has no designs/: not a catalog source tree" }
    val contracts = source.resolve("contracts").jsonFiles().map { json.decodeFromString(Contract.serializer(), it.readText()) }
    val packs = source.resolve("themes").jsonFiles().map { json.decodeFromString(ThemePack.serializer(), it.readText()) }
    val cases = mutableListOf<PreviewCase>()
    val problems = mutableListOf<PreviewProblem>()
    source.resolve("designs").listFiles().orEmpty().filter { it.resolve("design.json").isFile }.sortedBy { it.name }.forEach { dir ->
      val design = json.decodeFromString(Design.serializer(), dir.resolve("design.json").readText())
      val contract = contracts.filter { it.ref == design.contract }.maxByOrNull { it.minor }
      if (contract == null) {
        problems += PreviewProblem(design.id, null, null, "no contract ${design.contract} in contracts/")
        return@forEach
      }
      val examples = contract.examples.ifEmpty { mapOf("empty" to JsonObject(emptyMap())) }
      dir.listFiles().orEmpty().filter { it.name.endsWith(".rc") }.sortedBy { it.name }.forEach templates@{ rc ->
        val name = rc.name.removeSuffix(".rc")
        val sidecar = dir.resolve("$name.json").takeIf { it.isFile } ?: run {
          // As `livery build` refuses it: a document with no sidecar has no target to draw it for.
          problems += PreviewProblem(design.id, name, null, "no sidecar $name.json beside $name.rc")
          return@templates
        }
        val target = json.decodeFromString(TemplateSpec.serializer(), sidecar.readText()).target
        val header = runCatching { RcDocumentCodec.decode(rc.readBytes(), RcWireLimits()).header }.getOrElse {
          problems += PreviewProblem(design.id, name, null, "not a Remote Compose document this player can read: ${it.message}")
          return@templates
        }
        val (width, height) = size(authoredDp(header.width, header.height, header.density, header.modern), target)
        val document = "documents/${segment(design.id)}/${segment(name)}.rc"
        val made = templateCases(design.id, name, target, document, width to height, contract, examples, frames, fontScales, packs, modes)
        cases += made.cases
        problems += made.problems
      }
    }
    return PreviewCases(cases, problems)
  }

  /**
   * One template's part of the matrix: each of [examples] in each mode [target] allows, at [size]
   * and in each of [frames] of its kind, there at each of [fontScales]. The one place a template's
   * cases are made, for these previews and for `livery review`, so both draw what a person sees.
   */
  fun templateCases(
    design: String,
    template: String,
    target: Target,
    document: String,
    size: Pair<Int, Int>,
    contract: Contract,
    examples: Map<String, JsonObject>,
    frames: List<WearFrame>,
    fontScales: List<Float> = listOf(1f),
    packs: List<ThemePack> = emptyList(),
    modes: List<PreviewMode> = emptyList(),
  ): PreviewCases {
    val cases = mutableListOf<PreviewCase>()
    val problems = mutableListOf<PreviewProblem>()
    examples.forEach { (example, data) ->
      val bindings = when (val r = ContractBinder.bind(contract, data)) {
        is BindResult.Ok -> r.bindings
        is BindResult.Invalid -> {
          problems += PreviewProblem(design, template, example, r.problems.joinToString { "${it.name}: ${it.message}" })
          return@forEach
        }
      }
      modes(target, packs, modes).forEach { mode ->
        val own = PreviewCase(
          design, template, example, mode.name, target, document, size.first, size.second, mode.dark,
          mode.background(target), (bindings + mode.theme).values,
        )
        cases += own
        framesFor(target, frames).forEach { (name, container) ->
          fontScales.forEach { scale ->
            cases += own.copy(
              widthDp = container.widthDp.toInt(), heightDp = container.heightDp.toInt(),
              values = (bindings + mode.theme + container.bindings()).values, frame = name, fontScale = scale,
            )
          }
        }
      }
    }
    return PreviewCases(cases, problems)
  }

  /**
   * [case] drawn as its host lays it out (`RenderSpec.inSlot`), and what [checks] find in it.
   * [document] is the template's own bytes: a Wear widget's header is written for the canvas first,
   * as Glance Wear writes it, since a design may lay itself out by the window its header states.
   */
  fun draw(
    case: PreviewCase,
    document: ByteString,
    density: Float = 2f,
    images: RcImageLoader = PlaceholderImages,
    typefaces: RcTypefaceLoader = RcTypefaceLoader.Default,
    checks: List<TemplateCheck> = emptyList(),
  ): Drawn {
    val spec = spec(case, density)
    val rc = onCanvas(document, case.target, spec)
    val bindings = Bindings(case.values)
    val r = TemplateRenderer.render(rc, bindings, spec, images, typefaces, played = checks.isNotEmpty())
    return Drawn(r.png, r.heightDp, r.played?.let { run(checks, it, case, rc, spec, images, typefaces) }.orEmpty())
  }

  /** What [checks] find in [case], as [draw], with no picture. */
  fun check(
    case: PreviewCase,
    document: ByteString,
    checks: List<TemplateCheck>,
    density: Float = 2f,
    images: RcImageLoader = PlaceholderImages,
    typefaces: RcTypefaceLoader = RcTypefaceLoader.Default,
  ): List<Finding> {
    val spec = spec(case, density)
    val rc = onCanvas(document, case.target, spec)
    return run(checks, TemplateRenderer.play(rc, Bindings(case.values), spec, images, typefaces), case, rc, spec, images, typefaces)
  }

  /** A case's picture, its height in dp and what was found in it. */
  class Drawn(val png: ByteString, val heightDp: Int, val findings: List<Finding>)

  private fun spec(c: PreviewCase, density: Float) =
    RenderSpec(c.widthDp, c.heightDp, density, c.dark, background = c.background, fontScale = c.fontScale, rtl = c.rtl).inSlot(c.target, c.frame)

  private fun run(
    checks: List<TemplateCheck>, played: PlayedTemplate, c: PreviewCase, rc: ByteString, spec: RenderSpec, images: RcImageLoader, typefaces: RcTypefaceLoader,
  ): List<Finding> {
    val radius = (c.values[RcWearContainer.CORNER_RADIUS] as? NamedValue.F)?.value?.takeIf { c.frame != null }
    val shows = if (radius != null && radius > 0f && checks.any { it.readsImages } && c.values.values.any { it is NamedValue.Image }) {
      TemplateRenderer.images(rc, Bindings(c.values), spec, images, typefaces)
    } else {
      emptyList()
    }
    return TemplateChecks.run(checks, played.copy(container = radius?.let(::PlayedContainer), images = shows))
  }

  /** [document] with its header's size [spec]'s canvas in pixels, for a Wear widget; any other as it is. */
  fun onCanvas(document: ByteString, target: Target, spec: RenderSpec): ByteString {
    if (target.surface != Surfaces.WEAR_WIDGET) return document
    val doc = RcDocumentCodec.decode(document.toByteArray(), RcWireLimits())
    val header = doc.header.copy(properties = doc.header.properties.map { p ->
      when (p.key) {
        RcHeader.DOC_WIDTH -> p.copy(value = RcHeaderValue.IntValue(spec.widthPx))
        RcHeader.DOC_HEIGHT -> p.copy(value = RcHeaderValue.IntValue(spec.heightPx))
        else -> p
      }
    })
    return RcDocumentCodec.encode(doc.copy(header = header)).toByteString()
  }

  /**
   * Writes [source]'s matrix into [out] as `cases.json` with the documents it names and, when
   * [draw], draws every case ([PreviewIndex]). Problems from both are in what it returns.
   */
  fun render(
    source: File,
    out: File,
    density: Float = 2f,
    draw: Boolean = true,
    wearHosts: List<RcWearHost> = RcWearHost.All,
    modes: List<PreviewMode> = emptyList(),
    /** Optional [TemplateCheck]s, run on each drawn preview: its [CatalogPreview.findings]. */
    checks: List<TemplateCheck> = emptyList(),
  ): PreviewIndex = render(source, out, WearFrames.of(wearHosts), density, draw, modes, checks)

  /** As above, with a Wear widget in each of [frames] of its kind, at each of [fontScales]. */
  fun render(
    source: File,
    out: File,
    frames: List<WearFrame>,
    density: Float = 2f,
    draw: Boolean = true,
    modes: List<PreviewMode> = emptyList(),
    checks: List<TemplateCheck> = emptyList(),
    fontScales: List<Float> = listOf(1f),
  ): PreviewIndex {
    val matrix = cases(source, frames, modes, fontScales)
    out.deleteRecursively()
    out.mkdirs()
    // The documents each case names, copied once: the export is whole without the source tree.
    matrix.cases.distinctBy { it.document }.forEach { c ->
      source.resolve("designs/${c.design}/${c.template}.rc").copyTo(out.resolve(c.document).apply { parentFile.mkdirs() })
    }
    out.resolve("cases.json").writeText(pretty.encodeToString(PreviewCases.serializer(), matrix))
    // The same matrix in compose-preview's shared shape, for its render-cases.
    out.resolve(REMOTE_DOCUMENT_CASES).writeText(pretty.encodeToString(JsonObject.serializer(), remoteDocumentCases(matrix.cases)))
    // The tree's own faces, for a renderer that draws the cases elsewhere.
    source.resolve("fonts").takeIf { it.isDirectory }?.copyRecursively(out.resolve("fonts"))
    val problems = matrix.problems.toMutableList()
    val previews = mutableListOf<CatalogPreview>()
    if (draw) {
      val typefaces = fonts(source.resolve("fonts"))
      matrix.cases.forEach { c ->
        // A directory per dimension: names may hold hyphens, and a pack is never named like a built-in mode.
        val file = id(c) + ".png"
        runCatching { draw(c, out.resolve(c.document).readBytes().toByteString(), density, PlaceholderImages, typefaces, checks) }
          .onSuccess { r ->
            out.resolve(file).apply { parentFile.mkdirs() }.writeBytes(r.png.toByteArray())
            previews += CatalogPreview(c.design, c.template, c.target.surface, c.example, c.mode, file, c.widthDp, r.heightDp, c.frame, r.findings, c.fontScale)
          }
          .onFailure { problems += PreviewProblem(c.design, c.template, c.example, "${listOfNotNull(c.mode, c.frame, fontLabel(c.fontScale)).joinToString(" ")}: ${it.message}") }
      }
    }
    return PreviewIndex(previews, problems).also { index ->
      if (draw) {
        out.resolve("previews.json").writeText(pretty.encodeToString(PreviewIndex.serializer(), index))
        out.resolve("index.html").writeText(html(index))
      }
    }
  }

  /** The cases in compose-preview's shape, beside `cases.json`. */
  const val REMOTE_DOCUMENT_CASES: String = "remote-document-cases.json"

  /**
   * [cases] as compose-preview's `RemoteDocumentCasesV1` (`compose-preview/remote-document-cases/v1`,
   * in compose-preview-contracts), so its `render-cases` plays them on the platform's own players
   * (the AndroidX player, a launcher widget's, a watch's) without knowing Livery: each case's
   * [id], its document, size, mode and background, the target as a player profile, and its values in
   * the daemon's `kind` form. An image has no daemon type, so it is left at the document's default,
   * and a case at another font scale is left out: the shape has no field to say so.
   */
  fun remoteDocumentCases(cases: List<PreviewCase>): JsonObject = buildJsonObject {
    put("schema", "compose-preview/remote-document-cases/v1")
    putJsonArray("cases") {
      cases.filter { it.fontScale == 1f }.forEach { c ->
        addJsonObject {
          put("id", id(c))
          put("document", c.document)
          put("widthDp", c.widthDp)
          put("heightDp", c.heightDp)
          put("dark", c.dark)
          profile(c.target)?.let { put("profile", it) }
          put("background", argb(c.background))
          putJsonObject("namedValues") {
            c.values.forEach { (name, v) -> remoteValue(v)?.let { put(name, it) } }
          }
        }
      }
    }
  }

  /**
   * A case's id: its design, template, example, mode, any [PreviewCase.frame] and any font scale but
   * 1 (`font-130`), each a [segment] (as its PNG's path).
   */
  fun id(c: PreviewCase): String = listOfNotNull(c.design, c.template, c.example, c.mode, c.frame, fontLabel(c.fontScale)).joinToString("/") { segment(it) }

  /**
   * The language an example's data is in, from its name: `long@ar` is the `long` example in Arabic,
   * as a BCP 47 tag after the last `@`. Null for a name with none, whose data is in no language
   * a preview should know of.
   */
  fun localeOf(example: String): String? =
    example.substringAfterLast('@', "").takeIf { tag -> tag.isNotEmpty() && runCatching { Locale.Builder().setLanguageTag(tag).build() }.getOrNull()?.language.orEmpty().isNotEmpty() }

  /** Whether [locale] is written right to left: by its script when it names one, else by its language. */
  fun isRtl(locale: String): Boolean = Locale.forLanguageTag(locale).let { l ->
    if (l.script.isNotEmpty()) l.script in RTL_SCRIPTS else l.language in RTL_LANGUAGES
  }

  private val RTL_SCRIPTS = setOf("Arab", "Aran", "Hebr", "Thaa", "Syrc", "Nkoo", "Adlm", "Rohg")

  /** Java writes Hebrew and Yiddish as `iw` and `ji` in its older versions. */
  private val RTL_LANGUAGES = setOf("ar", "fa", "he", "iw", "ur", "yi", "ji", "ps", "sd", "ug", "ckb", "dv", "syr", "nqo")

  /** `font-130` for a [scale] of 1.3; null at the text size a design is made for. */
  fun fontLabel(scale: Float): String? = if (scale == 1f) null else "font-${(scale * 100).roundToInt()}"

  /** The [frames] of [target]'s kind (`wear:small` or `wear:large`): none for any other target. */
  internal fun framesFor(target: Target, frames: List<WearFrame>): List<WearFrame> {
    if (target.surface != Surfaces.WEAR_WIDGET) return emptyList()
    val type = when (target.container) {
      "wear:small" -> RcWearContainerType.SMALL
      "wear:large" -> RcWearContainerType.LARGE
      else -> return emptyList()
    }
    return frames.filter { it.frame.type == type }
  }

  /** A host's name as a frame's: lower case words joined by `-` (`Pixel 204dp` is `pixel-204dp`). */
  internal fun frameName(host: String): String = host.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }.joinToString("-")

  /** The values a watch writes into a template for [this] container ([RcWearContainer]'s, without its colour). */
  private fun RcWearFrame.bindings(): Bindings = Bindings(mapOf(
    RcWearContainer.HORIZONTAL_PADDING to NamedValue.F(horizontalPaddingDp),
    RcWearContainer.VERTICAL_PADDING to NamedValue.F(verticalPaddingDp),
    RcWearContainer.CORNER_RADIUS to NamedValue.F(cornerRadiusDp),
  ))


  /** The platform player a target plays on, as compose-preview names it, or null for its default. */
  internal fun profile(target: Target): String? = when {
    "glance-wear" in target.profiles -> "wearWidgets"
    "widgets" in target.profiles -> if (target.rcApiLevel <= 6) "widgetsV6" else "widgetsV7"
    "androidx" in target.profiles -> when (target.rcApiLevel) {
      7 -> "androidx7"
      8 -> "androidx8"
      9 -> "androidx9"
      else -> "androidx"
    }
    else -> null
  }

  /** A value in the daemon's `RemoteNamedValue` form, or null when it has no daemon type (an image). */
  internal fun remoteValue(v: NamedValue): JsonObject? = when (v) {
    is NamedValue.Str -> buildJsonObject { put("kind", "string"); put("value", v.value) }
    is NamedValue.I -> buildJsonObject { put("kind", "int"); put("value", v.value) }
    is NamedValue.L -> v.value.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.let { buildJsonObject { put("kind", "int"); put("value", it.toInt()) } }
    is NamedValue.F -> buildJsonObject { put("kind", "float"); put("value", v.value) }
    is NamedValue.B -> buildJsonObject { put("kind", "bool"); put("value", v.value) }
    is NamedValue.Color -> buildJsonObject { put("kind", "color"); put("argb", argb(v.argb)) }
    is NamedValue.Image -> null
  }

  private fun argb(value: Long): String = "#%08X".format(value and 0xFFFFFFFFL)

  /** One way a template is themed in a preview. */
  private class Mode(val name: String, val dark: Boolean, val theme: Bindings, private val surface: Long? = null) {
    fun background(target: Target): Long =
      surface ?: (theme.values[ThemeRoles.SURFACE] as? NamedValue.Color)?.argb
        ?: when {
          !dark -> 0xFFFFFFFF
          target.surface == Surfaces.WEAR_WIDGET || target.surface == Surfaces.WEAR_APP -> 0xFF000000
          else -> 0xFF121212
        }
  }

  private fun modes(target: Target, packs: List<ThemePack>, extra: List<PreviewMode>): List<Mode> = when (target.theme) {
    Target.baked(dark = true) -> listOf(Mode("dark", true, Bindings.EMPTY))
    Target.baked(dark = false) -> listOf(Mode("light", false, Bindings.EMPTY))
    else -> listOf(baseline(dark = false), baseline(dark = true)) +
      packs.map { Mode("theme-${it.id}", it.mode == "dark", Bindings(it.values)) } +
      extra.map { Mode(it.name, it.dark, it.theme) }
  }

  /**
   * Material 3's baseline scheme in one mode, bound to the `theme.*` roles as an app pushes its own
   * ([toLiveryTheme]): without it a template's role colours keep their captured defaults, and
   * `dark` would draw a light card on a dark page. The page is the scheme's surface.
   */
  private fun baseline(dark: Boolean): Mode {
    val scheme = if (dark) darkColorScheme() else lightColorScheme()
    return Mode(if (dark) "dark" else "light", dark, scheme.toLiveryTheme(), scheme.surface.toArgb().toLong() and 0xFFFFFFFFL)
  }

  /**
   * [name] as one path segment: anything but `A–Z a–z 0–9 . _ -` percent-encoded (UTF-8), and `.`
   * or `..` encoded too. An example's label is any string; this keeps `case#1` a file of its own
   * and `../x` inside the output, and no two names share a segment.
   */
  internal fun segment(name: String): String {
    val safe = name.encodeToByteArray().joinToString("") { b ->
      val c = (b.toInt() and 0xFF).toChar()
      if (c.isLetterOrDigit() && c.code < 0x80 || c == '_' || c == '-' || c == '.') c.toString() else "%" + "%02X".format(b.toInt() and 0xFF)
    }
    return if (safe == "." || safe == "..") safe.replace(".", "%2E") else safe
  }

  /** A [segment]-built path as a URL relative to the index: its `%` escaped once more. */
  internal fun url(file: String): String = file.replace("%", "%25")

  /**
   * The size a document was authored at, in dp: its header's pixels over the density it was
   * generated at (as `TemplateInstantiator.authoredHeightDp`), or 0 × 0 when the header doesn't say.
   */
  internal fun authoredDp(widthPx: Int, heightPx: Int, density: Float, modern: Boolean): Pair<Int, Int> {
    if (!modern || widthPx <= 0 || heightPx <= 0) return 0 to 0
    val d = density.takeIf { it > 0f } ?: 1f
    return (widthPx / d).toInt() to (heightPx / d).toInt()
  }

  /**
   * Where [rc] is drawn for [target], in dp: the size it was authored at, inside its target's range,
   * else its surface's usual size, as the catalog previews draw it (and `livery review`). Null when
   * the bytes aren't a document this player reads, or its target's range is one no preview can draw
   * (a minimum above the largest size): the caller reports that rather than stopping.
   */
  fun drawSize(rc: ByteArray, target: Target): Pair<Int, Int>? = runCatching {
    val header = RcDocumentCodec.decode(rc, RcWireLimits()).header
    size(authoredDp(header.width, header.height, header.density, header.modern), target)
  }.getOrNull()

  /** The document's own size ([own], in dp), inside its target's range; else its surface's usual size. */
  internal fun size(own: Pair<Int, Int>, target: Target): Pair<Int, Int> {
    val (w, h) = own.takeIf { it.first > 0 && it.second > 0 } ?: when (target.surface) {
      Surfaces.WEAR_WIDGET -> if (target.container == "wear:small") 192 to 96 else 192 to 192
      Surfaces.LAUNCHER_WIDGET -> 200 to 200
      else -> 360 to 200
    }
    val r = target.size
    return w.coerceIn(r.minWidthDp ?: 1, r.maxWidthDp ?: 4096) to h.coerceIn(r.minHeightDp ?: 1, r.maxHeightDp ?: 4096)
  }

  /** The tree's `fonts/fonts.json` faces, by family (case-insensitively, as the player asks), then the defaults. */
  private fun fonts(dir: File): RcTypefaceLoader {
    val files = dir.resolve("fonts.json").takeIf { it.isFile }
      ?.let { json.decodeFromString(ListSerializer(FontFile.serializer()), it.readText()) }.orEmpty()
    val families = files.groupBy { it.family }.mapValues { (_, faces) ->
      FontFamily(faces.map { Font(dir.resolve(it.file), FontWeight(it.weight), if (it.italic) FontStyle.Italic else FontStyle.Normal) })
    }
    return object : RcTypefaceLoader {
      override val families: Set<String> get() = families.keys + RcTypefaceLoader.Default.families
      override fun typeface(family: String, variations: RcFontVariations?): FontFamily? =
        families.entries.firstOrNull { it.key.equals(family, ignoreCase = true) }?.value
          ?: RcTypefaceLoader.Default.typeface(family, variations)
    }
  }

  /** Every image is the same neutral placeholder: a preview never touches the network. */
  object PlaceholderImages : RcImageLoader {
    private val placeholder by lazy {
      ImageBitmap(160, 160).also { bitmap ->
        Canvas(bitmap).apply {
          drawRect(0f, 0f, 160f, 160f, Paint().apply { color = Color(0xFF5B6B7F) })
          drawCircle(Offset(80f, 62f), 30f, Paint().apply { color = Color(0xFFE8EDF3) })
          drawCircle(Offset(80f, 160f), 58f, Paint().apply { color = Color(0xFFE8EDF3) })
        }
      }
    }

    override suspend fun load(data: RcBitmapData): ImageBitmap = placeholder
  }

  private fun html(index: PreviewIndex): String = buildString {
    fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    append("<!doctype html><meta charset=utf-8><meta name=viewport content=\"width=device-width\"><title>Catalog previews</title>")
    append("<style>body{font:14px system-ui,sans-serif;margin:16px;background:#eee}h2{margin:24px 0 8px}h3{margin:12px 0 4px;font-size:13px;color:#555}")
    append(".row{display:flex;flex-wrap:wrap;gap:12px}figure{margin:0}figcaption{font-size:11px;color:#666}img{display:block;max-width:100%;border:1px solid #ccc}.error{color:#b00020}.warning{color:#8a5a00}</style>")
    append("<h1>Catalog previews</h1>")
    if (index.problems.isNotEmpty()) {
      append("<h2>Problems</h2><ul>")
      index.problems.forEach { append("<li>${esc(listOfNotNull(it.design, it.template, it.example).joinToString("/"))}: ${esc(it.message)}</li>") }
      append("</ul>")
    }
    index.previews.groupBy { it.design }.forEach { (design, byDesign) ->
      append("<h2>${esc(design)}</h2>")
      byDesign.groupBy { it.template }.forEach { (template, byTemplate) ->
        append("<h3>${esc(template)} · ${esc(byTemplate.first().surface)} · ${byTemplate.first().widthDp}×${byTemplate.first().heightDp} dp</h3><div class=row>")
        byTemplate.forEach {
          append("<figure><img src=\"${esc(url(it.file))}\" width=${it.widthDp} alt=\"${esc(listOfNotNull(design, template, it.example, it.mode, it.frame, fontLabel(it.fontScale)).joinToString(" "))}\">")
          append("<figcaption>${esc(listOfNotNull(it.example, it.mode, it.frame, fontLabel(it.fontScale)).joinToString(" · "))}")
          it.findings.forEach { f -> append("<br><span class=${f.severity.name.lowercase()}>${esc(f.check)}: ${esc(f.message)}</span>") }
          append("</figcaption></figure>")
        }
        append("</div>")
      }
    }
  }

  private fun File.jsonFiles(): List<File> = listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".json") }.sortedBy { it.name }
}

/**
 * `<source> <out> [--no-draw]`: writes [source]'s preview matrix into [out] (`cases.json`) and
 * draws it ([CatalogPreviews.render]); `--no-draw` only exports the matrix. Exits 1 when any case
 * couldn't be made or drawn. With `--check`, Wear widgets are drawn in every [WearFrames.Review]
 * container and at each of [WearFrames.FontScales]. `renderLiveryPreviews` runs this in its own JVM.
 */
fun main(args: Array<String>) {
  val draw = "--no-draw" !in args
  val check = args.indexOf("--check").takeIf { it >= 0 }?.let { args.getOrNull(it + 1) ?: "" }
  val paths = args.filterIndexed { i, a -> a != "--no-draw" && a != "--check" && args.getOrNull(i - 1) != "--check" }
  require(paths.size == 2) { "usage: <catalog source tree> <out> [--no-draw] [--check <ids|all>]; checks: ${TemplateChecks.all.joinToString { it.id }}" }
  val checks = TemplateChecks.named(check.orEmpty())
  val out = File(paths[1])
  // Checked, a Wear widget is drawn in every container a watch may give it, not only the usual two.
  val index = if (checks.isEmpty()) CatalogPreviews.render(File(paths[0]), out, draw = draw)
  else CatalogPreviews.render(File(paths[0]), out, WearFrames.Review, draw = draw, checks = checks, fontScales = WearFrames.FontScales)
  val cases = out.resolve("cases.json").absolutePath
  if (draw) println("previews: ${index.previews.size} in ${out.resolve("index.html").absolutePath}; cases: $cases")
  else println("cases: $cases")
  index.previews.forEach { p -> p.findings.forEach { println("${p.file.removeSuffix(".png")}: ${it.severity.name.lowercase()} ${it.check}: ${it.message}") } }
  index.problems.forEach { System.err.println("${listOfNotNull(it.design, it.template, it.example).joinToString("/")}: ${it.message}") }
  if (index.problems.isNotEmpty()) exitProcess(1)
}
