package ee.schimke.livery.protocol

import kotlinx.serialization.Serializable

/**
 * The index of one catalog channel. A client fetches it, verifies its detached signature
 * ([ManifestSignature], served beside it as `manifest.sig.json`), and resolves everything else
 * from it. Blobs and previews are content addressed and immutable.
 *
 * The same file works from any host: a static site, a GitHub release (flat asset names, so
 * [blobBase] is the release's download URL), a CDN, a design server, or app assets.
 *
 * @property catalog stable id of the catalog ("acme-promos"). Clients cache per catalog + channel.
 * @property channel `main`, `staging`, `pr-123`, … A channel is a whole manifest, never a diff.
 * @property serial monotonic per catalog + channel; a client refuses a lower serial than one it
 *   accepted, so a host can't replay an old manifest to hide a revocation.
 * @property expiresAtEpochMs after this the manifest is stale: still played, no longer "fresh".
 * @property minClient protocol level a client must implement; older clients use bundled templates.
 * @property blobBase where blobs and previews live, absolute or relative to the manifest URL.
 *   `blobs/` by default. A blob's URL is `blobBase + <sha256>.rc`.
 */
@Serializable
data class Manifest(
  val schema: Int = SCHEMA,
  val catalog: String,
  val channel: String = "main",
  val serial: Long,
  val generatedAtEpochMs: Long,
  val expiresAtEpochMs: Long,
  val ttlSeconds: Long = 3600,
  val minClient: Int = 0,
  val blobBase: String = "blobs/",
  val previewBase: String = "previews/",
  /** Where images and fonts ([assets]) live; `assets/` by default. */
  val assetBase: String = "assets/",
  val contracts: List<Contract> = emptyList(),
  val designs: List<Design> = emptyList(),
  val templates: List<TemplateEntry> = emptyList(),
  val themes: List<ThemePack> = emptyList(),
  val placements: List<PlacementRule> = emptyList(),
  /** A/B tests over designs and placements (PROTOCOL.md §8.1). */
  val experiments: List<Experiment> = emptyList(),
  /** Images and fonts that templates need, content addressed. */
  val assets: List<AssetEntry> = emptyList(),
  /** How values of kinds an app hands over raw become contract datasets (PROTOCOL.md §9). */
  val projections: List<Projection> = emptyList(),
  /** How remote images in datasets are fetched; null means only hosts the app allowlists. */
  val imageProxy: ImageProxy? = null,
  /** Free-form provenance: commit, PR, author tool. Never read by clients for decisions. */
  val provenance: Map<String, String> = emptyMap(),
  /** Placements where the app's server may have something to show (PROTOCOL.md §8.4). */
  val asks: List<AskRule> = emptyList(),
) {
  fun contract(ref: String): Contract? {
    val (id, major) = ContractRef.parse(ref)
    return contracts.filter { it.id == id && it.major == major }.maxByOrNull { it.minor }
  }

  fun design(id: String): Design? = designs.firstOrNull { it.id == id }

  fun templatesFor(designId: String): List<TemplateEntry> = templates.filter { it.designId == designId }

  fun asset(sha256: String): AssetEntry? = assets.firstOrNull { it.sha256 == sha256 }

  /** The assets [template] needs, as listed; unknown hashes are skipped (the publisher refuses them). */
  fun assetsFor(template: TemplateEntry): List<AssetEntry> = template.assets.mapNotNull(::asset)

  companion object {
    const val SCHEMA: Int = 1
    const val FILE: String = "manifest.json"
    const val SIGNATURE_FILE: String = "manifest.sig.json"
  }
}

/**
 * Detached signature over the exact bytes of `manifest.json`, so nothing needs canonical JSON.
 * Ed25519 over the raw manifest bytes; [keyId] picks the publisher key the client trusts.
 */
@Serializable
data class ManifestSignature(
  val alg: String = "Ed25519",
  val keyId: String,
  /** Base64 (standard, padded) signature. */
  val signature: String,
)

/**
 * A design: one look for one contract, as a person picks it ("Compact", "Retro LCD"). It groups
 * every [TemplateEntry] that draws it, across surfaces, sizes, API levels and themes, so a choice
 * stored by [id] keeps working as the catalog adds targets.
 */
