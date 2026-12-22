package ee.schimke.livery.review

import okio.ByteString.Companion.encodeUtf8
import okio.ByteString
import ee.schimke.composeai.rcplayer.compose.RcImageLoader
import ee.schimke.composeai.rcplayer.compose.RcTypefaceLoader
import ee.schimke.livery.client.BindResult
import ee.schimke.livery.client.Bindings
import ee.schimke.livery.client.ContractBinder
import ee.schimke.livery.instantiate.TemplateInspector
import ee.schimke.livery.protocol.Contract
import ee.schimke.livery.protocol.Surfaces
import ee.schimke.livery.protocol.Target
import ee.schimke.livery.protocol.TemplateEntry
import kotlinx.serialization.json.JsonObject
import ee.schimke.livery.publisher.CatalogBuilder
import ee.schimke.livery.publisher.CompatibilityCheck
import ee.schimke.livery.publisher.CompatibilityCheck.DesignPreview
import ee.schimke.livery.render.CatalogPreviews
import ee.schimke.livery.render.PreviewCase
import ee.schimke.livery.render.RenderSpec
import ee.schimke.livery.render.TemplateRenderer
import ee.schimke.livery.render.WearFrames
import ee.schimke.livery.render.check.Finding
import ee.schimke.livery.render.check.TemplateCheck
import ee.schimke.livery.render.check.TemplateChecks
import java.io.File

/**
 * The review's pictures: every design a change adds, changes or removes, drawn with each of its
 * contract's examples before and after, as PNGs in [out]. The data is the contract's own examples,
 * so the same picture means the same pixels: an unchanged render is said so, and a change in a
 * template's bytes that draws the same (an optimisation) reads as one.
 *
 * One template per design: the one covering [size] when given (both before and after), else the
 * one with the largest smallest size, drawn at the size it was authored at inside its target's range
 * (as the catalog previews draw it): a document whose target only sets a width is drawn as tall as
 * it was made, not cut at a default height.
 *
 * With [checks], every template a changed design has for a Wear widget is also played, with the
 * same examples, in each container a watch may give it and at each text size
 * ([CatalogPreviews.templateCases] over [WearFrames.Review]), before and after: not drawn in the
 * report, only checked.
 */
