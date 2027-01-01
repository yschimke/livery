package ee.schimke.livery.publisher

import okio.ByteString
import okio.FileSystem
import okio.Path
import ee.schimke.livery.client.ContractChange
import ee.schimke.livery.client.ContractEvolution
import ee.schimke.livery.instantiate.TemplateInspector
import ee.schimke.livery.protocol.Contract
import ee.schimke.livery.protocol.Manifest
import ee.schimke.livery.protocol.TemplateEntry
import kotlinx.serialization.Serializable

/**
 * `livery check`: whether a catalog source tree is compatible with an earlier version of itself
 * (a directory, or the same tree at a git revision) and with the apps already installed
 * (PROTOCOL.md §4.3). The publisher, CI and agents (`check_compatibility`) run the same check.
 *
 * It fails on what would break someone: a contract change that isn't a minor change, a template
 * that reads a value as a different type than its contract declares, or a tree that doesn't build.
 * Everything else (templates added, removed or changed, a template now needing a newer minor) is
 * reported for review.
 */
object CompatibilityCheck {
  @Serializable
  data class Report(
    val against: String,
    val contracts: List<ContractReport>,
    val templates: List<TemplateReport>,
    /** The designs added, removed or changed (install policy, revocation, title…). */
    val designs: List<RuleReport> = emptyList(),
    /** The experiments and seasons added, removed or changed. */
    val experiments: List<RuleReport> = emptyList(),
    /** The placement rules added, removed or changed. */
    val placements: List<RuleReport> = emptyList(),
    /** What fails the check. */
    val problems: List<String>,
    /** What a reviewer should look at, but doesn't fail it. */
    val warnings: List<String>,
    /** Whether each design in the new tree is `active`, `partial` (with filters) or `inactive`. */
    val availability: Map<String, DesignAvailability> = emptyMap(),
    val themes: List<RuleReport> = emptyList(),
    val downloads: DownloadSize? = null,
  ) {
    val ok: Boolean get() = problems.isEmpty()
  }

  /**
   * Whether a design is shown to users (`active`, `partial` or `inactive`) and the filter(s) or
   * schedule that narrow or disable it.
   */
  @Serializable
  data class DesignAvailability(
    /** `active` (all users), `partial` (narrowed by a filter or schedule), or `inactive`. */
    val state: String,
    val filters: List<String> = emptyList(),
  ) {
    fun summary(): String = if (filters.isEmpty()) state else "$state (${filters.joinToString("; ")})"
  }

  /** An experiment, season or placement rule: what this change does to it. */
  @Serializable
  data class RuleReport(
    val id: String,
    /** `experiment`, `season` or a placement rule's placement. */
    val kind: String,
    /** `added`, `removed` or `changed`. */
    val status: String,
    /** One line per field that changed, or what an added one does. */
    val changes: List<String> = emptyList(),
  )

  @Serializable
  data class ContractReport(val contract: String, val fromMinor: Int?, val toMinor: Int?, val changes: List<String>, val breaking: Boolean)

  @Serializable
  data class TemplateReport(
    val design: String,
    /** The template's target, as `surface[/container][ size]`. */
    val target: String,
    /** `added`, `removed`, `changed` or `unchanged`. */
    val status: String,
    val readsAdded: List<String> = emptyList(),
    val readsRemoved: List<String> = emptyList(),
    val emitsAdded: List<String> = emptyList(),
    val emitsRemoved: List<String> = emptyList(),
    val requiresMinor: Int = 0,
    val previousRequiresMinor: Int? = null,
    val bytes: Long = 0,
    val previousBytes: Long? = null,
    /**
     * Each value it reads, by who guarantees it: `required` (every producer sends it), `default`
     * (the contract fills it), `document` (only the template's own default draws when it is
     * missing), `list` (a list's count, bound when the list is sent) or `theme` (a theme role the
     * host fills).
     */
    val values: Map<String, String> = emptyMap(),
    /** What a reviewer should look at in this template; each is in [Report.warnings] too, prefixed. */
    val notes: List<String> = emptyList(),
    /** The risky features it uses (`shaders`, `haptics`, …; PROTOCOL.md §3.5): it plays only where an app allows them. */
    val features: List<String> = emptyList(),
    /** Of [features], those this change brings in: every one is a note, and `livery check --deny-new-features` fails on them. */
    val featuresAdded: List<String> = emptyList(),
    /** For a newly added variant, the base design it derives from (`forkedFrom` or the design its season replaces). */
    val baseDesign: String? = null,
    /** Compiled size of [baseDesign]'s matching template in the base tree, when [status] is `added`. */
    val baseBytes: Long? = null,
  )

  /** A check, with the two trees it built: what [ReviewPreviews]-style tools render from. */
  class Comparison(
    val report: Report,
    /** The tree it was compared with, or null when that has no catalog or doesn't build. */
    val before: CatalogBuilder.Output?,
    /** This tree, or null when it doesn't build (the report says why). */
    val after: CatalogBuilder.Output?,
    /** This tree's kept examples ([KeptExamples]), by contract ref: drawn and played as well. */
    val kept: Map<String, Map<String, kotlinx.serialization.json.JsonObject>> = emptyMap(),
  )

  /** Compares two source trees; [old] may be missing (nothing published yet) or not build. */
  fun compare(
    fileSystem: FileSystem,
    src: Path,
    old: Path?,
    against: String = old?.toString() ?: "nothing",
    inspect: Boolean = false,
    nowEpochMs: Long? = null,
  ): Report =
    compareTrees(fileSystem, src, old, against, inspect, nowEpochMs).report

  /** [compare], keeping the built trees. */
  fun compareTrees(
    fileSystem: FileSystem,
    src: Path,
    old: Path?,
    against: String = old?.toString() ?: "nothing",
    inspect: Boolean = false,
    nowEpochMs: Long? = null,
  ): Comparison =
    compareTrees(Node(fileSystem, src), old?.let { Node(fileSystem, it) }, against, inspect, nowEpochMs)

