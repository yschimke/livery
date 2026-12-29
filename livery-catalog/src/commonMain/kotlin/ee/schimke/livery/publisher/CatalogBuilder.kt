package ee.schimke.livery.publisher

import okio.ByteString.Companion.encodeUtf8
import okio.ByteString
import okio.FileSystem
import okio.Path
import ee.schimke.livery.instantiate.TemplateInspector

import ee.schimke.livery.client.BindResult
import ee.schimke.livery.client.ContractBinder
import ee.schimke.livery.client.ActionGate
import ee.schimke.livery.protocol.ActionKinds
import ee.schimke.livery.protocol.Presentation
import ee.schimke.livery.protocol.ScreenValues
import ee.schimke.livery.client.ContractEvolution
import ee.schimke.livery.protocol.AskRule
import ee.schimke.livery.protocol.AssetEntry
import ee.schimke.livery.protocol.AssetKind
import ee.schimke.livery.protocol.Contract
import ee.schimke.livery.protocol.FontFace
import ee.schimke.livery.protocol.ImageProxy
import ee.schimke.livery.protocol.Design
import ee.schimke.livery.protocol.Experiment
import ee.schimke.livery.protocol.Manifest
import ee.schimke.livery.protocol.PlacementRule
import ee.schimke.livery.protocol.Preview
import ee.schimke.livery.protocol.Target
import ee.schimke.livery.protocol.TemplateEntry
import ee.schimke.livery.protocol.ThemePack
import ee.schimke.livery.protocol.ThemeRoles
import ee.schimke.livery.projection.Projector
import ee.schimke.livery.protocol.Projection
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Catalog settings, `catalog.json` at the root of a source tree:
 *
 * ```
 * catalog.json
 * contracts/<any>.json              Contract
 * designs/<designId>/design.json    Design (previews filled in from previews/)
 * designs/<designId>/<name>.rc      a values-free document, from any authoring tool
 * designs/<designId>/<name>.json    TemplateSpec: its target and tags
 * designs/<designId>/previews/<theme>[~<example>].png|webp
 * designs/<designId>/assets/<name>.png|webp|svg   images its templates need, named <name>
 * fonts/fonts.json                  FontFile list: the catalog's typefaces and their licences
 * placements/<any>.json             PlacementRule (local growth rules)
 * asks/<any>.json                   AskRule (placements the app's server may fill)
 * experiments/<any>.json            Experiment (A/B tests over designs and placements)
 * seasons/<any>.json                Season (a design for everyone while it runs), written as an experiment
 * themes/<any>.json                 ThemePack
 * projections/<any>.json            Projection (CEL from a kind of value an app hands over raw to a contract's data)
 * ```
 */
@Serializable
data class CatalogConfig(
  val catalog: String,
  val channel: String = "main",
  val ttlSeconds: Long = 3600,
  val expiresInDays: Long = 14,
  val minClient: Int = 0,
  /** How remote images in datasets are fetched (PROTOCOL.md §6.2); written into the manifest. */
  val imageProxy: ImageProxy? = null,
  /** What clients that don't know contract minors get (PROTOCOL.md §4.3). */
  val minorPolicy: MinorPolicy = MinorPolicy(),
  /**
   * Whether templates animate what their author didn't ask to animate. False, the default: the build gives every
   * component without an animation spec a disabled one ([TemplateProcessor.WithoutDefaultAnimations]), so a card whose
   * data changes lands at once instead of easing every change over AndroidX's 300 ms default, and players skip the
   * work those animations take. True keeps AndroidX's default for the whole catalog; a sidecar can say either.
   */
  val defaultAnimations: Boolean = false,
)

/**
 * Whether clients below protocol level 3, which ignore `requiresMinor`, may play templates that
 * need a newer contract minor than their app implements (PROTOCOL.md §4.3), for the whole catalog
 * ([default]) or per contract (`id@major` → mode):
 *
 * ```
 * "minorPolicy": { "default": "lenient", "contracts": { "cadence/headphone-controls@1": "strict" } }
 * ```
 */