class ReviewPreviews(
  private val out: File,
  /** Prefix for the image paths in the report: a URL the PNGs will be served at, or relative. */
  private val imageBase: String = "",
  private val size: Pair<Int, Int>? = null,
  private val density: Float = 2f,
  private val maxExamples: Int = 4,
  private val maxKept: Int = 4,
  /** Optional [TemplateCheck]s, run on each drawn example: [findings]. */
  private val checks: List<TemplateCheck> = emptyList(),
  /** Whether to capture one animated GIF preview per changed design (first example). */
  private val animate: AnimateMode = AnimateMode.Off,
  private val animateDurationMs: Long = 2400L,
  private val animateFps: Int = 12,
  private val render: (ByteString, Bindings, RenderSpec, RcImageLoader, RcTypefaceLoader, Boolean) -> TemplateRenderer.Rendered =
    { rc, b, spec, images, fonts, played -> TemplateRenderer.render(rc, b, spec, images, fonts, played) },
  private val renderAnimation: (ByteString, Bindings, RenderSpec, RcImageLoader, RcTypefaceLoader, Long, Int, Boolean) -> ByteString? =
    { rc, b, spec, images, fonts, dur, fps, force -> TemplateRenderer.renderAnimation(rc, b, spec, images, fonts, dur, fps, force) },
) {
  enum class AnimateMode { Off, Auto, Always }

  /**
   * What [checks] found in each changed design's examples after the change, in the last [render]:
   * each said once per design, example, container and message, marked when the design drew it there
   * before too.
   */
  val findings: List<ReviewFinding> get() = found.toList()
  private val found = mutableListOf<ReviewFinding>()

  /** The Wear widget cases [checks] couldn't look at in the last [render], on either side. */
  val unchecked: List<UncheckedCase> get() = missed.toList()
  private val missed = mutableListOf<UncheckedCase>()

  fun render(c: CompatibilityCheck.Comparison): List<DesignPreview> {
    out.mkdirs()
    found.clear()
    missed.clear()
    val touched = c.report.templates.filter { it.status != "unchanged" }.map { it.design }.distinct()
    return (touched + drawnDifferently(c.before, c.after).filter { it !in touched }).map { design ->
      preview(design, c.before, c.after, c.kept, c.report.availability[design])
    }
  }

  /**
   * Designs whose documents are the same but would draw differently: a contract (its defaults and
   * examples), a template's images or fonts, or the examples the design names changed. The report
   * counts their templates unchanged.
   */
  private fun drawnDifferently(before: CatalogBuilder.Output?, after: CatalogBuilder.Output?): List<String> {
    if (before == null || after == null) return emptyList()
    val was = before.manifest.templates.associateBy { it.designId to it.target }
    val examplesWere = before.manifest.designs.associate { it.id to it.examples }
    return after.manifest.templates.filter { t ->
      val old = was[t.designId to t.target] ?: return@filter false
      contract(after, t) != contract(before, old) || !sameResources(t to after, old to before) ||
        after.manifest.designs.firstOrNull { it.id == t.designId }?.examples.orEmpty() != examplesWere[t.designId].orEmpty()
    }.map { it.designId }.distinct().sorted()
  }

  private fun preview(
    design: String,
    before: CatalogBuilder.Output?,
    after: CatalogBuilder.Output?,
    kept: Map<String, Map<String, kotlinx.serialization.json.JsonObject>>,
    availability: CompatibilityCheck.DesignAvailability?,
  ): DesignPreview {
    val now = after?.let { documents(it, design) }.orEmpty()
    var was = before?.let { documents(it, design) }.orEmpty()
    var baseDesign: String? = null
    // For a newly added variant (e.g. a seasonal or forked design), draw its base design from
    // `before` so the reviewer still gets a side-by-side visual diff.
    if (was.isEmpty() && after != null && before != null) {
      val baseId = after.manifest.design(design)?.let { CompatibilityCheck.baseDesignOf(it, after.manifest, before.manifest) }
      if (baseId != null) {
        val baseDocs = documents(before, baseId)
        if (baseDocs.isNotEmpty()) {
          was = baseDocs
          baseDesign = baseId
        }
      }
    }
    if (checks.isNotEmpty()) checkInContainers(design, now.map { it to after!! }, was.map { it to before!! }, kept)
    // A size only the old tree covers (a variant this change removes) still draws its before.
    val chosen = pick(now) ?: pick(was) ?: return DesignPreview(design, "", 0, 0, emptyList(),
      if (size != null) "no template covers ${size.first}×${size.second} dp" else "no template is a Remote Compose document",
      baseDesign = baseDesign, availability = availability)
    // As authored, inside its target's range; for a document that can't say, at its smallest size,
    // or, with no minimum, the default within its maximum.
    val r = chosen.target.size
    val authored = (if (chosen in now) after else before)?.files?.get("blobs/${chosen.sha256}.rc")
      ?.let { CatalogPreviews.drawSize(it.toByteArray(), chosen.target) }
    val (w, h) = size ?: authored ?: ((r.minWidthDp?.takeIf { it > 0 } ?: minOf(DEFAULT_W, r.maxWidthDp ?: DEFAULT_W)) to
      (r.minHeightDp?.takeIf { it > 0 } ?: minOf(DEFAULT_H, r.maxHeightDp ?: DEFAULT_H)))
    fun same(list: List<TemplateEntry>) = list.firstOrNull { it.target == chosen.target } ?: list.firstOrNull { it.target.size.covers(w, h) && it.target.surface == chosen.target.surface }
    val a = same(now)?.let { it to after!! }
    val b = same(was)?.let { it to before!! }
    val contract = (a ?: b)!!.let { (t, output) -> contract(output, t) }
      ?: return DesignPreview(design, describe(chosen), w, h, emptyList(), "no contract ${chosen.contract}", baseDesign = baseDesign, availability = availability)
    val examples = examplesFor(design, contract, (a ?: b)!!.second, kept).entries.toList()
    if (examples.isEmpty()) return DesignPreview(design, describe(chosen), w, h, emptyList(), "${contract.ref} has no examples", baseDesign = baseDesign, availability = availability)
    val spec = runCatching { RenderSpec(w, h, density) }.getOrElse { return DesignPreview(design, describe(chosen), w, h, emptyList(), "size out of range", baseDesign = baseDesign, availability = availability) }
    return try {
      val beforeContract = b?.let { (t, output) -> contract(output, t) }
      val afterContract = a?.let { (t, output) -> contract(output, t) }
      var animatedUrl: String? = null
      var animatedExample: String? = null
      val shots = examples.mapIndexed { index, (name, data) ->
        // Each side binds the example with its own tree's contract: a changed default draws as it was.
        // An example only the new tree has may set inputs the old contract doesn't declare yet: the
        // before side leaves those out, as an app on the old minor would never send them.
        fun bindings(c: Contract?): Bindings? = when (val r = c?.let {
          val example = it.examples[name] ?: if (it === beforeContract && it !== afterContract) data.knownTo(it) else data
          ContractBinder.bind(it, example)
        }) {
          null -> null
          is BindResult.Ok -> r.bindings
          is BindResult.Invalid -> throw NotBound("example '$name' doesn't bind to ${c.ref}: ${r.problems.map { it.name }}")
        }
        val seen = mutableMapOf<String, List<Finding>>()
        fun draw(pair: Pair<TemplateEntry, CatalogBuilder.Output>?, c: Contract?, side: String): ByteString? {
          val (t, output) = pair ?: return null
          val bound = bindings(c) ?: return null
          val rc = output.files["blobs/${t.sha256}.rc"]?.let { CatalogPreviews.onCanvas(it, t.target, spec) } ?: return null
          val images = CatalogImages(output, bound)
          val fonts = CatalogFonts.forTemplate(output, t)
          // As its host lays it out: a template that grows to fit is as tall as its content
          // (RenderSpec.inSlot), and checked as drawn, in the same frame.
          val drawn = render(rc, bound, spec.inSlot(t.target), images, fonts, checks.isNotEmpty())
          drawn.played?.let { seen[side] = TemplateChecks.run(checks, it) }
          return drawn.png.also { File(out, file(design, name, side)).writeBytes(it.toByteArray()) }
        }
        val afterImg = draw(a, afterContract, "after")
        if (index == 0 && animate != AnimateMode.Off && a != null && afterContract != null) {
          val (t, output) = a
          val bound = bindings(afterContract)
          val rc = output.files["blobs/${t.sha256}.rc"]?.let { CatalogPreviews.onCanvas(it, t.target, spec) }
          if (bound != null && rc != null) {
            val gif = renderAnimation(
              rc, bound, spec.inSlot(t.target), CatalogImages(output, bound), CatalogFonts.forTemplate(output, t),
              animateDurationMs, animateFps, animate == AnimateMode.Always,
            )
            if (gif != null) {
              val animFile = file(design, name, "animated", "gif")
              File(out, animFile).writeBytes(gif.toByteArray())
              animatedUrl = imageBase + animFile
              animatedExample = name
            }
          }
        }
        // The same template, contract and assets on both sides, laid out the same, draw the same:
        // render it once. A target change can lay it out differently (RenderSpec.inSlot).
        val same = a != null && b != null && a.first.sha256 == b.first.sha256 && beforeContract == afterContract &&
          sameResources(a, b) && spec.inSlot(a.first.target) == spec.inSlot(b.first.target)
        val beforeImg = if (same) afterImg else draw(b, beforeContract, "before")
        val wasFindings = (if (same) seen["after"] else seen["before"]).orEmpty().map { it.check to it.message }.toSet()
        seen["after"].orEmpty().distinctBy { it.check to it.message }.forEach {
          found += ReviewFinding(design, name, it, before = (it.check to it.message) in wasFindings)
        }
        DesignPreview.Shot(
          example = name,
          before = beforeImg?.let { url(design, name, if (same) "after" else "before") },
          after = afterImg?.let { url(design, name, "after") },
          unchanged = beforeImg != null && afterImg != null && beforeImg == afterImg,
        )
      }
      DesignPreview(
        design = design,
        target = describe(chosen),
        widthDp = w,
        heightDp = h,
        shots = shots,
        fitsContent = spec.inSlot(chosen.target).fitHeight,
        baseDesign = baseDesign,
        availability = availability,
        animated = animatedUrl,
        animatedExample = animatedExample,
      )
    } catch (e: NotBound) {
      DesignPreview(design, describe(chosen), w, h, emptyList(), e.message, baseDesign = baseDesign, availability = availability)
    } catch (e: Throwable) {
      val link = generateSequence(e) { it.cause }.firstOrNull { it is UnsatisfiedLinkError }
      DesignPreview(design, describe(chosen), w, h, emptyList(),
        if (link != null) "Skia's native library didn't load on this host (${link.message})" else "${e::class.simpleName}: ${e.message}",
        baseDesign = baseDesign, availability = availability)
    }
  }

  /** Runs [checks] on each of [now]'s Wear templates in every container of its kind, against the one of [was] it replaces. */
  private fun checkInContainers(
    design: String,
    now: List<Pair<TemplateEntry, CatalogBuilder.Output>>,
    was: List<Pair<TemplateEntry, CatalogBuilder.Output>>,
    kept: Map<String, Map<String, JsonObject>>,
  ) {
    now.filter { it.first.target.surface == Surfaces.WEAR_WIDGET }.forEach { side ->
      val (t, output) = side
      val contract = contract(output, t) ?: return@forEach
      val examples = examplesFor(design, contract, output, kept)
      // The template it replaces: the same target, else the only one for the same kind of container
      // and player (a target may change its size range and still be that template).
      val old = was.firstOrNull { it.first.target == t.target } ?: was.filter { (b, _) ->
        b.target.surface == t.target.surface && b.target.container == t.target.container && b.target.rcApiLevel == t.target.rcApiLevel
      }.singleOrNull()
      val oldContract = old?.let { (b, o) -> contract(o, b) }
      val after = inContainers(design, side, contract, examples, "after")
      val same = old != null && old.first.sha256 == t.sha256 && oldContract == contract && sameResources(side, old)
      val before = when {
        same -> after
        old == null || oldContract == null -> emptyMap()
        else -> inContainers(design, old, oldContract, examples.mapValues { (name, data) -> oldContract.examples[name] ?: data.knownTo(oldContract) }, "before")
      }
      after.forEach { (id, checked) ->
        val seen = before[id]?.second.orEmpty().map { it.check to it.message }.toSet()
        checked.second.distinctBy { it.check to it.message }.forEach {
          found += ReviewFinding(design, checked.first.example, it, before = (it.check to it.message) in seen, case = checked.first)
        }
      }
    }
  }

  /**
   * What [checks] find in one template, by the case's id: the design, its surface and container, the
   * example, theme, host and text size, so a case is the same one on both sides of the change.
   */
  private fun inContainers(
    design: String,
    template: Pair<TemplateEntry, CatalogBuilder.Output>,
    contract: Contract,
    examples: Map<String, JsonObject>,
    side: String,
  ): Map<String, Pair<PreviewCase, List<Finding>>> {
    val (t, output) = template
    val rc = output.files["blobs/${t.sha256}.rc"] ?: return emptyMap()
    val name = listOfNotNull(t.target.surface, t.target.container, "level-${t.target.rcApiLevel}").joinToString(" ")
    val size = CatalogPreviews.drawSize(rc.toByteArray(), t.target) ?: return emptyMap()
    val made = CatalogPreviews.templateCases(design, name, t.target, "blobs/${t.sha256}.rc", size, contract, examples, WearFrames.Review, WearFrames.FontScales)
    made.problems.forEach { missed += UncheckedCase(design, it.example.orEmpty(), side, it.message) }
    val fonts = CatalogFonts.forTemplate(output, t)
    // A theme changes colours, not where anything is: one mode is enough, a watch's own dark one.
    return made.cases.filter { it.frame != null && (it.dark || t.target.theme == Target.baked(dark = false)) }.mapNotNull { c ->
      runCatching { CatalogPreviews.check(c, rc, checks, density, CatalogImages(output, Bindings(c.values)), fonts) }
        .onFailure { missed += UncheckedCase(design, c.example, side, "${it::class.simpleName}: ${it.message}", c) }
        .getOrNull()?.let { CatalogPreviews.id(c) to (c to it) }
    }.toMap()
  }

  /**
   * The examples to draw [design] with: its own where it names them (the data it was made for), else
   * the contract's first; then the kept older data (KeptExamples): installed apps may still send it.
   */
  private fun examplesFor(design: String, contract: Contract, output: CatalogBuilder.Output, kept: Map<String, Map<String, JsonObject>>): Map<String, JsonObject> {
    val named = output.manifest.designs.firstOrNull { it.id == design }?.examples.orEmpty()
    return (chooseExamples(contract.examples, named, maxExamples) + kept[contract.ref].orEmpty().entries.take(maxKept)).associate { it.key to it.value }
  }

  internal companion object {
    private const val DEFAULT_W = 360
    private const val DEFAULT_H = 200

    /** The example that holds every input at its limit: always drawn, so a cut line shows. */
    const val LONG = "long"

    /**
     * The examples to draw a design with: those it [named] that the contract has, else the
     * contract's first [max]; and its [LONG] example after them whenever the contract has one.
     */
    fun <V> chooseExamples(examples: Map<String, V>, named: List<String>, max: Int): List<Map.Entry<String, V>> {
      val own = named.distinct().mapNotNull { n -> examples.entries.firstOrNull { it.key == n } }
      val chosen = own.ifEmpty { examples.entries.take(max) }
      val long = examples.entries.firstOrNull { it.key == LONG }
      return if (long == null || chosen.any { it.key == LONG }) chosen else chosen + long
    }
  }

  /** [design]'s templates in [output] that decode: a placeholder or a damaged file can't be drawn. */
  private fun documents(output: CatalogBuilder.Output, design: String): List<TemplateEntry> =
    output.manifest.templates.filter { t ->
      t.designId == design && !t.revoked && output.files["blobs/${t.sha256}.rc"]?.let { TemplateInspector.facts(it) } != null
    }

  private fun pick(templates: List<TemplateEntry>): TemplateEntry? =
    if (size != null) templates.firstOrNull { it.target.size.covers(size.first, size.second) }
    else templates.maxWithOrNull(compareBy({ (it.target.size.minWidthDp ?: 0) * (it.target.size.minHeightDp ?: 0) }, { it.target.rcApiLevel }))

  /**
   * Whether two templates draw with the same images and fonts: the same set of assets, each with
   * the same entry (a font's family, weight and style) and the same bytes.
   */
  private fun sameResources(a: Pair<TemplateEntry, CatalogBuilder.Output>, b: Pair<TemplateEntry, CatalogBuilder.Output>): Boolean {
    if (a.first.assets.toSet() != b.first.assets.toSet()) return false
    return a.first.assets.all { sha ->
      a.second.manifest.assets.firstOrNull { it.sha256 == sha } == b.second.manifest.assets.firstOrNull { it.sha256 == sha } &&
        asset(a.second, sha).contentEqualsOrNull(asset(b.second, sha))
    }
  }

  private fun ByteString?.contentEqualsOrNull(other: ByteString?): Boolean =
    this == other

  private fun contract(output: CatalogBuilder.Output, t: TemplateEntry): Contract? =
    output.manifest.contracts.filter { it.ref == t.contract }.maxByOrNull { it.minor }

  /**
   * Readable, and unique per design and example: `-` can't separate two names that may hold it
   * (design `a-b` with example `c`, design `a` with example `b-c`), and [safe] folds characters
   * together, so a short hash of the exact pair follows them.
   */
  private fun file(design: String, example: String, side: String, ext: String = "png"): String {
    val id = "$design\u0000$example".encodeUtf8().sha256().hex().take(8)
    return "${safe(design)}.${safe(example)}.$id.$side.$ext"
  }

  private fun url(design: String, example: String, side: String) = imageBase + file(design, example, side)

  private fun safe(s: String) = s.replace(Regex("[^A-Za-z0-9._-]"), "_")

  private fun describe(t: TemplateEntry): String = buildString {
    append(t.target.surface)
    t.target.container?.let { append('/').append(it) }
    val s = t.target.size
    if (listOf(s.minWidthDp, s.maxWidthDp, s.minHeightDp, s.maxHeightDp).any { it != null }) {
      append(" ${s.minWidthDp ?: 0}-${s.maxWidthDp ?: "max"}x${s.minHeightDp ?: 0}-${s.maxHeightDp ?: "max"}dp")
    }
  }

  private class NotBound(override val message: String) : Exception(message)

}

/** This data without the keys [c] doesn't declare (inputs added by a later minor). */
private fun JsonObject.knownTo(c: Contract): JsonObject = JsonObject(filterKeys { it in c.inputs || it in c.lists })