  @OptIn(kotlin.time.ExperimentalTime::class)
  internal fun compareTrees(src: Node, old: Node?, against: String, inspect: Boolean, nowEpochMs: Long? = null): Comparison {
    val problems = mutableListOf<String>()
    val warnings = mutableListOf<String>()
    val new = try {
      (if (inspect) CatalogBuilder(now = { 0 }, inspect = CatalogBuilder.INSPECT) else CatalogBuilder(now = { 0 })).build(src, Layout.Static, serial = 0)
    } catch (e: CatalogProblems) {
      return Comparison(Report(against, emptyList(), emptyList(), problems = e.problems, warnings = emptyList()), null, null)
    }
    val before = old?.takeIf { it.resolve("catalog.json").isFile }?.let {
      runCatching { CatalogBuilder(now = { 0 }).build(it, Layout.Static, serial = 0) }
        .onFailure { e -> warnings += "$against doesn't build, so only this tree is checked: ${(e as? CatalogProblems)?.problems ?: e.message}" }
        .getOrNull()
    }
    if (before == null && old != null && !old.resolve("catalog.json").isFile) warnings += "$against has no catalog: everything is new"

    val contracts = contractReports(before?.manifest, new.manifest)
    contracts.filter { it.breaking }.forEach { r ->
      problems += "contract ${r.contract} changed in a way apps built for the old one can't handle: " +
        r.changes.filter { it.startsWith("breaking") }.joinToString("; ") { it.removePrefix("breaking: ") } +
        ". Make it an additive change (and raise the contract's minor), or start a new major"
    }

    val templates = templateReports(before, new, warnings)
    val experiments = experimentReports(before, new, warnings)
    val themes = themeReports(before?.manifest, new.manifest, warnings)
    val placements = placementReports(before?.manifest, new.manifest) + askReports(before?.manifest, new.manifest)
    val designs = designReports(before?.manifest, new.manifest)
    val now = nowEpochMs ?: kotlin.time.Clock.System.now().toEpochMilliseconds()
    val availability = new.manifest.designs.associate { d -> d.id to availabilityOf(d, new.manifest, new.seasons, now) }
    // Preview data the base had stays checked: kept when it changes or goes, and still binding.
    val kept = KeptExamples.load(src)
    if (old != null) KeptExamples.missing(src, old).forEach { m ->
      problems += "contract ${m.contract}: example '${m.name}' changed or was removed, and its old data isn't kept; " +
        "keep it with `livery keep-examples <src> --against $against`"
    }
    for ((ref, examples) in kept) {
      val c = new.manifest.contracts.filter { it.ref == ref }.maxByOrNull { it.minor }
        ?: run { warnings += "kept examples for $ref, which this tree no longer has"; continue }
      for ((label, data) in examples) {
        (ee.schimke.livery.client.ContractBinder.bind(c, data) as? ee.schimke.livery.client.BindResult.Invalid)?.let {
          problems += "contract $ref: kept example '$label' no longer binds: ${it.problems.map { p -> "${p.name}: ${p.message}" }}"
        }
      }
    }
    val report = Report(
      against, contracts, templates, designs, experiments, placements, problems, warnings, availability,
      themes, DownloadSize.compare(before?.manifest, new.manifest),
    )
    return Comparison(report, before, new, kept)
  }

  private fun contractReports(old: Manifest?, new: Manifest): List<ContractReport> {
    fun latest(m: Manifest?) = m?.contracts.orEmpty().groupBy { it.ref }.mapValues { (_, v) -> v.maxBy { it.minor } }
    val o = latest(old)
    val n = latest(new)
    return (o.keys + n.keys).sorted().map { ref ->
      val a = o[ref]
      val b = n[ref]
      when {
        a == null -> ContractReport(ref, null, b!!.minor, listOf("added"), breaking = false)
        b == null -> ContractReport(ref, a.minor, null, listOf("removed: its templates are gone too"), breaking = false)
        else -> {
          val changes = ContractEvolution.compare(a, b)
          ContractReport(ref, a.minor, b.minor, changes.map(ContractChange::toString), changes.any { it.breaking })
        }
      }
    }
  }

  private fun templateReports(old: CatalogBuilder.Output?, new: CatalogBuilder.Output, warnings: MutableList<String>): List<TemplateReport> {
    // The whole target identifies a template (the build allows one per design and target); its
    // description is only for people, and two targets can read the same (profiles aren't shown).
    fun key(t: TemplateEntry) = t.designId to t.target
    val before = old?.manifest?.templates.orEmpty().associateBy(::key)
    val after = new.manifest.templates.associateBy(::key)
    val contracts = new.manifest.contracts.groupBy { it.ref }.mapValues { (_, v) -> v.maxBy { it.minor } }
    return (before.keys + after.keys).map { (design, target) -> Triple(design, target, (after[design to target] ?: before[design to target])!!) }
      .sortedWith(compareBy({ it.first }, { describe(it.third) }, { it.third.target.toString() })).map { (design, target, any) ->
      val k = design to describe(any)
      val a = before[design to target]
      val b = after[design to target]
      if (b == null) {
        val note = "removed: apps get another design for this size or surface"
        warnings += "${k.first} ${k.second}: $note"
        return@map TemplateReport(k.first, k.second, "removed", notes = listOf(note), previousRequiresMinor = a!!.requiresMinor, previousBytes = a.bytes)
      }
      val contract = contracts[b.contract]
      val values = contract?.let { valueGuarantees(it, b, new.files["blobs/${b.sha256}.rc"]) }.orEmpty()
      val status = when {
        a == null -> "added"
        a.sha256 == b.sha256 && a.reads == b.reads && a.emits == b.emits && a.requiresMinor == b.requiresMinor -> "unchanged"
        else -> "changed"
      }
      val notes = mutableListOf<String>()
      fun note(message: String) { notes += message; warnings += "${k.first} ${k.second}: $message" }
      // Only what this change brings in: a value that already had no default in the base was
      // reviewed then, so regenerating the template (new sizes, a new player) doesn't repeat it.
      // One note per value, so a value missing defaults across many templates is said once.
      val before = if (a == null) emptyMap() else old?.manifest?.contracts.orEmpty().filter { it.ref == a.contract }.maxByOrNull { it.minor }
        ?.let { valueGuarantees(it, a, old?.files?.get("blobs/${a.sha256}.rc")) }.orEmpty()
      if (status != "unchanged") values.filterValues { it == "document" }.keys.filter { before[it] != "document" }.sorted().forEach {
        note("`$it` is optional and its contract gives it no default: when an app leaves it out, the template draws its own built-in fallback")
      }
      // A risky feature is reviewed once, when it arrives: a new template that has one, or a changed one that gains one.
      val featuresAdded = (b.features - a?.features.orEmpty().toSet()).sorted()
      if (featuresAdded.isNotEmpty()) {
        note("now uses ${featuresAdded.joinToString()} (risky features): only apps that allow them play it, the rest get another design")
      }
      if (a != null && b.requiresMinor > a.requiresMinor) {
        note("now needs contract minor ${b.requiresMinor} (was ${a.requiresMinor}): apps still on an older minor get another design")
      }
      val newDesign = new.manifest.design(design)
      val baseId = if (status == "added" && newDesign != null) baseDesignOf(newDesign, new.manifest, old?.manifest) else null
      val baseTemplate = if (baseId != null) old?.manifest?.templates?.firstOrNull { it.designId == baseId && it.target == target } else null
      TemplateReport(
        k.first, k.second,
        status = status,
        readsAdded = (b.reads - a?.reads.orEmpty().toSet()).sorted(),
        readsRemoved = (a?.reads.orEmpty() - b.reads.toSet()).sorted(),
        emitsAdded = (b.emits - a?.emits.orEmpty().toSet()).sorted(),
        emitsRemoved = (a?.emits.orEmpty() - b.emits.toSet()).sorted(),
        requiresMinor = b.requiresMinor, previousRequiresMinor = a?.requiresMinor,
        bytes = b.bytes, previousBytes = a?.bytes,
        values = values,
        notes = notes,
        features = b.features.sorted(),
        featuresAdded = featuresAdded,
        baseDesign = baseId,
        baseBytes = baseTemplate?.bytes,
      )
    }
  }