@Serializable
data class Design(
  val id: String,
  val contract: String,
  val title: String,
  val description: String? = null,
  val author: String? = null,
  /** Layout/shape language; `default` always exists for a contract that has designs. */
  val variant: String = DEFAULT_VARIANT,
  val tags: Map<String, String> = emptyMap(),
  /** Pictures of the design, for pickers that show it before anything is downloaded. */
  val previews: List<Preview> = emptyList(),
  /** Set for a fork: the design it was copied from and that design's revision. */
  val forkedFrom: String? = null,
  val revision: String? = null,
  val revoked: Boolean = false,
  /** How a client treats it: see [InstallPolicy]. */
  val install: InstallPolicy = InstallPolicy.OnDemand,
  /**
   * Whether automatic selection may pick it (PROTOCOL.md §5.2). False keeps it for when it is named
   * (a chosen design, a decision) or an experiment or season arm picks it: a seasonal design, say,
   * downloaded with the catalog but drawn only while its season runs.
   */
  val automatic: Boolean = true,
  /**
   * Who it is made for (PROTOCOL.md §2.3, §5.2): empty for everyone. With any, automatic selection
   * picks it only for a query whose facts one of them matches, ahead of designs for everyone.
   */
  val audience: List<Audience> = emptyList(),
  /**
   * The contract examples it is drawn with where people look at it (a review's pictures): the data
   * it was made for, e.g. one conference's for a design with that conference's [audience]. Empty:
   * the contract's own first examples. Never read for selection or playback.
   */
  val examples: List<String> = emptyList(),
) {
  companion object {
    const val DEFAULT_VARIANT: String = "default"
  }
}

/** When a client downloads a design's blobs. */
@Serializable
enum class InstallPolicy {
  /** With every refresh, for the targets the client serves (the built-in look, a hot placement). */
  Always,
  /** Only when the app or the person installs it (skins, themes a person picks). */
  OnRequest,
  /** When something first needs it (feed items, ads), cached by LRU and evictable. */
  OnDemand,
}

/** One playable document: a values-free `.rc` for one [Target]. */
@Serializable
data class TemplateEntry(
  val sha256: String,
  val bytes: Long,
  val designId: String,
  /** `contractId@major` this document binds; must equal its design's contract major. */
  val contract: String,
  val target: Target,
  val tags: Map<String, String> = emptyMap(),
  val previews: List<Preview> = emptyList(),
  val revoked: Boolean = false,
  /** Named values the document actually reads, as the publisher decoded them. */
  val reads: List<String> = emptyList(),
  /**
   * The lowest contract minor an app must implement to play it: the highest `since` among what it
   * [reads] and [emits]. The publisher computes it (PROTOCOL.md §4.3); a query with an older minor
   * skips it (§5.1).
   */
  val requiresMinor: Int = 0,
  /** Host actions the document can emit. */
  val emits: List<String> = emptyList(),
  /** Hashes of the [AssetEntry]s (images, fonts) it needs, downloaded with it. */
  val assets: List<String> = emptyList(),
  /** Font families the document names; each is a catalog font asset, `google:<family>`, or a system family. */
  val fonts: List<String> = emptyList(),
  /**
   * The risky features its operations use (`shaders`, `haptics`, `sound`, `particles`,
   * `embedded-images`, `embedded-fonts`, `wake`), as the publisher decoded them (PROTOCOL.md
   * §3.5): it plays only for a player that allows every one (§5.1).
   */
  val features: List<String> = emptyList(),
  /**
   * Where the document came from, for people and agents tracing a version: e.g. `tool`
   * (`ui-builder`, `capture`, an agent), the tool's `design` id and `revision`, a `commit`. Free-form;
   * never read by clients for decisions.
   */
  val source: Map<String, String> = emptyMap(),
)

/** An image of a design or template, content addressed under [Manifest.previewBase]. */
@Serializable
data class Preview(
  val sha256: String,
  val mime: String = "image/webp",
  val widthPx: Int,
  val heightPx: Int,
  /** `light`, `dark`, or a theme pack id. */
  val theme: String? = null,
  /** The contract example it was drawn with. */
  val example: String? = null,
  val surface: String? = null,
) {
  val fileName: String
    get() = "$sha256.${mime.substringAfter('/').substringBefore('+')}"
}

/**
 * A theme as data: named values (colours, shape radii, font families, flags) pushed beside
 * templates and applied to the host's own Material 3 theme (`ColorScheme`, `Shapes`, `Typography`).
 * Optional [fonts]/[assets] ship custom `.ttf`/`.otf` font files with the catalog; [group] pairs a
 * `light` and `dark` pack under one name (e.g. `"halloween"`) for seasonal or experiment arms.
 * All new fields have defaults so legacy clients ignore them safely.
 */
@Serializable
data class ThemePack(
  val id: String,
  val title: String,
  val mode: String = "light",
  val values: Map<String, NamedValue>,
  val previews: List<Preview> = emptyList(),
  /** Font families named by this theme (`theme.font.display`, `theme.font.body` or explicit). */
  val fonts: List<String> = emptyList(),
  /** Hashes of [AssetEntry]s (font files) this theme needs, prefetched with the catalog. */
  val assets: List<String> = emptyList(),
  /** Theme group name (e.g. `"halloween"`), pairing a `light` and `dark` pack for seasonal selection. */
  val group: String? = null,
  /** Who this theme is made for (PROTOCOL.md §2.3): empty for everyone. */
  val audience: List<Audience> = emptyList(),
  /** False keeps this theme for when a season, experiment arm or explicit id names it. */
  val automatic: Boolean = true,
)
