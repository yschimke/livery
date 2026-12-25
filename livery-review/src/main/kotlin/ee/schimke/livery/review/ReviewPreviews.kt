package ee.schimke.livery.review

import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import okio.ByteString
import ee.schimke.composeai.rcplayer.compose.RcImageLoader
import ee.schimke.composeai.rcplayer.compose.RcTypefaceLoader
import ee.schimke.livery.client.BindResult
import ee.schimke.livery.client.Bindings
import ee.schimke.livery.client.ContractBinder
import ee.schimke.livery.client.TemplateQuery
import ee.schimke.livery.client.TemplateSelector
import ee.schimke.livery.instantiate.TemplateInspector
import ee.schimke.livery.protocol.Contract
import ee.schimke.livery.protocol.PlayerCapabilities
import ee.schimke.livery.protocol.Surfaces
import ee.schimke.livery.protocol.Target
import ee.schimke.livery.protocol.TemplateEntry
import kotlinx.serialization.json.JsonObject
import ee.schimke.livery.publisher.CatalogBuilder
import ee.schimke.livery.publisher.CompatibilityCheck
import ee.schimke.livery.publisher.CompatibilityCheck.DesignPreview
import ee.schimke.livery.render.CatalogPreviews
import ee.schimke.livery.render.RenderSpec
import ee.schimke.livery.render.TemplateRenderer
import ee.schimke.livery.render.WearFrames
import ee.schimke.livery.render.check.Finding
import ee.schimke.livery.render.check.PlayedBox
import ee.schimke.livery.render.check.Severity
import ee.schimke.livery.render.check.TemplateCheck
import ee.schimke.livery.render.check.TemplateChecks
import java.io.File