  private val JSON = kotlinx.serialization.json.Json { encodeDefaults = true }

  private fun time(ms: Long?): String = ms?.let { @OptIn(kotlin.time.ExperimentalTime::class) kotlin.time.Instant.fromEpochMilliseconds(it).toString() } ?: "open"

  private fun shortTime(ms: Long?): String {
    if (ms == null) return "open"
    val iso = time(ms)
    return if (iso.endsWith("T00:00:00Z")) iso.removeSuffix("T00:00:00Z") else iso
  }

  /**
   * The design [design] is a variant of, for diffing a newly added seasonal, experimental or
   * forked variant against what it replaces: explicit [ee.schimke.livery.protocol.Design.forkedFrom]
   * first, else (for a non-automatic design targeted by a season or experiment) the automatic
   * `default`-variant design of the same contract and audience.
   */
  fun baseDesignOf(
    design: ee.schimke.livery.protocol.Design,
    after: Manifest,
    before: Manifest? = null,
  ): String? {
    design.forkedFrom?.takeIf { it != design.id }?.let { forked ->
      if (before?.design(forked) != null || after.design(forked) != null) return forked
    }
    if (!design.automatic) {
      val targeted = after.experiments.any { e ->
        e.arms.any { it.designs[design.contract] == design.id || it.variants[design.contract] == design.variant }
      }
      if (targeted) {
        val pool = (before?.designs.orEmpty() + after.designs).distinctBy { it.id }
          .filter { it.contract == design.contract && it.automatic && !it.revoked && it.id != design.id && it.variant == ee.schimke.livery.protocol.Design.DEFAULT_VARIANT }
        pool.firstOrNull { it.audience == design.audience }?.let { return it.id }
        pool.firstOrNull { it.audience.isEmpty() }?.let { return it.id }
        pool.firstOrNull()?.let { return it.id }
      }
    }
    return null
  }

  /**
   * Whether [design] is `active` (all users), `partial` (narrowed by a filter or schedule) or
   * `inactive` at [nowEpochMs], with human-readable filter descriptions.
   */
  fun availabilityOf(
    design: ee.schimke.livery.protocol.Design,
    manifest: Manifest,
    seasons: Set<String> = emptySet(),
    nowEpochMs: Long,
  ): DesignAvailability {
    if (design.revoked) return DesignAvailability("inactive", listOf("revoked"))
    val designFilters = buildList {
      if (design.audience.isNotEmpty()) {
        add("audience: " + design.audience.joinToString(" | ") { a -> a.match.entries.sortedBy { it.key }.joinToString(", ") { "${it.key}=${it.value}" } })
      }
      if (design.tags.isNotEmpty()) {
        add("tags: " + design.tags.entries.sortedBy { it.key }.joinToString(", ") { "${it.key}=${it.value}" })
      }
      if (design.install != ee.schimke.livery.protocol.InstallPolicy.Always) {
        add("install: ${design.install}")
      }
    }
    val liveTemplates = manifest.templatesFor(design.id).filter { !it.revoked }
    val requiredFeatures = if (liveTemplates.isNotEmpty() && liveTemplates.all { it.features.isNotEmpty() }) {
      liveTemplates.map { it.features.toSet() }.reduce { a, b -> a.intersect(b) }.sorted()
    } else emptyList()
    val featureFilters = if (requiredFeatures.isNotEmpty()) listOf("features: ${requiredFeatures.joinToString()}") else emptyList()

    fun formatConditions(c: ee.schimke.livery.protocol.Conditions): List<String> = buildList {
      if (c.platforms.isNotEmpty()) add("platforms: ${c.platforms.sorted().joinToString()}")
      if (c.locales.isNotEmpty()) add("locales: ${c.locales.sorted().joinToString()}")
      if (c.minAppVersion != null || c.maxAppVersion != null) add("appVersion: ${c.minAppVersion ?: ""}..${c.maxAppVersion ?: ""}")
      if (c.segments.isNotEmpty()) add("segments: ${c.segments.sorted().joinToString()}")
      if (c.excludeSegments.isNotEmpty()) add("exclude: ${c.excludeSegments.sorted().joinToString()}")
    }

    fun window(start: Long?, end: Long?): String? =
      if (start == null && end == null) null else "${shortTime(start)}..${shortTime(end)}"

    if (!design.automatic) {
      val refs = manifest.experiments.filter { e ->
        e.arms.any { it.designs[design.contract] == design.id || it.variants[design.contract] == design.variant }
      }
      val places = manifest.placements.filter { it.template.designId == design.id }
      if (refs.isEmpty() && places.isEmpty()) {
        return DesignAvailability("inactive", listOf("manual only (automatic=false)") + designFilters + featureFilters)
      }
      val activeReasons = mutableListOf<String>()
      val inactiveReasons = mutableListOf<String>()
      var narrowedByRule = false
      for (e in refs) {
        val kind = if (e.id in seasons) "season" else "experiment"
        val start = e.startEpochMs
        val end = e.endEpochMs
        val started = start == null || nowEpochMs >= start
        val ended = end != null && nowEpochMs >= end
        val weighted = e.arms.filter { it.weight > 0 }
        val totalWeight = weighted.sumOf { it.weight.toLong() }
        val armWeight = weighted.filter {
          it.designs[design.contract] == design.id || it.variants[design.contract] == design.variant
        }.sumOf { it.weight.toLong() }
        val running = started && !ended && e.allocationBasisPoints > 0 && armWeight > 0
        val win = window(start, end)
        val conds = formatConditions(e.conditions)
        val details = buildList {
          win?.let { w ->
            when {
              !started -> add("scheduled $w")
              ended -> add("ended $w")
              else -> add(w)
            }
          }
          if (e.allocationBasisPoints == 0) add("0% allocation")
          else if (e.allocationBasisPoints < 10_000) add("${e.allocationBasisPoints / 100.0}%")
          if (totalWeight > 0 && armWeight < totalWeight) add("arm ${armWeight * 100 / totalWeight}%")
          addAll(conds)
        }
        val label = "$kind ${e.id}" + if (details.isEmpty()) "" else ": ${details.joinToString(", ")}"
        if (running) {
          activeReasons += label
          if (win != null || e.allocationBasisPoints < 10_000 || e.arms.size > 1 || conds.isNotEmpty()) narrowedByRule = true
        } else {
          inactiveReasons += label
        }
      }
      for (p in places) {
        val start = p.startEpochMs
        val end = p.endEpochMs
        val started = start == null || nowEpochMs >= start
        val ended = end != null && nowEpochMs >= end
        val armRef = p.arm
        var armRunning = true
        val armDetails = buildList {
          if (armRef != null) {
            val exp = manifest.experiments.firstOrNull { it.id == armRef.experiment }
            if (exp == null) {
              armRunning = false
              add("unknown experiment ${armRef.experiment}")
            } else {
              val expStart = exp.startEpochMs
              val expEnd = exp.endEpochMs
              val expStarted = expStart == null || nowEpochMs >= expStart
              val expEnded = expEnd != null && nowEpochMs >= expEnd
              val armWeight = exp.arms.firstOrNull { it.id == armRef.arm }?.weight ?: 0
              armRunning = expStarted && !expEnded && exp.allocationBasisPoints > 0 && armWeight > 0
              val expParts = buildList {
                window(expStart, expEnd)?.let { w -> add(if (!expStarted) "scheduled $w" else if (expEnded) "ended $w" else w) }
                if (exp.allocationBasisPoints == 0) add("0% allocation")
                else if (exp.allocationBasisPoints < 10_000) add("${exp.allocationBasisPoints / 100.0}%")
                if (armWeight <= 0) add("0 weight")
                addAll(formatConditions(exp.conditions))
              }
              add("arm ${armRef.experiment}/${armRef.arm}" + if (expParts.isEmpty()) "" else " (${expParts.joinToString(", ")})")
            }
          }
        }
        val running = started && !ended && armRunning
        val win = window(start, end)
        val conds = formatConditions(p.conditions)
        val details = buildList {
          win?.let { w -> add(if (!started) "scheduled $w" else if (ended) "ended $w" else w) }
          addAll(armDetails)
          addAll(conds)
        }
        val label = "placement ${p.placement}" + if (details.isEmpty()) "" else ": ${details.joinToString(", ")}"
        if (running) { activeReasons += label; narrowedByRule = true } else inactiveReasons += label
      }
      return if (activeReasons.isEmpty()) {
        DesignAvailability("inactive", inactiveReasons + designFilters + featureFilters)
      } else {
        val allFilters = activeReasons + designFilters + featureFilters
        val state = if (narrowedByRule || designFilters.isNotEmpty() || featureFilters.isNotEmpty()) "partial" else "active"
        DesignAvailability(state, allFilters)
      }
    }

    val autoFilters = buildList {
      if (design.variant != ee.schimke.livery.protocol.Design.DEFAULT_VARIANT) add("variant: ${design.variant}")
      addAll(designFilters)
      addAll(featureFilters)
      // Note when a full-allocation unconditional season currently supersedes this design's contract.
      manifest.experiments.firstOrNull { e ->
        val start = e.startEpochMs
        val end = e.endEpochMs
        e.id in seasons &&
          e.allocationBasisPoints == 10_000 &&
          e.conditions == ee.schimke.livery.protocol.Conditions() &&
          (start == null || nowEpochMs >= start) &&
          (end == null || nowEpochMs < end) &&
          e.arms.any { arm ->
            (arm.designs[design.contract] != null && arm.designs[design.contract] != design.id) ||
              (arm.variants[design.contract] != null && arm.variants[design.contract] != design.variant &&
                manifest.designs.any { d -> d.contract == design.contract && d.variant == arm.variants[design.contract] && !d.revoked && d.audience == design.audience })
          }
      }?.let { s ->
        add("superseded during season ${s.id}" + (window(s.startEpochMs, s.endEpochMs)?.let { " ($it)" } ?: ""))
      }
    }
    return if (autoFilters.isEmpty()) DesignAvailability("active") else DesignAvailability("partial", autoFilters)
  }