@Serializable
data class MinorPolicy(
  val default: Mode = Mode.Lenient,
  val contracts: Map<String, Mode> = emptyMap(),
) {
  @Serializable
  enum class Mode {
    /** Older clients play them: an input their app doesn't fill draws its default; an unknown action does nothing. */
    @kotlinx.serialization.SerialName("lenient") Lenient,
    /** The manifest requires level 3, so older clients refuse it and keep the templates they had. */
    @kotlinx.serialization.SerialName("strict") Strict,
  }

  fun modeFor(contract: String): Mode = contracts[contract] ?: default
}

/** The sidecar beside each `.rc`: what it was built for. */
@Serializable
data class TemplateSpec(
  val target: Target,
  val tags: Map<String, String> = emptyMap(),
  /** Named values the document reads, if the authoring tool reported them. */
  val reads: List<String> = emptyList(),
  val emits: List<String> = emptyList(),
  /** Font families it names: a family in `fonts/fonts.json`, `google:<family>` or `system:<family>`. */
  val fonts: List<String> = emptyList(),
  /** Where the document came from (tool, design, revision, commit): copied to the manifest entry. */
  val source: Map<String, String> = emptyMap(),
  /** [CatalogConfig.defaultAnimations] for this template alone; unset, the catalog's. */
  val defaultAnimations: Boolean? = null,
)

/** One entry of `fonts/fonts.json`: a font file beside it and the face it provides. */
@Serializable
data class FontFile(
  val file: String,
  val family: String,
  val weight: Int = 400,
  val italic: Boolean = false,
  /** SPDX id, required: a catalog redistributes its fonts to every client. */
  val license: String,
)

/** Where the output is hosted, which decides how blobs are laid out and addressed. */
sealed interface Layout {
  /** `manifest.json`, `blobs/<sha>.rc`, `previews/<sha>.<ext>`: any static host or server channel. */
  data object Static : Layout
  /** Everything flat in one directory, addressed by the release's download URL. */
  data class GitHubRelease(val owner: String, val repo: String, val tag: String) : Layout {
    val downloadBase get() = "https://github.com/$owner/$repo/releases/download/$tag/"
  }
}

/** The protocol level that added resources (PROTOCOL.md §2.1). */
const val RESOURCES_LEVEL: Int = 2

/** The protocol level that added contract minors: a strict [MinorPolicy] requires it. */
const val MINORS_LEVEL: Int = 3

/** The protocol level that added experiments: a placement rule limited to an arm requires it. */
const val EXPERIMENTS_LEVEL: Int = 4

/** The protocol level that added secondary screens (PROTOCOL.md §8.2): `present` actions, screen rules. */
const val PRESENTATION_LEVEL: Int = 5

/** The protocol level that added designs that aren't automatic (PROTOCOL.md §5.2): an older client would pick them. */
const val AUTOMATIC_LEVEL: Int = 6

/** The protocol level that added `set` actions (PROTOCOL.md §7.1): an older client would drop every one. */
const val SET_LEVEL: Int = 7

/** The protocol level that gates templates on risky features (PROTOCOL.md §5.1): an older client would play a shader anywhere. */
const val FEATURES_LEVEL: Int = 8

/** The protocol level that added design audiences (PROTOCOL.md §2.3): an older client would pick a design made for one audience for everyone. */
const val AUDIENCE_LEVEL: Int = 9

/**
 * An experiment id (PROTOCOL.md §8.1): used unchanged as `exp_<id>` in analytics (within Firebase's
 * 24-character user properties) and in `livery_exp_<id>` for Remote Config, so two experiments can
 * never share a key.
 */
val EXPERIMENT_ID: Regex = Regex("[a-z][a-z0-9_]{0,19}")

class CatalogProblems(val problems: List<String>) : Exception(problems.joinToString("\n", prefix = "catalog has ${problems.size} problem(s):\n"))

/**
 * Builds a catalog from a source tree. Validation is the same gate the client runs: every
 * template's contract exists and matches its design, every example and placement payload binds,
 * every name is unique. Authoring tools only have to produce `.rc` bytes and a sidecar.
 */