/**
 * The review's pictures: every design a change adds, changes or removes, drawn with each of its
 * contract's examples before and after, as PNGs in [out]. The data is the contract's own examples,
 * so the same picture means the same pixels: an unchanged render is said so, and a change in a
 * template's bytes that draws the same (an optimisation) reads as one.
 *
 * One size per design: the one covering [size] when given (both before and after), else, of the
 * templates the change touches (or all, when it touches none), the one with the largest smallest
 * size, drawn at the size it was authored at inside its target's range (as the catalog previews draw
 * it): a document whose target only sets a width is drawn as tall as it was made, not cut at a
 * default height.
 *
 * At that size a design may have several templates, each for apps the richer ones ask too much of (a
 * contract minor, a level, a profile, a feature). The pictures are T-shaped, so they don't multiply:
 * what the newest apps play is drawn with every example, and what each older kind of app plays with
 * one ([DesignPreview.older]).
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
  /** Also draw and check each chosen example in every language the contract has it in (`long@ar`, [CatalogPreviews.localeOf]). */
  private val locales: Boolean = false,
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
   * What [checks] found in each changed design's examples, in the last [render]: each with its
   * [FindingStatus] against the same case drawn from the base, and pictures of the errors.
   */
  val findings: List<ReviewFinding> get() = found.map { it.finding }
  private val found = mutableListOf<Found>()

  /** The cases [checks] couldn't look at in the last [render], on either side. */
  val unchecked: List<UncheckedCase> get() = missed.toList()
  private val missed = mutableListOf<UncheckedCase>()

  /** One side of a case: what was found in it, or why it couldn't be drawn. */
  private class Outcome(
    val case: ReviewCase,
    val findings: List<Finding> = emptyList(),
    val failure: String? = null,
    /** Its picture's file, drawn when first asked for; null when it can't be. */
    picture: () -> String? = { null },
  ) {
    val picture: String? by lazy(picture)
  }

  private class Found(var finding: ReviewFinding, val after: Outcome, val before: Outcome?)

  fun render(c: CompatibilityCheck.Comparison): List<DesignPreview> {
    out.mkdirs()
    found.clear()
    missed.clear()
    val touched = c.report.templates.filter { it.status != "unchanged" }.map { it.design }.distinct()
    return (touched + drawnDifferently(c.before, c.after).filter { it !in touched }).map { design ->
      preview(design, c.before, c.after, c.kept, c.report.availability[design])
        .copy(indirect = design !in touched && examplesOf(c.before, design) == examplesOf(c.after, design))
    }.also { drawErrors() }
  }

  /**
   * Records what is in [after], each finding by whether [before], the same case from the base, has
   * it too. A [before] of null is a case the base doesn't have; [baseline] says whether there is a
   * base catalog at all.
   */
  private fun compare(after: Outcome, before: Outcome?, baseline: Boolean) {
    val absent = if (baseline) FindingStatus.New else FindingStatus.Unbaselined
    if (after.failure != null) {
      val status = if (before == null) absent else if (before.failure != null) FindingStatus.Existing else FindingStatus.New
      val was = before?.takeIf { it.failure == null }?.picture
      missed += UncheckedCase(after.case, "after", after.failure, status, was?.let { FindingImages(before = it) })
      return
    }
    if (before?.failure != null) missed += UncheckedCase(before.case, "before", before.failure, FindingStatus.Resolved)
    val now = numbered(after.findings)
    val was = numbered(before?.findings.orEmpty())
    now.forEach { (key, finding) ->
      val status = if (before == null) absent else if (before.failure != null) FindingStatus.Unbaselined else if (key in was) FindingStatus.Existing else FindingStatus.New
      found += Found(ReviewFinding(after.case, finding, status), after, before)
    }
    was.filterKeys { it !in now }.values.forEach { found += Found(ReviewFinding(after.case, it, FindingStatus.Resolved), after, before) }
  }

  /**
   * [findings] by what makes one the same on both sides: its check, severity and text (or its words,
   * when it is about no text), and a count, so a second row clipped like the first is a new one. Not
   * where it is or how much is cut, which a change elsewhere in the design moves.
   */
  private fun numbered(findings: List<Finding>): Map<List<Any>, Finding> = buildMap {
    findings.groupBy { listOf(it.check, it.severity, it.node?.text?.text ?: it.message) }
      .forEach { (key, same) -> same.forEachIndexed { n, finding -> put(key + n, finding) } }
  }

  /** Pictures for the errors after the change: each issue's first case before any issue's second, at most [MAX_DRAWN] cases. */
  private fun drawErrors() {
    val errors = found.filter { it.finding.finding.severity == Severity.Error && it.finding.status != FindingStatus.Resolved }
    val byFinding = errors.associateByTo(java.util.IdentityHashMap()) { it.finding }
    val inTurn = ReviewFinding.issues(errors.map { it.finding }).flatMap { it.withIndex() }
      .sortedWith(compareBy({ it.value.status == FindingStatus.Existing }, { it.index })).map { byFinding.getValue(it.value) }
    val cases = inTurn.map { it.after }.distinct().take(MAX_DRAWN).toSet()
    inTurn.filter { it.after in cases }.forEachIndexed { n, f ->
      val after = f.after.picture ?: return@forEachIndexed
      val marked = f.finding.finding.node?.let { node ->
        runCatching {
          val png = File(out, after).readBytes().toByteString()
          val name = after.removeSuffix(".after.png") + ".marked-$n.png"
          File(out, name).writeBytes(markedPicture(png, PlayedBox(node.left, node.top, node.right, node.bottom), density, f.after.case.cornerRadiusDp).toByteArray())
          name
        }.getOrNull()
      }
      f.finding = f.finding.copy(images = FindingImages(f.before?.takeIf { it.failure == null }?.picture, after, marked))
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

  private fun examplesOf(output: CatalogBuilder.Output?, design: String): List<String> =
    output?.manifest?.designs?.firstOrNull { it.id == design }?.examples.orEmpty()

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
    if (checks.isNotEmpty() && after != null) undecodable(design, after, before)
    // The targets of the base's templates that were no document: [documents] leaves them out, and one
    // the change mends has a base that couldn't be drawn, not none.
    val brokenBefore = before?.manifest?.templates.orEmpty().filter { it.designId == design && !it.revoked && broken(before!!, it) }.map { it.target }.toSet()
    if (checks.isNotEmpty()) checkInContainers(design, now.map { it to after!! }, was.map { it to before!! }, brokenBefore, kept, baseline = before != null)
    // A size only the old tree covers (a variant this change removes) still draws its before.
    // What the change touches is what to look at: a widget it leaves alone says nothing about a new card.
    val touched = now.filter { t -> was.none { it.target == t.target && it.sha256 == t.sha256 } }
    val sized = pick(touched) ?: pick(now) ?: pick(was) ?: return DesignPreview(design, "", 0, 0, emptyList(),
      if (size != null) "no template covers ${size.first}×${size.second} dp" else "no template is a Remote Compose document",
      baseDesign = baseDesign, availability = availability)
    // As authored, inside its target's range; for a document that can't say, at its smallest size,
    // or, with no minimum, the default within its maximum.
    val r = sized.target.size
    val authored = (if (sized in now) after else before)?.files?.get("blobs/${sized.sha256}.rc")
      ?.let { CatalogPreviews.drawSize(it.toByteArray(), sized.target) }
    val (w, h) = size ?: authored ?: ((r.minWidthDp?.takeIf { it > 0 } ?: minOf(DEFAULT_W, r.maxWidthDp ?: DEFAULT_W)) to
      (r.minHeightDp?.takeIf { it > 0 } ?: minOf(DEFAULT_H, r.maxHeightDp ?: DEFAULT_H)))
    val versions = if (sized in now) versions(Side(after!!, now), before?.let { Side(it, was) }, sized, w, h) else null
    val chosen = versions?.newest ?: sized
    // Before, at the same place: what the same newest apps got there, else the same target.
    fun same(list: List<TemplateEntry>) = (if (list === was) versions?.newestBefore else null)
      ?: list.firstOrNull { it.target == chosen.target } ?: list.firstOrNull { it.target.size.covers(w, h) && it.target.surface == chosen.target.surface }
    val a = same(now)?.let { it to after!! }
    val b = same(was)?.let { it to before!! }
    val contract = (a ?: b)!!.let { (t, output) -> contract(output, t) }
      ?: return DesignPreview(design, describe(chosen), w, h, emptyList(), "no contract ${chosen.contract}", baseDesign = baseDesign, availability = availability)
    val examples = examplesFor(design, contract, (a ?: b)!!.second, kept).entries.toList()
    if (examples.isEmpty()) return DesignPreview(design, describe(chosen), w, h, emptyList(), "${contract.ref} has no examples", baseDesign = baseDesign, availability = availability)
    val ltr = runCatching { RenderSpec(w, h, density) }.getOrElse { return DesignPreview(design, describe(chosen), w, h, emptyList(), "size out of range", baseDesign = baseDesign, availability = availability) }
    return try {
      val beforeContract = b?.let { (t, output) -> contract(output, t) }
      val afterContract = a?.let { (t, output) -> contract(output, t) }
      var animatedUrl: String? = null
      var animatedExample: String? = null
      // An example that fails doesn't keep the rest from being checked: the first failure is thrown
      // once every one has been.
      var failed: Throwable? = null
      val drawnBefore = mutableMapOf<String, ByteString>()
      val shots = examples.mapIndexedNotNull { index, (name, data) ->
        val spec = ltr.copy(rtl = CatalogPreviews.localeOf(name)?.let(CatalogPreviews::isRtl) == true)
        fun bindings(c: Contract?): Bindings? = c?.let { bind(it, name, data, old = it === beforeContract && it !== afterContract) }
        val seen = mutableMapOf<String, List<Finding>>()
        fun draw(pair: Pair<TemplateEntry, CatalogBuilder.Output>?, c: Contract?, side: String): ByteString? {
          val (t, output) = pair ?: return null
          val bound = bindings(c) ?: return null
          val drawn = drawn(t, output, bound, spec, checks.isNotEmpty()) ?: return null
          drawn.played?.let { seen[side] = TemplateChecks.run(checks, it) }
          return drawn.png.also { File(out, file(design, name, side)).writeBytes(it.toByteArray()) }
        }
        val afterDrawn = runCatching { draw(a, afterContract, "after") }
        val afterImg = afterDrawn.getOrNull()
        if (afterDrawn.isSuccess && index == 0 && animate != AnimateMode.Off && a != null && afterContract != null) {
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
        val beforeDrawn = if (same) afterDrawn else runCatching { draw(b, beforeContract, "before") }
        val beforeImg = beforeDrawn.getOrNull()
        if (beforeImg != null && beforeImg != afterImg) drawnBefore[name] = beforeImg
        if (checks.isNotEmpty()) {
          val template = identity(chosen)
          val case = ReviewCase(listOf(design, template, name).joinToString("/"), design, template, name, w, h)
          fun outcome(drawn: Result<ByteString?>, side: String): Outcome? =
            drawn.fold({ png -> png?.let { Outcome(case, seen[side].orEmpty()) { file(design, name, side) } } }, { Outcome(case, failure = reason(it)) })
          outcome(afterDrawn, "after")?.let { compare(it, outcome(beforeDrawn, if (same) "after" else "before") ?: unreadable(case).takeIf { chosen.target in brokenBefore }, baseline = before != null) }
        }
        (afterDrawn.exceptionOrNull() ?: beforeDrawn.exceptionOrNull())?.let {
          failed = failed ?: it
          return@mapIndexedNotNull null
        }
        DesignPreview.Shot(
          example = name,
          before = beforeImg?.let { url(design, name, if (same) "after" else "before") },
          after = afterImg?.let { url(design, name, "after") },
          unchanged = beforeImg != null && afterImg != null && beforeImg == afterImg,
        )
      }
      failed?.let { throw it }
      // The changed ones first, so that none of those is the one left out.
      val older = versions?.older.orEmpty()
        .map { version ->
          // One that now gets what the newest get has only a before: the after is the newest's.
          val drawn = older(design, version, after!!, before, examples, ltr)
          if (version.template != chosen) drawn else drawn.copy(after = null).also { _ -> drawn.after?.let { File(out, it.removePrefix(imageBase)).delete() } }
        }
        .filterNot { it.unchanged && it.after == null }
        .map { o -> sharingBefore(o, drawnBefore[o.example]) }
        .sortedBy { it.unchanged }
      DesignPreview(
        design = design,
        target = describe(chosen),
        widthDp = w,
        heightDp = h,
        shots = shots,
        fitsContent = ltr.inSlot(chosen.target).fitHeight,
        baseDesign = baseDesign,
        availability = availability,
        animated = animatedUrl,
        animatedExample = animatedExample,
        needs = versions?.needs?.takeIf { versions.older.isNotEmpty() },
        older = older.take(MAX_OLDER),
        olderNotDrawn = (older.size - MAX_OLDER).coerceAtLeast(0),
      )
    } catch (e: Throwable) {
      DesignPreview(design, describe(chosen), w, h, emptyList(), reason(e), baseDesign = baseDesign, availability = availability)
    }
  }

  /**
   * [data], the example [name], bound to [c]. Each side binds with its own tree's contract: a changed
   * default draws as it was. An example only the new tree has may set inputs the old contract doesn't
   * declare yet: the before side ([old]) leaves those out, as an app on the old minor would never
   * send them.
   */
  private fun bind(c: Contract, name: String, data: JsonObject, old: Boolean): Bindings =
    when (val r = ContractBinder.bind(c, c.examples[name] ?: if (old) data.knownTo(c) else data)) {
      is BindResult.Ok -> r.bindings
      is BindResult.Invalid -> throw NotBound("example '$name' doesn't bind to ${c.ref}: ${r.problems.map { it.name }}")
    }

  /**
   * [t] as its host lays it out: a template that grows to fit is as tall as its content
   * (RenderSpec.inSlot), and [played] as drawn, in the same frame.
   */
  private fun drawn(t: TemplateEntry, output: CatalogBuilder.Output, bound: Bindings, spec: RenderSpec, played: Boolean): TemplateRenderer.Rendered? {
    val rc = output.files["blobs/${t.sha256}.rc"]?.let { CatalogPreviews.onCanvas(it, t.target, spec) } ?: return null
    return render(rc, bound, spec.inSlot(t.target), CatalogImages(output, bound), CatalogFonts.forTemplate(output, t), played)
  }

  /** A catalog, and the templates of one design in it that decode. */
  private class Side(val output: CatalogBuilder.Output, val templates: List<TemplateEntry>)

  /** An app, by what decides which of a design's templates it is given. */
  private data class App(val minor: Int, val level: Int, val profiles: Set<String>, val features: Set<String>) {
    val extras get() = profiles + features
  }

  /** The apps that are given [template] now, by what they were given [before] (null: nothing), each with what they have. */
  private class OlderVersion(val template: TemplateEntry, val before: Map<TemplateEntry?, String>)

  private class Versions(val newest: TemplateEntry, val newestBefore: TemplateEntry?, val needs: String, val older: List<OlderVersion>)

  /**
   * What each kind of app is given where [like] is drawn, [w]x[h] dp, and was given before. The
   * kinds are every combination of what the templates there ask for, on either side, each asked of
   * [TemplateSelector] as an app would: a template that a better one always beats is no version of
   * anything, and an app the change moves from one template to another is compared with the one it had.
   */
  private fun versions(now: Side, was: Side?, like: TemplateEntry, w: Int, h: Int): Versions? {
    fun peers(side: Side?) = side?.templates.orEmpty().filter {
      it.contract == like.contract && it.target.surface == like.target.surface && it.target.container == like.target.container &&
        it.target.theme == like.target.theme && it.target.size.covers(w, h)
    }
    val here = peers(now)
    val there = peers(was)
    fun given(app: App, output: CatalogBuilder.Output, among: List<TemplateEntry>): TemplateEntry? = TemplateSelector.select(
      output.manifest,
      TemplateQuery(
        contract = like.contract,
        caps = PlayerCapabilities(
          surface = like.target.surface,
          maxRcApiLevel = app.level,
          profiles = app.profiles,
          themes = setOf(like.target.theme),
          container = like.target.container,
          features = app.features,
        ),
        widthDp = w,
        heightDp = h,
        designId = among.firstOrNull()?.designId ?: return null,
        minor = app.minor,
      ),
    )?.takeIf { it in among }
    fun before(app: App) = was?.let { given(app, it.output, there) }

    val all = here + there
    // Every union of what the templates ask for: an app may have any of them together.
    fun kinds(of: (TemplateEntry) -> Collection<String>): Set<Set<String>> =
      all.map { of(it).toSet() }.distinct().fold(setOf(emptySet())) { sets, more -> sets + sets.map { it + more } }
    val apps = all.map { it.requiresMinor }.distinct().flatMap { minor ->
      all.map { it.target.rcApiLevel }.distinct().flatMap { level ->
        kinds { it.target.profiles }.flatMap { profiles -> kinds { it.features }.map { App(minor, level, profiles, it) } }
      }
    }
    val most = App(all.maxOfOrNull { it.requiresMinor } ?: return null, all.maxOf { it.target.rcApiLevel }, all.flatMap { it.target.profiles }.toSet(), all.flatMap { it.features }.toSet())
    val newest = given(most, now.output, here) ?: return null
    // Of the apps that are given the same, the one with the least: what that takes.
    val least = compareBy<App>({ it.extras.size }, { it.minor }, { it.level })
    val older = apps.groupBy { given(it, now.output, here) }.filterKeys { it != null && it != newest }
      .map { (t, given) -> t!! to given.groupBy(::before).mapValues { (_, alike) -> alike.minWith(least) } }
      .sortedWith(compareByDescending<Pair<TemplateEntry, *>> { it.first.requiresMinor }.thenByDescending { it.first.target.rcApiLevel }.thenByDescending { it.first.target.profiles.size + it.first.features.size })
    // Named by what tells these apps apart, and nothing they all have.
    val newestApp = App(newest.requiresMinor, newest.target.rcApiLevel, newest.target.profiles.toSet(), newest.features.toSet())
    val told = listOf(newestApp) + older.flatMap { it.second.values }
    val shared = told.map { it.extras }.reduce { a, b -> a intersect b }
    fun name(app: App): String = listOfNotNull(
      "minor ${app.minor}".takeIf { told.distinctBy { it.minor }.size > 1 },
      "level ${app.level}".takeIf { told.distinctBy { it.level }.size > 1 },
    ).plus((app.extras - shared).sorted()).joinToString(", ")
      .ifEmpty { "without ${(newestApp.extras - shared).sorted().joinToString(", ")}" }
    // Apps the change moves up to the newest, from something the newest apps didn't have: named by
    // what kept them from it.
    val newestBefore = before(most)
    fun lacked(app: App): String = newestBefore?.let { t ->
      listOfNotNull("below minor ${t.requiresMinor}".takeIf { app.minor < t.requiresMinor }, "below level ${t.target.rcApiLevel}".takeIf { app.level < t.target.rcApiLevel }) +
        (t.target.profiles + t.features - app.extras).distinct().sorted().map { "without $it" }
    }.orEmpty().joinToString(", ").ifEmpty { name(app) }
    val movedUp = apps.filter { given(it, now.output, here) == newest }.groupBy(::before).filterKeys { it != null && it != newestBefore }
      .mapValues { (_, alike) -> lacked(alike.minWith(least)) }
    return Versions(newest, newestBefore, name(newestApp), older.map { (t, before) -> OlderVersion(t, before.mapValues { name(it.value) }) } + listOf(OlderVersion(newest, movedUp)).filter { movedUp.isNotEmpty() })
  }

  /** [o] without a picture of its own for what [before], already in the table for its example, shows. */
  private fun sharingBefore(o: DesignPreview.Older, before: ByteString?): DesignPreview.Older {
    val shared = (if (o.unchanged) o.after else o.before.takeIf { o.after != null }) ?: return o
    val file = File(out, shared.removePrefix(imageBase))
    if (before == null || file.readBytes().toByteString() != before) return o
    file.delete()
    return if (o.unchanged) o.copy(after = null, asBefore = true) else o.copy(before = null, asBefore = true)
  }

  /**
   * What an older kind of app draws: [version]'s template, with one example. The apps given it may
   * have had different templates before: shown are the first whose picture the change makes differ,
   * and the first of [examples] that shows it; when none does, the first of each.
   */
  private fun older(
    design: String,
    version: OlderVersion,
    after: CatalogBuilder.Output,
    before: CatalogBuilder.Output?,
    examples: List<Map.Entry<String, JsonObject>>,
    ltr: RenderSpec,
  ): DesignPreview.Older = try {
    val t = version.template
    fun draw(entry: TemplateEntry, output: CatalogBuilder.Output, example: Map.Entry<String, JsonObject>): ByteString {
      val (name, data) = example
      val spec = ltr.copy(rtl = CatalogPreviews.localeOf(name)?.let(CatalogPreviews::isRtl) == true)
      val c = contract(output, entry) ?: throw NotBound("no contract ${entry.contract}")
      return drawn(entry, output, bind(c, name, data, old = output === before), spec, played = false)?.png ?: throw NotBound("no document")
    }
    // A template of its own before the same target's, which most often is this one unchanged.
    val had = version.before.keys.filterNotNull().sortedBy { it.target == t.target }
    val now = mutableMapOf<String, ByteString>()
    fun now(e: Map.Entry<String, JsonObject>) = now.getOrPut(e.key) { draw(t, after, e) }
    class Drawn(val needs: String, val name: String, val now: ByteString, val then: ByteString?)
    val differs = had.asSequence().filterNot { old ->
      old.sha256 == t.sha256 && contract(before!!, old) == contract(after, t) && sameResources(t to after, old to before) &&
        ltr.inSlot(old.target) == ltr.inSlot(t.target)
    }.flatMap { old -> examples.asSequence().map { e -> Drawn(version.before.getValue(old), e.key, now(e), draw(old, before!!, e)) } }
      .firstOrNull { it.now != it.then }
    val shown = differs ?: examples.first().let { e -> Drawn(version.before.getValue(had.lastOrNull()), e.key, now(e), now(e).takeIf { had.isNotEmpty() }) }
    fun write(png: ByteString, side: String): String {
      val file = file(design, shown.name, side, key = listOf(design, shown.name, identity(t), t.requiresMinor).joinToString("\u0000"))
      File(out, file).writeBytes(png.toByteArray())
      return imageBase + file
    }
    DesignPreview.Older(shown.needs, shown.name, before = shown.then?.takeIf { it != shown.now }?.let { write(it, "before") }, after = write(shown.now, "after"), unchanged = shown.then == shown.now)
  } catch (e: Throwable) {
    DesignPreview.Older(version.before.values.first(), examples.first().key, failure = reason(e))
  }

  /** Why something couldn't be drawn, for a reader. */
  private fun reason(e: Throwable): String {
    if (e is NotBound) return e.message
    val link = generateSequence(e) { it.cause }.firstOrNull { it is UnsatisfiedLinkError }
    return if (link != null) "Skia's native library didn't load on this host (${link.message})" else "${e::class.simpleName}: ${e.message}"
  }

  /**
   * Records each of [design]'s templates in [after] that isn't a document at all: [documents] leaves
   * it out, so nothing below would say that what the base drew can't be drawn any more.
   */
  private fun undecodable(design: String, after: CatalogBuilder.Output, before: CatalogBuilder.Output?) {
    after.manifest.templates.filter { it.designId == design && !it.revoked && broken(after, it) }.forEach { t ->
      val template = identity(t)
      val size = t.target.size
      val case = ReviewCase(listOf(design, template).joinToString("/"), design, template, "every example", size.minWidthDp ?: size.maxWidthDp ?: 0, size.minHeightDp ?: size.maxHeightDp ?: 0)
      val old = before?.manifest?.templates?.firstOrNull { it.designId == design && it.target == t.target && !it.revoked }
      compare(unreadable(case), old?.let { if (broken(before, it)) unreadable(case) else Outcome(case) }, baseline = before != null)
    }
  }

  private fun broken(output: CatalogBuilder.Output, t: TemplateEntry) = output.files["blobs/${t.sha256}.rc"]?.let { TemplateInspector.facts(it) } == null

  private fun unreadable(case: ReviewCase) = Outcome(case, failure = "not a Remote Compose document this player can read")

  /** Runs [checks] on each of [now]'s Wear templates in every container of its kind, against the one of [was] it replaces. */
  private fun checkInContainers(
    design: String,
    now: List<Pair<TemplateEntry, CatalogBuilder.Output>>,
    was: List<Pair<TemplateEntry, CatalogBuilder.Output>>,
    brokenBefore: Set<Target>,
    kept: Map<String, Map<String, JsonObject>>,
    baseline: Boolean,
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
      // Named for the template the change has, on both sides, so a case keeps its id when the target changes.
      val name = identity(t)
      val after = inContainers(design, name, side, contract, examples, "after")
      val same = old != null && old.first.sha256 == t.sha256 && oldContract == contract && sameResources(side, old)
      val before = when {
        same -> after
        old == null || oldContract == null -> emptyMap()
        else -> inContainers(design, name, old, oldContract, examples.mapValues { (name, data) -> oldContract.examples[name] ?: data.knownTo(oldContract) }, "before")
      }
      after.forEach { (id, outcome) -> compare(outcome, before[id] ?: unreadable(outcome.case).takeIf { old == null && t.target in brokenBefore }, baseline) }
    }
  }

  /**
   * What [checks] find in one template, by the case's id: the design, its surface and container, the
   * example, theme, host and text size, so a case is the same one on both sides of the change. An
   * example that doesn't bind is a case of its own, with why.
   */
  private fun inContainers(
    design: String,
    name: String,
    template: Pair<TemplateEntry, CatalogBuilder.Output>,
    contract: Contract,
    examples: Map<String, JsonObject>,
    side: String,
  ): Map<String, Outcome> {
    val (t, output) = template
    val rc = output.files["blobs/${t.sha256}.rc"] ?: return emptyMap()
    val size = CatalogPreviews.drawSize(rc.toByteArray(), t.target) ?: return emptyMap()
    val made = CatalogPreviews.templateCases(design, name, t.target, "blobs/${t.sha256}.rc", size, contract, examples, WearFrames.Review, WearFrames.FontScales)
    val unbound = made.problems.map { p ->
      val example = p.example.orEmpty()
      Outcome(ReviewCase(listOf(design, name, example).joinToString("/"), design, name, example, size.first, size.second), failure = p.message)
    }
    val fonts = CatalogFonts.forTemplate(output, t)
    // A theme changes colours, not where anything is: one mode is enough, a watch's own dark one.
    val drawn = made.cases.filter { it.frame != null && (it.dark || t.target.theme == Target.baked(dark = false)) }.map { c ->
      val case = ReviewCase.of(c)
      val images = CatalogImages(output, Bindings(c.values))
      runCatching { CatalogPreviews.check(c, rc, checks, density, images, fonts) }.fold(
        { found ->
          Outcome(case, found) {
            runCatching {
              file(design, listOfNotNull(c.example, c.frame, CatalogPreviews.fontLabel(c.fontScale)).joinToString("-"), side, key = case.id).also { File(out, it).writeBytes(CatalogPreviews.draw(c, rc, density, CatalogImages(output, Bindings(c.values), StandInImages), fonts).png.toByteArray()) }
            }.getOrNull()
          }
        },
        { Outcome(case, failure = reason(it)) },
      )
    }
    return (unbound + drawn).associateBy { it.case.id }
  }

  /**
   * The examples to draw [design] with: its own where it names them (the data it was made for), else
   * the contract's first; then the kept older data (KeptExamples): installed apps may still send it.
   */
  private fun examplesFor(design: String, contract: Contract, output: CatalogBuilder.Output, kept: Map<String, Map<String, JsonObject>>): Map<String, JsonObject> {
    val named = output.manifest.designs.firstOrNull { it.id == design }?.examples.orEmpty()
    return (chooseExamples(contract.examples, named, maxExamples, locales) + kept[contract.ref].orEmpty().entries.take(maxKept)).associate { it.key to it.value }
  }

  internal companion object {
    private const val DEFAULT_W = 360
    private const val DEFAULT_H = 200

    /** The most older versions of a design drawn, one picture each (two when it changed). */
    private const val MAX_OLDER = 3

    /** The most cases drawn for their errors: a design that breaks everywhere is seen in far fewer. */
    private const val MAX_DRAWN = 60

    /** The example that holds every input at its limit: always drawn, so a cut line shows. */
    const val LONG = "long"

    /**
     * The examples to draw a design with: those it [named] that the contract has, else the
     * contract's first [max]; and its [LONG] example after them whenever the contract has one. An
     * example in a language of its own (`long@ar`) is drawn when named, or, with [locales], after
     * the one it translates.
     */
    fun <V> chooseExamples(examples: Map<String, V>, named: List<String>, max: Int, locales: Boolean = false): List<Map.Entry<String, V>> {
      val chosen = chooseExamples(examples, examples.filterKeys { CatalogPreviews.localeOf(it) == null }.ifEmpty { examples }, named, max)
      if (!locales) return chosen
      val translated = examples.entries.filter { CatalogPreviews.localeOf(it.key) != null }.groupBy { it.key.substringBeforeLast('@') }
      return chosen.flatMap { listOf(it) + translated[it.key].orEmpty() }.distinctBy { it.key }
    }

    private fun <V> chooseExamples(examples: Map<String, V>, unnamed: Map<String, V>, named: List<String>, max: Int): List<Map.Entry<String, V>> {
      val own = named.distinct().mapNotNull { n -> examples.entries.firstOrNull { it.key == n } }
      val chosen = own.ifEmpty { unnamed.entries.take(max) }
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
   * together, so a short hash of the exact pair (or of [key], which says more) follows them.
   */
  private fun file(design: String, example: String, side: String, ext: String = "png", key: String = "$design\u0000$example"): String {
    val id = key.encodeUtf8().sha256().hex().take(8)
    return "${safe(design)}.${safe(example)}.$id.$side.$ext"
  }

  private fun url(design: String, example: String, side: String) = imageBase + file(design, example, side)

  private fun safe(s: String) = s.replace(Regex("[^A-Za-z0-9._-]"), "_")

  /** [t] among its design's templates: all of its target, since two may differ in any part of it. */
  private fun identity(t: TemplateEntry): String =
    (listOf(describe(t), "level-${t.target.rcApiLevel}") + t.target.profiles + listOfNotNull(t.target.theme)).joinToString(" ")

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