  /** The top-level fields that differ, as `field: old -> new`. */
  private fun <T> fieldChanges(serializer: kotlinx.serialization.KSerializer<T>, a: T, b: T, skip: Set<String> = emptySet()): List<String> {
    val x = JSON.encodeToJsonElement(serializer, a) as kotlinx.serialization.json.JsonObject
    val y = JSON.encodeToJsonElement(serializer, b) as kotlinx.serialization.json.JsonObject
    return (x.keys + y.keys).filter { it !in skip && x[it] != y[it] }.sorted().map { "$it: ${x[it] ?: "-"} -> ${y[it] ?: "-"}" }
  }

  private fun experimentReports(old: CatalogBuilder.Output?, new: CatalogBuilder.Output, warnings: MutableList<String>): List<RuleReport> {
    val before = old?.manifest?.experiments.orEmpty().associateBy { it.id }
    val after = new.manifest.experiments.associateBy { it.id }
    fun kind(id: String) = if (id in new.seasons || old?.seasons.orEmpty().contains(id)) "season" else "experiment"
    fun summary(e: ee.schimke.livery.protocol.Experiment): List<String> = buildList {
      add("runs ${time(e.startEpochMs)} to ${time(e.endEpochMs)}")
      if (kind(e.id) == "experiment") add("allocation ${e.allocationBasisPoints / 100.0}%")
      for (arm in e.arms) {
        val parts = buildList {
          if (arm.designs.isNotEmpty()) add(arm.designs.entries.joinToString { "${it.key} -> ${it.value}" })
          if (arm.variants.isNotEmpty()) add(arm.variants.entries.joinToString { "${it.key} -> variant ${it.value}" })
          arm.theme?.let { add("theme -> $it") }
        }
        add("arm ${arm.id} (weight ${arm.weight})" + if (parts.isEmpty()) "" else ": ${parts.joinToString("; ")}")
      }
      if (e.conditions != ee.schimke.livery.protocol.Conditions()) add("conditions ${JSON.encodeToJsonElement(ee.schimke.livery.protocol.Conditions.serializer(), e.conditions)}")
    }
    return (before.keys + after.keys).sorted().mapNotNull { id ->
      val a = before[id]
      val b = after[id]
      val k = kind(id)
      when {
        a == null -> RuleReport(id, k, "added", summary(b!!))
        b == null -> {
          warnings += "$k $id: removed; its users go back to the usual designs and rules"
          RuleReport(id, k, "removed")
        }
        a == b -> null
        else -> {
          if (k == "experiment") {
            if (b.allocationBasisPoints < a.allocationBasisPoints) warnings += "experiment $id: allocation lowered (${a.allocationBasisPoints} -> ${b.allocationBasisPoints} basis points); some enrolled users leave the test"
            val wa = a.arms.associate { it.id to it.weight }
            val wb = b.arms.associate { it.id to it.weight }
            if (wa != wb) warnings += "experiment $id: arms or weights changed ($wa -> $wb); users already enrolled can move between arms, so analyse it as a new test, or start one under a new id"
          }
          RuleReport(id, k, "changed", fieldChanges(ee.schimke.livery.protocol.Experiment.serializer(), a, b))
        }
      }
    }
  }