class CatalogBuilder(
  private val json: Json = Json { prettyPrint = true; ignoreUnknownKeys = false; encodeDefaults = false },
  private val now: () -> Long = ::epochMillis,
  /**
   * Optional deep check of a document (op profile, size, the named values it reads and their types
   * against its [Contract], when the design's contract exists); returns problems.
   */
  private val inspect: (bytes: ByteString, spec: TemplateSpec, contract: Contract?) -> List<String> = { _, _, _ -> emptyList() },
  /**
   * What every template's document goes through before it is checked, hashed and published, in order: by default
   * [TemplateProcessor.Defaults]. An empty list publishes each `.rc` exactly as it is in the tree.
   */
  private val processors: List<TemplateProcessor> = TemplateProcessor.Defaults,
) {
  data class Output(
    val manifest: Manifest,
    val manifestBytes: ByteString,
    val files: Map<String, ByteString>,
    /** The manifest experiments that are the tree's seasons. */
    val seasons: Set<String> = emptySet(),
  )

  /** Builds the source tree at [src] on [fileSystem]. */
  fun build(fileSystem: FileSystem, src: Path, layout: Layout, serial: Long? = null): Output = build(Node(fileSystem, src), layout, serial)

  internal fun build(src: Node, layout: Layout, serial: Long? = null): Output {
    val problems = mutableListOf<String>()
    val config = json.decodeFromString(CatalogConfig.serializer(), src.resolve("catalog.json").readText())
    val contracts = jsonFiles(src.resolve("contracts")).map { json.decodeFromString(Contract.serializer(), it.readText()) }
    val themes = jsonFiles(src.resolve("themes")).map { json.decodeFromString(ThemePack.serializer(), it.readText()) }
    val placements = jsonFiles(src.resolve("placements")).map { json.decodeFromString(PlacementRule.serializer(), it.readText()) }
    val asks = jsonFiles(src.resolve("asks")).map { json.decodeFromString(AskRule.serializer(), it.readText()) }
    val seasons = jsonFiles(src.resolve("seasons")).map { json.decodeFromString(Season.serializer(), it.readText()) }
    val authored = jsonFiles(src.resolve("experiments")).map { json.decodeFromString(Experiment.serializer(), it.readText()) }
    val projections = jsonFiles(src.resolve("projections")).map { json.decodeFromString(Projection.serializer(), it.readText()) }
    val files = linkedMapOf<String, ByteString>()
    val (blobDir, previewDir) = when (layout) {
      Layout.Static -> "blobs/" to "previews/"
      is Layout.GitHubRelease -> "" to ""
    }
    val assetDir = if (layout is Layout.GitHubRelease) "" else "assets/"
    val assets = linkedMapOf<String, AssetEntry>()
    fun addAsset(bytes: ByteString, entry: (sha: String) -> AssetEntry): AssetEntry {
      val a = entry(sha256Hex(bytes))
      files[assetDir + a.fileName] = bytes
      return assets.getOrPut(a.sha256) { a }
    }
    val fontsDir = src.resolve("fonts")
    val fonts = fontsDir.resolve("fonts.json").takeIf { it.isFile }
      ?.let { json.decodeFromString(ListSerializer(FontFile.serializer()), it.readText()) }.orEmpty()
      .mapNotNull { f ->
        val file = fontsDir.resolve(f.file)
        val mime = when (file.extension.lowercase()) { "ttf" -> "font/ttf"; "otf" -> "font/otf"; "woff2" -> "font/woff2"; else -> null }
        when {
          !file.isFile -> { problems += "fonts/${f.file}: missing"; null }
          mime == null -> { problems += "fonts/${f.file}: not a ttf, otf or woff2"; null }
          f.license.isBlank() -> { problems += "fonts/${f.file}: no license"; null }
          else -> addAsset(file.readBytes()) { sha -> AssetEntry(sha, file.length(), mime, AssetKind.Font, font = FontFace(f.family, f.weight, f.italic), license = f.license) }
        }
      }

    contracts.groupBy { it.ref to it.minor }.filter { it.value.size > 1 }.forEach { problems += "duplicate contract ${it.key}" }
    // A theme pack recolours a design or host Material 3 theme: it names theme roles only, never a contract's data (PROTOCOL.md §4.2).
    themes.groupBy { it.id }.filter { it.value.size > 1 }.forEach { problems += "duplicate theme pack ${it.key}" }
    val resolvedThemes = themes.map { t ->
      if (t.mode != "light" && t.mode != "dark") problems += "theme pack ${t.id}: mode '${t.mode}' is not light or dark"
      t.values.keys.filterNot { it.startsWith(ThemeRoles.PREFIX) && it.length > ThemeRoles.PREFIX.length }
        .forEach { problems += "theme pack ${t.id}: '$it' is not a theme role (${ThemeRoles.PREFIX}<role>)" }
      val valueFonts = listOf(ThemeRoles.FONT_DISPLAY, ThemeRoles.FONT_BODY)
        .mapNotNull { (t.values[it] as? ee.schimke.livery.protocol.NamedValue.Str)?.value?.takeIf(String::isNotBlank) }
      val families = (t.fonts + valueFonts).distinct()
      val matchedAssets = fonts.filter { f -> families.any { fam -> f.font?.family.equals(fam, ignoreCase = true) } }.map { it.sha256 }
      for (sha in t.assets) {
        if (fonts.none { it.sha256 == sha }) problems += "theme pack ${t.id}: unknown font asset $sha"
      }
      val allAssets = (t.assets + matchedAssets).distinct().sorted()
      t.copy(fonts = families, assets = allAssets)
    }
    for (c in contracts) ContractEvolution.problems(c).forEach { problems += "contract ${c.ref}.${c.minor}: $it" }
    for (c in contracts) for ((n, a) in c.actions) ActionGate.declarationProblems(n, a).forEach { problems += "contract ${c.ref}.${c.minor}: $it" }
    // PROTOCOL.md §8.2: a `present` action names the screen placement it opens; nothing else does.
    for (c in contracts) for ((n, a) in c.actions) when {
      a.kind == ActionKinds.PRESENT && a.placement.isNullOrBlank() -> problems += "contract ${c.ref}.${c.minor}: action $n is `present` but names no placement"
      a.kind != ActionKinds.PRESENT && a.placement != null -> problems += "contract ${c.ref}.${c.minor}: action $n names a placement but isn't `present`"
    }
    // PROTOCOL.md §7.1: a `set` names one of its contract's own scalar inputs; nothing else names one.
    for (c in contracts) ActionGate.setProblems(c).forEach { problems += "contract ${c.ref}.${c.minor}: $it" }
    (config.minorPolicy.contracts.keys - contracts.map { it.ref }.toSet()).forEach { problems += "catalog.json minorPolicy: unknown contract $it" }
    // Every minor a catalog keeps of one major must be a minor change from the one before (PROTOCOL.md §4.3).
    for ((_, versions) in contracts.groupBy { it.ref }) {
      versions.sortedBy { it.minor }.zipWithNext { old, new ->
        ContractEvolution.compare(old, new).filter { it.breaking }.forEach {
          problems += "contract ${new.ref}: ${old.minor} -> ${new.minor} is not a minor change: ${it.path} ${it.message}"
        }
      }
    }
    for (c in contracts) for ((name, example) in c.examples) {
      (ContractBinder.bind(c, example) as? BindResult.Invalid)?.let { problems += "contract ${c.ref} example '$name': ${it.problems}" }
    }
    fun contract(ref: String): Contract? = contracts.filter { it.ref == ref }.maxByOrNull { it.minor }

    val designs = mutableListOf<Design>()
    val templates = mutableListOf<TemplateEntry>()
    for (dir in src.resolve("designs").listFiles().orEmpty().filter { it.isDirectory }.sortedBy { it.name }) {
      val designFile = dir.resolve("design.json")
      if (!designFile.isFile) { problems += "${dir.name}: no design.json"; continue }
      val design = json.decodeFromString(Design.serializer(), designFile.readText())
      if (design.id != dir.name) problems += "${dir.name}: design.json id '${design.id}' must match its directory"
      if (contract(design.contract) == null) problems += "${design.id}: unknown contract ${design.contract}"

      val previews = dir.resolve("previews").listFiles().orEmpty().filter { it.extension in setOf("png", "webp") }.sortedBy { it.name }.map { f ->
        val bytes = f.readBytes()
        val sha = sha256Hex(bytes)
        val (w, h) = imageSize(bytes) ?: (0 to 0)
        val theme = f.nameWithoutExtension.substringBefore('~')
        val example = f.nameWithoutExtension.substringAfter('~', "").ifEmpty { null }
        val p = Preview(sha, if (f.extension == "png") "image/png" else "image/webp", w, h, theme, example)
        files[previewDir + p.fileName] = bytes
        p
      }
      designs += design.copy(previews = design.previews + previews)

      val images = dir.resolve("assets").listFiles().orEmpty().filter { it.isFile }.sortedBy { it.name }.mapNotNull { f ->
        val mime = when (f.extension.lowercase()) { "png" -> "image/png"; "webp" -> "image/webp"; "svg" -> "image/svg+xml"; "jpg", "jpeg" -> "image/jpeg"; else -> null }
        if (mime == null) { problems += "${design.id}/assets/${f.name}: not an image"; null }
        else addAsset(f.readBytes()) { sha -> AssetEntry(sha, f.length(), mime, AssetKind.Image, name = f.nameWithoutExtension) }
      }

      val rcs = dir.listFiles().orEmpty().filter { it.extension == "rc" }.sortedBy { it.name }
      if (rcs.isEmpty()) problems += "${design.id}: no .rc templates"
      for (rc in rcs) {
        val specFile = dir.resolve(rc.nameWithoutExtension + ".json")
        if (!specFile.isFile) { problems += "${design.id}/${rc.name}: no ${specFile.name} sidecar"; continue }
        val spec = json.decodeFromString(TemplateSpec.serializer(), specFile.readText())
        val bytes = processors.fold(rc.readBytes()) { doc, processor -> processor.process(doc, spec, config) }
        inspect(bytes, spec, contract(design.contract)).forEach { problems += "${design.id}/${rc.name}: $it" }
        contract(design.contract)?.let { c ->
          val undeclared = spec.reads.filterNot { r -> declares(c, r) }
          if (undeclared.isNotEmpty()) problems += "${design.id}/${rc.name}: reads values outside ${c.ref}: $undeclared"
          val actions = spec.emits.filterNot { it in c.actions }
          if (actions.isNotEmpty()) problems += "${design.id}/${rc.name}: emits undeclared actions $actions"
          // A screen must always be closable from the template (PROTOCOL.md §8.2), besides the
          // host's own back and scrim.
          if (Presentation.ofContainer(spec.target.container) != null && c.actions.values.none { it.kind == ActionKinds.DISMISS }) {
            problems += "${design.id}/${rc.name}: a ${spec.target.container} template's contract ${c.ref} declares no dismiss action"
          }
        }
        val sha = sha256Hex(bytes)
        files["$blobDir$sha.rc"] = bytes
        val fontAssets = spec.fonts.flatMap { family ->
          when {
            family.startsWith("google:") || family.startsWith("system:") -> emptyList()
            else -> fonts.filter { it.font?.family == family }.ifEmpty {
              problems += "${design.id}/${rc.name}: font '$family' is not in fonts/fonts.json (or use google:/system:)"
              emptyList()
            }
          }
        }
        templates += TemplateEntry(
          sha, bytes.size.toLong(), design.id, design.contract, spec.target, spec.tags,
          reads = spec.reads, emits = spec.emits,
          requiresMinor = contract(design.contract)?.let { ContractEvolution.requiresMinor(it, spec.reads, spec.emits) } ?: 0,
          assets = (images + fontAssets).map { it.sha256 }.distinct(), fonts = spec.fonts,
          // Read from the document itself, never the sidecar: a template can't hide a shader.
          features = TemplateInspector.facts(bytes)?.features.orEmpty().map { it.wire }.sorted(),
          source = spec.source,
        )
      }
    }
    designs.groupBy { it.id }.filter { it.value.size > 1 }.forEach { problems += "duplicate design ${it.key}" }
    templates.groupBy { it.designId to it.target }.filter { it.value.size > 1 }.forEach { problems += "${it.key.first}: two templates for one target ${it.key.second}" }

    for (p in placements) {
      val designId = p.template.designId
      val design = designs.firstOrNull { it.id == designId }
      if (designId != null && design == null) problems += "placement ${p.id}: unknown design $designId"
      val c = contract(p.template.contract ?: design?.contract ?: "")
      if (c == null) problems += "placement ${p.id}: no contract to check its data against"
      else (ContractBinder.bind(c, p.data) as? BindResult.Invalid)?.let { problems += "placement ${p.id}: ${it.problems}" }
      for ((action, screen) in p.screens) {
        val spec = c?.actions?.get(action)
        if (spec?.kind != ActionKinds.PRESENT) problems += "placement ${p.id}: screen $action isn't a `present` action of its contract"
        val sd = screen.template.designId?.let { id -> designs.firstOrNull { it.id == id } }
        if (screen.template.designId != null && sd == null) problems += "placement ${p.id}: screen $action: unknown design ${screen.template.designId}"
        val sc = contract(screen.template.contract ?: sd?.contract ?: "")
        if (sc == null) problems += "placement ${p.id}: screen $action: no contract to check its data against"
        else (ContractBinder.bind(sc, screen.data) as? BindResult.Invalid)?.let { problems += "placement ${p.id}: screen $action: ${it.problems}" }
      }
    }

    problems += Seasons.problems(seasons, designs, resolvedThemes)
    // Seasons first: a season replaces a design under test while it runs.
    val experiments = seasons.mapNotNull { runCatching { Seasons.experiment(it) }.getOrNull() } + authored
    experiments.groupBy { it.id }.filter { it.value.size > 1 }.forEach { problems += "duplicate experiment or season ${it.key}" }
    for (e in experiments) {
      if (!EXPERIMENT_ID.matches(e.id)) problems += "experiment ${e.id}: an id is lowercase letters, digits and _, starting with a letter, at most 20 (it names analytics parameters and Remote Config keys as it is)"
      if (e.arms.none { it.weight > 0 }) problems += "experiment ${e.id}: no arm with a weight above 0"
      if (e.arms.any { it.weight < 0 }) problems += "experiment ${e.id}: a negative weight"
      if (e.allocationBasisPoints !in 0..10_000) problems += "experiment ${e.id}: allocationBasisPoints ${e.allocationBasisPoints} is outside 0..10000"
      e.arms.groupBy { it.id }.filter { it.value.size > 1 }.forEach { problems += "experiment ${e.id}: duplicate arm ${it.key}" }
      for (arm in e.arms) {
        val both = arm.designs.keys.intersect(arm.variants.keys)
        if (both.isNotEmpty()) problems += "experiment ${e.id} arm ${arm.id}: names both a design and a variant for ${both.sorted()}"
        for ((ref, designId) in arm.designs) {
          val d = designs.firstOrNull { it.id == designId }
          when {
            d == null -> problems += "experiment ${e.id} arm ${arm.id}: unknown design $designId"
            d.contract != ref -> problems += "experiment ${e.id} arm ${arm.id}: design $designId is for ${d.contract}, not $ref"
          }
        }
        for ((ref, variant) in arm.variants) {
          if (designs.none { it.contract == ref && it.variant == variant && !it.revoked }) {
            problems += "experiment ${e.id} arm ${arm.id}: no design for $ref has variant '$variant'"
          }
        }
        arm.theme?.let { themeRef ->
          if (resolvedThemes.none { it.id == themeRef || it.group == themeRef }) {
            problems += "experiment ${e.id} arm ${arm.id}: unknown theme '$themeRef'"
          }
        }
      }
    }
    asks.groupBy { it.id }.filter { it.value.size > 1 }.forEach { problems += "duplicate ask ${it.key}" }
    for (a in asks) {
      if (a.placement.isBlank()) problems += "ask ${a.id}: no placement"
      if (a.ttlSeconds < 1) problems += "ask ${a.id}: ttlSeconds must be at least 1"
      // A client asks no more often than every two seconds, whatever a rule says.
      a.everySeconds?.let { if (it < 2) problems += "ask ${a.id}: everySeconds must be at least 2" }
      for ((name, cap) in listOf("frequency" to a.frequency, "answerFrequency" to a.answerFrequency)) {
        if (cap != null && (cap.maxImpressions < 1 || cap.perSeconds < 1)) problems += "ask ${a.id}: $name must allow at least one impression, over at least a second"
      }
      a.arm?.let { ref ->
        val e = experiments.firstOrNull { it.id == ref.experiment }
        if (e == null) problems += "ask ${a.id}: unknown experiment ${ref.experiment}"
        else if (e.arms.none { it.id == ref.arm }) problems += "ask ${a.id}: experiment ${ref.experiment} has no arm ${ref.arm}"
      }
    }
    for (p in placements) p.arm?.let { a ->
      val e = experiments.firstOrNull { it.id == a.experiment }
      if (e == null) problems += "placement ${p.id}: unknown experiment ${a.experiment}"
      else if (e.arms.none { it.id == a.arm }) problems += "placement ${p.id}: experiment ${a.experiment} has no arm ${a.arm}"
    }

    problems += projectionProblems(projections, ::contract)

    if (problems.isNotEmpty()) throw CatalogProblems(problems)

    val t = now()
    val manifest = Manifest(
      catalog = config.catalog,
      channel = config.channel,
      serial = serial ?: t,
      generatedAtEpochMs = t,
      expiresAtEpochMs = t + config.expiresInDays * 86_400_000,
      ttlSeconds = config.ttlSeconds,
      // A template that needs assets must not reach a client that would play it without them; one
      // that needs a newer minor reaches a client that ignores minors only if the policy allows it.
      minClient = maxOf(
        config.minClient,
        if (templates.any { it.assets.isNotEmpty() }) RESOURCES_LEVEL else 0,
        if (templates.any { it.requiresMinor > 0 && config.minorPolicy.modeFor(it.contract) == MinorPolicy.Mode.Strict }) MINORS_LEVEL else 0,
        // An older client ignores `arm` and would show an arm's rule to everyone.
        if (placements.any { it.arm != null }) EXPERIMENTS_LEVEL else 0,
        // An older client can't open screens: it would drop every `present` tap and show a screen
        // placement's rule nowhere it means.
        if (placements.any { it.presentation != Presentation.Inline || it.screens.isNotEmpty() } ||
          contracts.any { c -> c.actions.values.any { it.kind == ActionKinds.PRESENT } }) PRESENTATION_LEVEL else 0,
        // An older client ignores `automatic` and would draw such a design (a season's) all year.
        if (designs.any { !it.automatic }) AUTOMATIC_LEVEL else 0,
        // An older client doesn't know `set`, so a template's own controls would do nothing there.
        if (contracts.any { c -> c.actions.values.any { it.kind == ActionKinds.SET } }) SET_LEVEL else 0,
        // An older client ignores `features` and would play a template's shader where no app allowed it.
        if (templates.any { it.features.isNotEmpty() }) FEATURES_LEVEL else 0,
        // An older client ignores `audience` and would draw a design made for one device for all.
        if (designs.any { it.audience.isNotEmpty() }) AUDIENCE_LEVEL else 0,
      ),
      blobBase = if (layout is Layout.GitHubRelease) layout.downloadBase else "blobs/",
      previewBase = if (layout is Layout.GitHubRelease) layout.downloadBase else "previews/",
      contracts = contracts,
      designs = designs,
      templates = templates,
      themes = resolvedThemes,
      placements = placements,
      experiments = experiments,
      assetBase = if (layout is Layout.GitHubRelease) layout.downloadBase else "assets/",
      assets = assets.values.toList(),
      imageProxy = config.imageProxy,
      // An older client ignores projections: what it can't project, it draws as it always has.
      projections = projections,
      // An older client ignores asks, and shows what its placement rules say.
      asks = asks,
    )
    val bytes = json.encodeToString(Manifest.serializer(), manifest).encodeUtf8()
    return Output(manifest, bytes, files, seasons.map { it.id }.toSet())
  }

  /**
   * A projection must name a contract the catalog has, write only that contract's inputs and lists,
   * compile, and turn each of its examples into data that binds: what an old app will be handed is
   * checked before anything is signed.
   */
  private fun projectionProblems(projections: List<Projection>, contract: (String) -> Contract?): List<String> {
    val out = mutableListOf<String>()
    val projector = Projector()
    projections.groupBy { it.id }.filter { it.value.size > 1 }.forEach { out += "duplicate projection ${it.key}" }
    for (p in projections) {
      if (p.kind.isBlank()) out += "projection ${p.id}: no kind"
      val c = contract(p.contract)
      if (c == null) { out += "projection ${p.id}: unknown contract ${p.contract}"; continue }
      val declared = Projector.declarationProblems(p, c, projector)
      declared.forEach { out += "projection ${p.id}: $it" }
      if (declared.isNotEmpty()) continue
      if (p.examples.isEmpty()) out += "projection ${p.id}: no examples (each is projected and bound before the catalog is signed)"
      for ((name, example) in p.examples) {
        when (val r = projector.apply(p, c, example.value, example.context)) {
          is Projector.Applied.Ok -> Unit
          Projector.Applied.Skipped -> out += "projection ${p.id} example '$name': its `when` is false"
          is Projector.Applied.Failed -> out += "projection ${p.id} example '$name': ${r.problems.joinToString("; ")}"
        }
      }
    }
    return out
  }

  /**
   * Whether [read] is a value [ContractBinder] can produce for one of the contract's lists:
   * `<list>.count`, or `<list>.<index>.<field>` with the index below the list's `max` and the field
   * one of its item's fields. Anything else (a typo, `-1`, an index past `max`) is never bound.
   */
  private fun readsListValue(c: Contract, read: String): Boolean = Companion.readsListValue(c, read)

  companion object {
    /** Whether [read] is a value a template may read under [c]: an input, a list value or a theme role. */
    /** Whether [c] lets a template read [read]: an input, a list value, a theme role, or a value the host writes (a screen's insets). */
    fun declares(c: Contract, read: String): Boolean = read in c.inputs || readsListValue(c, read) || read.startsWith("theme.") || read in ScreenValues.NAMES

    /** The inspect hook `livery build --inspect` and agent drafts use: [TemplateInspector]. */
    val INSPECT: (ByteString, TemplateSpec, Contract?) -> List<String> = { bytes, spec, contract ->
      // Both checks decode the document; one that doesn't decode is one problem, not two.
      (TemplateInspector.problems(bytes, spec.reads, spec.emits) + contract?.let { TemplateInspector.typeProblems(bytes, it) }.orEmpty()).distinct()
    }

    private fun readsListValue(c: Contract, read: String): Boolean = c.lists.any { (name, list) ->
    if (read == "$name.count") return@any true
    if (!read.startsWith("$name.")) return@any false
    val rest = read.removePrefix("$name.")
    val index = rest.substringBefore('.').toIntOrNull() ?: return@any false
    val field = rest.substringAfter('.', "")
    rest.substringBefore('.') == index.toString() && index in 0 until list.max && field in list.item
  }
  }

  private fun jsonFiles(dir: Node) = dir.listFiles().orEmpty().filter { it.extension == "json" }.sortedBy { it.name }

  /** PNG IHDR or WebP VP8/VP8L/VP8X dimensions, without an image library. */
  private fun imageSize(b: ByteString): Pair<Int, Int>? {
    fun be(i: Int) = ((b[i].toInt() and 0xFF) shl 24) or ((b[i + 1].toInt() and 0xFF) shl 16) or ((b[i + 2].toInt() and 0xFF) shl 8) or (b[i + 3].toInt() and 0xFF)
    fun le16(i: Int) = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)
    fun le24(i: Int) = le16(i) or ((b[i + 2].toInt() and 0xFF) shl 16)
    return when {
      b.size > 24 && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte() -> be(16) to be(20)
      b.size > 30 && b.substring(8, 12).utf8() == "WEBP" -> when (b.substring(12, 16).utf8()) {
        "VP8 " -> (le16(26) and 0x3FFF) to (le16(28) and 0x3FFF)
        "VP8L" -> { val v = be(21).let { (it ushr 24) or ((it ushr 8) and 0xFF00) or ((it shl 8) and 0xFF0000) or (it shl 24) }; ((v and 0x3FFF) + 1) to (((v shr 14) and 0x3FFF) + 1) }
        "VP8X" -> (le24(24) + 1) to (le24(27) + 1)
        else -> null
      }
      else -> null
    }
  }
}

/** Now, in epoch milliseconds, on every platform. */
@OptIn(kotlin.time.ExperimentalTime::class)
internal fun epochMillis(): Long = kotlin.time.Clock.System.now().toEpochMilliseconds()