  private fun designReports(old: Manifest?, new: Manifest): List<RuleReport> {
    val before = old?.designs.orEmpty().associateBy { it.id }
    val after = new.designs.associateBy { it.id }
    return (before.keys + after.keys).sorted().mapNotNull { id ->
      val a = before[id]
      val b = after[id]
      when {
        a == null -> RuleReport(id, b!!.contract, "added", listOf("${b.install}: ${b.title}"))
        b == null -> RuleReport(id, a.contract, "removed")
        // Previews are rebuilt each time; they are pictures of the templates, reviewed there.
        else -> fieldChanges(ee.schimke.livery.protocol.Design.serializer(), a, b, skip = setOf("previews")).takeIf { it.isNotEmpty() }?.let { RuleReport(id, b.contract, "changed", it) }
      }
    }
  }

  private fun placementReports(old: Manifest?, new: Manifest): List<RuleReport> {
    val before = old?.placements.orEmpty().associateBy { it.id }
    val after = new.placements.associateBy { it.id }
    return (before.keys + after.keys).sorted().mapNotNull { id ->
      val a = before[id]
      val b = after[id]
      when {
        a == null -> RuleReport(id, b!!.placement, "added", listOf(
          "draws ${b.template.designId ?: b.template.sha256} at priority ${b.priority}, ${time(b.startEpochMs)} to ${time(b.endEpochMs)}",
        ) + listOfNotNull(
          b.frequency?.let { "at most ${it.maxImpressions} per ${it.perSeconds}s" },
          b.rollout?.let { "rollout ${it.experiment}/${it.arm} ${it.fromBasisPoints}..${it.toBasisPoints}" },
          b.arm?.let { "only for ${it.experiment} arm ${it.arm}" },
          b.presentation.takeIf { it != ee.schimke.livery.protocol.Presentation.Inline }?.let { "shown as ${it.name.lowercase()}" },
        ))
        b == null -> RuleReport(id, a.placement, "removed")
        a == b -> null
        else -> RuleReport(id, b.placement, "changed", fieldChanges(ee.schimke.livery.protocol.PlacementRule.serializer(), a, b))
      }
    }
  }

  private fun askReports(old: Manifest?, new: Manifest): List<RuleReport> {
    val before = old?.asks.orEmpty().associateBy { it.id }
    val after = new.asks.associateBy { it.id }
    return (before.keys + after.keys).sorted().mapNotNull { id ->
      val a = before[id]
      val b = after[id]
      when {
        a == null -> RuleReport(id, b!!.placement, "added", listOf(
          "asks the app's server at priority ${b.priority}, ${time(b.startEpochMs)} to ${time(b.endEpochMs)}",
          "an answer holds for ${b.ttlSeconds}s" + b.everySeconds?.let { ", asked again every ${it}s while a card is on screen" }.orEmpty(),
        ) + listOfNotNull(
          b.frequency?.let { "at most ${it.maxImpressions} per ${it.perSeconds}s" },
          b.answerFrequency?.let { "each card at most ${it.maxImpressions} per ${it.perSeconds}s" },
          b.rollout?.let { "rollout ${it.experiment}/${it.arm} ${it.fromBasisPoints}..${it.toBasisPoints}" },
          b.arm?.let { "only for ${it.experiment} arm ${it.arm}" },
        ))
        b == null -> RuleReport(id, a.placement, "removed")
        a == b -> null
        else -> RuleReport(id, b.placement, "changed", fieldChanges(ee.schimke.livery.protocol.AskRule.serializer(), a, b))
      }
    }
  }

  /** Who guarantees each value [t] reads (see [TemplateReport.values]). */
  private fun valueGuarantees(c: Contract, t: TemplateEntry, bytes: ByteString?): Map<String, String> {
    val reads = (t.reads + (bytes?.let { TemplateInspector.facts(it)?.declaredReads }.orEmpty())).distinct().sorted()
    return reads.associateWith { name ->
      val spec = ContractEvolution.specOf(c, name)
      when {
        spec == null -> when {
          name.startsWith("theme.") -> "theme"
          // Bound with its list, so it reads the document's default (normally 0) when the list is missing.
          c.lists.keys.any { name == "$it.count" } -> "list"
          else -> "unknown"
        }
        spec.role != null -> "theme"
        spec.required -> "required"
        spec.default != null -> "default"
        else -> "document"
      }
    }
  }

  private fun describe(t: TemplateEntry): String = buildString {
    append(t.target.surface)
    if (t.target.profiles.isNotEmpty()) append(" [").append(t.target.profiles.joinToString(",")).append(']')
    t.target.container?.let { append('/').append(it) }
    val s = t.target.size
    if (listOf(s.minWidthDp, s.maxWidthDp, s.minHeightDp, s.maxHeightDp).any { it != null }) {
      append(" ${s.minWidthDp ?: 0}-${s.maxWidthDp ?: "max"}x${s.minHeightDp ?: 0}-${s.maxHeightDp ?: "max"}dp")
    }
    if (t.target.theme != "host") append(" ").append(t.target.theme)
    append(" L").append(t.target.rcApiLevel)
  }

  /** The report as people read it in a terminal or a CI log. */
  fun text(r: Report): String = buildString {
    appendLine("livery check against ${short(r.against)}: ${if (r.ok) "compatible: nothing breaks for existing apps" else "NOT compatible: ${plural(r.problems.size, "problem")} to fix"}")
    r.downloads?.let { appendLine(it.summary()); appendLine("Largest blobs: " + it.largest.joinToString()) }
    if (r.contracts.isNotEmpty()) appendLine("\ncontracts")
    for (c in r.contracts) {
      appendLine("  ${c.contract} ${c.fromMinor ?: "-"} -> ${c.toMinor ?: "-"}${if (c.breaking) "  BREAKING" else ""}")
      c.changes.forEach { appendLine("    $it") }
    }
    val changed = r.templates.filter { it.status != "unchanged" }
    if (changed.isNotEmpty()) appendLine("\ntemplates")
    for (t in changed) {
      appendLine("  ${t.status.padEnd(9)} ${t.design} ${t.target}")
      fun line(label: String, v: List<String>) { if (v.isNotEmpty()) appendLine("      $label ${v.joinToString(", ")}") }
      line("reads +", t.readsAdded); line("reads -", t.readsRemoved); line("emits +", t.emitsAdded); line("emits -", t.emitsRemoved)
      if (t.status != "removed") {
        appendLine("      requires minor ${t.requiresMinor}${t.previousRequiresMinor?.takeIf { it != t.requiresMinor }?.let { " (was $it)" } ?: ""}, ${t.bytes} bytes${t.previousBytes?.takeIf { it != t.bytes }?.let { " (was $it)" } ?: ""}${if (t.features.isEmpty()) "" else ", uses ${t.features.joinToString()}"}")
        t.values.entries.groupBy({ it.value }, { it.key }).entries.sortedBy { it.key }.forEach { (k, v) -> appendLine("      $k: ${v.joinToString(", ")}") }
      }
    }
    val same = r.templates.count { it.status == "unchanged" }
    if (same > 0) appendLine("\n  $same template(s) unchanged")
    for ((title, rules) in listOf("designs" to r.designs, "experiments and seasons" to r.experiments, "themes" to r.themes, "placement rules" to r.placements)) {
      if (rules.isEmpty()) continue
      appendLine("\n$title")
      for (x in rules) {
        appendLine("  ${x.status.padEnd(9)} ${x.kind} ${x.id}")
        x.changes.forEach { appendLine("      $it") }
      }
    }
    if (r.warnings.isNotEmpty()) { appendLine("\nwarnings"); r.warnings.forEach { appendLine("  - $it") } }
    if (r.problems.isNotEmpty()) { appendLine("\nproblems"); r.problems.forEach { appendLine("  - $it") } }
  }

  /**
   * Images of one design for the review, drawn by a tool with a renderer (`livery review`): each
   * contract example before and after the change, as the paths or URLs the comment shows.
   */
  data class DesignPreview(
    val design: String,
    /** The template drawn, as the report describes its target. */
    val target: String,
    val widthDp: Int,
    val heightDp: Int,
    val shots: List<Shot>,
    /** Why nothing could be drawn, when nothing was. */
    val failure: String? = null,
    /** Drawn as tall as each example's content, from [widthDp] wide, as its slot lays it out: [heightDp] is its authored height. */
    val fitsContent: Boolean = false,
    /** When [design] is a newly added variant, the base design drawn in the `before` row. */
    val baseDesign: String? = null,
    /** Whether [design] is `active`, `partial` (with filters) or `inactive`. */
    val availability: DesignAvailability? = null,
    /** Optional animated GIF URL/path for [animatedExample], when animation capture was enabled and motion was found. */
    val animated: String? = null,
    val animatedExample: String? = null,
    /** What the app that draws [shots] needs that those of [older] don't have (`minor 3, experimental`); null when every app gets this template. */
    val needs: String? = null,
    /** What older apps are given at the same place, one picture each. */
    val older: List<Older> = emptyList(),
    /** How many more kinds of older app there are, none of them drawn. */
    val olderNotDrawn: Int = 0,
    /** Nothing of the design's own changed, only something it reads (a contract): its pictures are shown only if they differ. */
    val indirect: Boolean = false,
  ) {
    data class Shot(val example: String, val before: String?, val after: String?, val unchanged: Boolean = false)

    /**
     * The template an app that has only [needs] is given, drawn with one [example]; [before] only
     * when it drew differently. [asBefore]: it drew what the `before` picture of that example shows,
     * so it has none of its own for that; with no [after] either, it still does.
     * With a [before] alone, it now gets what the newest apps do.
     */
    data class Older(
      val needs: String,
      val example: String,
      val before: String? = null,
      val after: String? = null,
      val unchanged: Boolean = false,
      val asBefore: Boolean = false,
      val failure: String? = null,
    )

    /** Whether there is nothing to look at: [indirect], and every picture is the same. */
    val drawsTheSame: Boolean get() = indirect && failure == null && shots.isNotEmpty() && shots.all { it.unchanged } && older.all { it.unchanged }
  }

  /**
   * [r] for a catalog that admits no new risky features (`livery check --deny-new-features`): a
   * template that gains one, a reviewer note otherwise, is a problem.
   */
  fun denyNewFeatures(r: Report): Report = r.copy(
    problems = r.problems + r.templates.filter { it.featuresAdded.isNotEmpty() }
      .map { "${it.design} ${it.target}: gains ${it.featuresAdded.joinToString()} (--deny-new-features)" },
  )

  /**
   * The report for a pull request comment or a CI job summary, written for a reviewer with ten
   * seconds. The first line is the verdict and what to do; then only what needs a decision (a
   * problem to fix, or something this change newly does that is worth a look), each said once per
   * message with the designs it touches; counts, not lists; a table of the designs that changed.
   * Everything long (every template, any more than a few items) is in a collapsed section.
   * [previews] adds before and after images.
   */
  fun markdown(r: Report, previews: List<DesignPreview> = emptyList()): String = buildString {
    val against = short(r.against)
    val changed = r.templates.filter { it.status != "unchanged" }
    val byDesign = r.templates.groupBy { it.design }
    val touched = changed.map { it.design }.distinct()
    if (r.ok) appendLine("### Compatible with `$against`: nothing breaks for existing apps")
    else appendLine("### Not compatible with `$against`: ${plural(r.problems.size, "problem")} to fix")
    appendLine()
    summary(r, changed, byDesign.size, touched)?.let { appendLine(it); appendLine() }
    if (r.problems.isNotEmpty()) {
      appendLine("**Fix before merging**")
      r.problems.take(MAX_ITEMS).forEach { appendLine("- ${it.replace("\n", " ")}") }
      if (r.problems.size > MAX_ITEMS) appendMore(r.problems.drop(MAX_ITEMS).map { it.replace("\n", " ") }, "more problems")
      appendLine()
    }
    // Template notes are said once per message with the designs they touch; anything else a
    // reviewer should see (an experiment's weights, a base that doesn't build) is listed as it is.
    val templateWarnings = r.templates.flatMap { t -> t.notes.map { "${t.design} ${t.target}: $it" } }.toSet()
    val grouped = r.templates.flatMap { t -> t.notes.map { it to t.design } }.groupBy({ it.first }, { it.second })
    val other = r.warnings.filter { it !in templateWarnings }
    val reviewItems = other.map { it.replace("\n", " ") } + grouped.map { (message, designs) ->
      val counts = designs.groupingBy { it }.eachCount().entries
      val named = counts.take(MAX_NAMED).joinToString(", ") { (d, n) -> "`$d`${if (n > 1) " ($n)" else ""}" }
      val rest = if (counts.size > MAX_NAMED) " and ${counts.size - MAX_NAMED} more designs" else ""
      "${message.replace("|", "\\|")}. In ${plural(designs.size, "template")}: $named$rest"
    }
    if (reviewItems.isNotEmpty()) {
      appendLine("**Worth a look**")
      reviewItems.take(MAX_ITEMS).forEach { appendLine("- $it") }
      if (reviewItems.size > MAX_ITEMS) appendMore(reviewItems.drop(MAX_ITEMS), "more")
      appendLine()
    }
    val contracts = r.contracts.filter { it.changes.isNotEmpty() || it.fromMinor != it.toMinor }
    if (contracts.isNotEmpty()) {
      appendLine("**Contracts** (the data a design may read and the actions it may send)")
      for (c in contracts) {
        val steps = c.changes.map { it.removePrefix("compatible: ").removePrefix("breaking: ") }
        val what = steps.take(3).joinToString("; ") + if (steps.size > 3) "; and ${steps.size - 3} more" else ""
        appendLine("- `${c.contract}`${if (c.fromMinor != c.toMinor) " minor ${c.fromMinor ?: "-"} -> ${c.toMinor ?: "-"}" else ""}${if (c.breaking) " **breaking**" else ""}: $what")
      }
      appendLine()
    }
    if (touched.isNotEmpty()) designTable(touched, byDesign, r.availability)
    if (previews.isNotEmpty()) {
      appendLine("**Previews** (the contract's examples)")
      appendLine()
      if (previews.any { it.older.isNotEmpty() }) {
        appendLine("_Drawn as the newest apps show it. What older apps are given instead has one picture, or is the `before`._")
        appendLine()
      }
      for (p in previews.filterNot { it.drawsTheSame }) {
        val avail = p.availability ?: r.availability[p.design]
        val heading = buildList {
          add("`${p.design}`")
          p.baseDesign?.let { add("variant of `$it`") }
          avail?.let { add(it.summary()) }
          add("${p.target} at " + if (p.fitsContent) "${p.widthDp} dp wide, as tall as its content" else "${p.widthDp}×${p.heightDp} dp")
        }.joinToString(" · ")
        appendLine(heading)
        appendLine()
        if (p.failure != null || p.shots.isEmpty()) { appendLine("_not drawn: ${p.failure ?: "no examples"}_"); appendLine(); continue }
        val same = p.shots.all { it.unchanged }
        appendLine("| | " + p.shots.joinToString(" | ") { it.example } + " |")
        appendLine("|---|" + p.shots.joinToString("") { "---|" })
        fun img(src: String?) = src?.let { "<img src=\"$it\" width=\"${(p.widthDp * PREVIEW_SCALE).coerceAtMost(PREVIEW_MAX)}\">" } ?: "–"
        // Said only when apps differ in what they get: `after<br>newest apps (minor 3)`.
        val newest = p.needs?.let { "<br>newest apps ($it)" }.orEmpty()
        if (same) {
          appendLine("| unchanged$newest | " + p.shots.joinToString(" | ") { img(it.after) } + " |")
        } else {
          val beforeLabel = p.baseDesign?.let { "base (`$it`)" } ?: "before"
          if (p.shots.any { it.before != null }) {
            // Most often an older app keeps what everyone had: said here, not drawn again.
            val still = p.older.filter { it.asBefore && it.after == null }.takeIf { it.isNotEmpty() }?.let { o -> "<br>still in older apps (${o.joinToString("; ") { it.needs }})" }.orEmpty()
            appendLine("| $beforeLabel$still | " + p.shots.joinToString(" | ") { img(it.before) } + " |")
          }
          appendLine("| after$newest | " + p.shots.joinToString(" | ") { img(it.after) } + " |")
        }
        // One picture each, under the example it shows, to compare with the newest above it.
        for (o in p.older.filterNot { it.asBefore && it.after == null }) {
          fun row(label: String, cell: String) =
            appendLine("| $label<br>older apps (${o.needs}) | " + p.shots.joinToString(" | ") { if (it.example == o.example) cell else "" } + " |")
          when {
            o.failure != null -> row("not drawn", "_${o.failure.replace("|", "\\|").replace("\n", " ")}_")
            o.unchanged -> row("unchanged", img(o.after))
            else -> {
              if (o.before != null) row(if (o.after == null) "before, now as the newest" else "before", img(o.before))
              if (o.after != null) row(if (o.before != null || o.asBefore) "after" else "new", img(o.after))
            }
          }
        }
        if (p.olderNotDrawn > 0) {
          appendLine()
          appendLine("_${plural(p.olderNotDrawn, "more template")} for older apps, not drawn._")
        }
        if (p.animated != null) {
          appendLine()
          appendLine("**Animated** (`${p.animatedExample ?: p.shots.first().example}`): ${img(p.animated)}")
        }
        appendLine()
      }
      previews.filter { it.drawsTheSame }.takeIf { it.isNotEmpty() }?.let { same ->
        appendLine("_Drawn and the same as before: ${same.joinToString { "`${it.design}`" }}._")
        appendLine()
      }
    }
    for ((title, rules) in listOf("Designs changed" to r.designs, "Experiments and seasons changed" to r.experiments, "Themes changed" to r.themes, "Placement rules changed" to r.placements)) {
      if (rules.isEmpty()) continue
      appendLine("**$title**")
      for (x in rules) {
        appendLine("- ${x.status} ${x.kind} `${x.id}`")
        x.changes.forEach { appendLine("  - ${it.replace("|", "\\|")}") }
      }
      appendLine()
    }
    r.downloads?.takeIf {
      it.updateBytes != 0L || changed.isNotEmpty() || r.designs.isNotEmpty() || r.themes.isNotEmpty() || !r.ok
    }?.let {
      appendLine("<details><summary>${it.summary()}</summary>")
      appendLine()
      it.largest.forEach { blob -> appendLine("- $blob") }
      appendLine()
      appendLine("</details>")
      appendLine()
    }
    if (changed.isNotEmpty()) {
      appendLine("<details><summary>Every changed template (${changed.size})</summary>")
      appendLine()
      appendLine("_A target is the surface, then its size range in dp (width x height), then `L` and the Remote Compose API level._")
      appendLine()
      for ((design, ts) in changed.groupBy { it.design }) {
        for ((status, group) in ts.groupBy { it.status }) {
          val list = group.joinToString(", ") { t ->
            val bytes = if (t.status == "removed") "" else " ${kb(t.bytes)}" + (t.previousBytes?.takeIf { it != t.bytes }?.let { " (was ${kb(it)})" } ?: "")
            "${t.target}$bytes"
          }
          appendLine("- `$design` $status: $list")
        }
      }
      appendLine()
      appendLine("</details>")
      appendLine()
    }
  }

  /** The table of the designs this change touches; columns that would be empty are left out. */
  private fun StringBuilder.designTable(
    touched: List<String>,
    byDesign: Map<String, List<TemplateReport>>,
    availability: Map<String, DesignAvailability> = emptyMap(),
  ) {
    class Row(val design: String, val availability: String, val changes: String, val size: String, val reads: String, val emits: String, val minor: String)
    val rows = touched.map { design ->
      val ts = byDesign.getValue(design)
      val live = ts.filter { it.status != "removed" }
      val baseId = ts.firstNotNullOfOrNull { it.baseDesign }
      val designLabel = if (baseId != null) "`$design` (variant of `$baseId`)" else "`$design`"
      val avail = availability[design]?.summary()?.replace("|", "\\|").orEmpty()
      val statuses = ts.filter { it.status != "unchanged" }.groupingBy { it.status }.eachCount().entries
        .sortedBy { STATUS_ORDER.indexOf(it.key) }.joinToString(", ") { (s, n) -> "$n $s" }
      val size = range(live.map { it.bytes }).let { now ->
        val was = range(ts.filter { it.status != "added" }.mapNotNull { it.previousBytes })
        val base = if (was == null) range(ts.mapNotNull { it.baseBytes }) else null
        when {
          now == null -> was?.let { "was $it" } ?: ""
          was != null && was != now -> "$now (was $was, ${percent(ts)})"
          base != null && base != now -> "$now (base $base, ${percentAgainstBase(ts)})"
          else -> now
        }
      }
      fun delta(add: (TemplateReport) -> List<String>, remove: (TemplateReport) -> List<String>) =
        (ts.flatMap(add).distinct().map { "+`$it`" } + ts.flatMap(remove).distinct().map { "-`$it`" }).joinToString(" ")
      val minors = live.map { it.requiresMinor }.distinct().sorted()
      val wasMinors = ts.mapNotNull { it.previousRequiresMinor }.distinct().sorted()
      val minor = if (wasMinors.isNotEmpty() && wasMinors != minors) "${minors.joinToString("/")} (was ${wasMinors.joinToString("/")})" else ""
      Row(designLabel, avail, statuses, size, delta({ it.readsAdded }, { it.readsRemoved }), delta({ it.emitsAdded }, { it.emitsRemoved }), minor)
    }
    val cols = buildList<Triple<String, String, (Row) -> String>> {
      add(Triple("Design", "", { it.design }))
      add(Triple("Templates", "Templates = one per screen size or surface, with what happened to them", { it.changes }))
      add(Triple("Size", "Size = the compiled file, with the previous or base size in brackets", { it.size }))
      if (rows.any { it.availability.isNotEmpty() }) add(Triple("Availability", "Availability = whether the design is active, partially active (with its filter) or inactive", { it.availability }))
      if (rows.any { it.reads.isNotEmpty() }) add(Triple("Reads", "Reads = data fields now read (+) or no longer read (-)", { it.reads }))
      if (rows.any { it.emits.isNotEmpty() }) add(Triple("Sends", "Sends = actions the design may send, added (+) or removed (-)", { it.emits }))
      if (rows.any { it.minor.isNotEmpty() }) add(Triple("Needs", "Needs = the contract minor an app must support", { it.minor }))
    }
    val table = buildString {
      appendLine("| " + cols.joinToString(" | ") { it.first } + " |")
      appendLine("|" + cols.joinToString("") { "---|" })
      rows.forEach { row -> appendLine("| " + cols.joinToString(" | ") { it.third(row) } + " |") }
      appendLine()
      appendLine("_" + cols.map { it.second }.filter { it.isNotEmpty() }.joinToString(" · ") + "_")
    }
    if (rows.size > MAX_ROWS) {
      appendLine("<details><summary>Changed designs (${rows.size})</summary>")
      appendLine()
      appendLine(table)
      appendLine("</details>")
    } else {
      appendLine(table)
    }
    appendLine()
  }

  private fun StringBuilder.appendMore(items: List<String>, label: String) {
    appendLine("<details><summary>${items.size} $label</summary>")
    appendLine()
    items.forEach { appendLine("- $it") }
    appendLine()
    appendLine("</details>")
  }

  /** One line of counts: what was compared, and how much of it this change touched. */
  private fun summary(r: Report, changed: List<TemplateReport>, designs: Int, touched: List<String>): String? {
    val total = r.templates.size
    val rules = listOf(Triple(r.designs, "design", "designs"), Triple(r.experiments, "experiment or season", "experiments or seasons"),
      Triple(r.themes, "theme", "themes"), Triple(r.placements, "placement rule", "placement rules"))
      .filter { it.first.isNotEmpty() }.map { (x, one, many) -> "${x.size} ${if (x.size == 1) one else many}" }
    val parts = buildList {
      if (total > 0) {
        val counts = changed.groupingBy { it.status }.eachCount().entries.sortedBy { STATUS_ORDER.indexOf(it.key) }
          .map { (s, n) -> "$n $s" }
        add("${plural(designs, "design")}, ${plural(total, "template")}: " + if (counts.isEmpty()) "none changed" else counts.joinToString(", ") +
          (total - changed.size).takeIf { it > 0 }?.let { ", $it unchanged" }.orEmpty())
      }
      if (rules.isNotEmpty()) add(rules.joinToString(", ") + " changed")
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
  }

  private fun short(ref: String) = ref.takeUnless { HASH.matches(it) } ?: ref.take(7)

  private fun plural(n: Int, noun: String) = "$n $noun${if (n == 1) "" else "s"}"

  private fun kb(bytes: Long): String = if (bytes < 1000) "$bytes B" else "${(bytes + 50) / 1000}.${(bytes + 50) % 1000 / 100} KB"

  private fun range(bytes: List<Long>): String? {
    if (bytes.isEmpty()) return null
    val lo = bytes.min(); val hi = bytes.max()
    return if (lo == hi) kb(lo) else "${kb(lo).removeSuffix(" KB").removeSuffix(" B")}–${kb(hi)}"
  }

  /** The change in total size of a design's templates that existed before and after. */
  private fun percent(ts: List<TemplateReport>): String {
    val both = ts.filter { it.status == "changed" && it.previousBytes != null }
    val was = both.sumOf { it.previousBytes!! }.takeIf { it > 0 } ?: return ""
    val now = both.sumOf { it.bytes }
    val p = kotlin.math.floor((now - was) * 100.0 / was + 0.5).toLong()
    return if (p > 0) "+$p%" else if (p < 0) "−${-p}%" else "±0%"
  }

  /** The change in total size of an added variant's templates against their base design. */
  private fun percentAgainstBase(ts: List<TemplateReport>): String {
    val both = ts.filter { it.status == "added" && it.baseBytes != null }
    val was = both.sumOf { it.baseBytes!! }.takeIf { it > 0 } ?: return ""
    val now = both.sumOf { it.bytes }
    val p = kotlin.math.floor((now - was) * 100.0 / was + 0.5).toLong()
    return if (p > 0) "+$p%" else if (p < 0) "−${-p}%" else "±0%"
  }

  private val HASH = Regex("[0-9a-f]{40}|[0-9a-f]{64}")
  private val STATUS_ORDER = listOf("added", "changed", "removed", "unchanged")
  private const val MAX_ITEMS = 6
  private const val MAX_NAMED = 4
  private const val MAX_ROWS = 12
  private const val PREVIEW_SCALE = 1
  private const val PREVIEW_MAX = 280
}
