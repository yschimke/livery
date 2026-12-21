package ee.schimke.livery.client

import okio.ByteString
import ee.schimke.livery.protocol.AssetEntry
import ee.schimke.livery.protocol.AudienceRank
import ee.schimke.livery.protocol.audienceRank
import ee.schimke.livery.protocol.Contract
import ee.schimke.livery.protocol.Design
import ee.schimke.livery.protocol.InstallPolicy
import ee.schimke.livery.protocol.Manifest
import ee.schimke.livery.protocol.ManifestSignature
import ee.schimke.livery.protocol.PlayerCapabilities
import ee.schimke.livery.protocol.Preview
import ee.schimke.livery.protocol.TemplateEntry
import ee.schimke.livery.protocol.TemplateRef
import ee.schimke.livery.protocol.fits
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** A document ready to play, and where it came from. */
data class LoadedTemplate(
  val entry: TemplateEntry,
  val design: Design?,
  val bytes: ByteString,
  val origin: Origin,
  /** The contract from the same catalog the template came from (the bundled one, offline). */
  val contract: Contract?,
  /** The images and fonts it needs, all on disk (or bundled) when it is handed out. */
  val assets: List<AssetEntry> = emptyList(),
) {
  /**
   * Equal when it is the same document from the same place: [entry] carries the verified SHA-256 of
   * [bytes], so comparing the bytes themselves (a pass over the whole document, which Compose state and
   * plan caches would repeat) adds nothing. The hash is the entry's, never computed here.
   */
  override fun equals(other: Any?): Boolean =
    this === other || (other is LoadedTemplate && entry == other.entry && origin == other.origin &&
      design == other.design && contract == other.contract && assets == other.assets)

  override fun hashCode(): Int = entry.sha256.hashCode() * 31 + origin.hashCode()

  enum class Origin { Fresh, Stale, Bundled }
}

/** A resolved theme pack with its named values and font assets from the same catalog. */
data class LoadedTheme(
  val pack: ee.schimke.livery.protocol.ThemePack,
  val bindings: Bindings,
  val assets: List<AssetEntry> = emptyList(),
)

/** A design as a picker shows it: before, during and after install. */
data class DesignSummary(
  val design: Design,
  val previews: List<PreviewRef>,
  val installed: Boolean,
  /** Bytes still to download to install it for the configured targets. */
  val downloadBytes: Long,
  val playable: Boolean,
  /**
   * How well the design's audience fits the facts the picker was asked for (PROTOCOL.md §2.3):
   * null for a design made for everyone, or when no facts were given. A picker groups by it, best
   * first, as selection prefers it.
   */
  val audience: AudienceRank? = null,
)

data class PreviewRef(val preview: Preview, val url: String)

sealed interface RefreshResult {
  data class Updated(val serial: Long) : RefreshResult
  data object Unchanged : RefreshResult
  data class Skipped(val reason: String) : RefreshResult
  data class Failed(val reason: String) : RefreshResult
}

/**
 * Fetches, verifies, caches and selects templates for one catalog channel, with a bundled copy to
 * fall back on. Rendering never waits on the network: [resolve] reads only what is on disk, and
 * [refresh] runs from the app's background scheduler (and on start, and when a choice changes).
 *
 * @param targets every player this app serves (in-app, launcher widget, wear widget…); install and
 *   prefetch download for each of them, so a widget works the moment it is placed.
 */
class TemplateRepository(
  private val source: CatalogSource,
  fetcher: Fetcher,
  private val crypto: Crypto,
  trust: TrustPolicy,
  blobs: BlobStore,
  private val kv: KeyValueStore,
  private val clock: Clock,
  private val targets: List<PlayerCapabilities>,
  bundled: Bundled? = null,
  private val json: Json = DefaultJson,
  /** How many templates' bytes are kept in memory by hash, so planning a card again reads nothing. */
  memoizedDocuments: Int = 16,
  /**
   * The app's version (its version code, say): a template quarantined for crashing the app plays
   * again after the app changes version ([CrashGuard]). Null keeps the quarantine across versions.
   */
  appVersion: String? = null,
) {
  private val documents = DocumentMemo(memoizedDocuments)

  /** The templates that took the app down while they drew, kept in this repository's store ([CrashGuard]). */
  val crashGuard: CrashGuard = CrashGuard(kv, appVersion = appVersion)

  // Bytes read and fetched, each after LiveryDevOptions.backgroundDelay (none by default).
  private val fetcher: Fetcher = DevDelayedFetcher(fetcher)
  private val blobs: BlobStore = DevDelayedBlobStore(blobs)
  private val bundled: Bundled? = bundled?.let { b -> Bundled({ b.manifest }) { sha -> LiveryDevOptions.beforeBackgroundWork(); b.read(sha) } }

  /** [load]'s bytes for [sha256], read once and then kept: a template's bytes never change under its hash. */
  private suspend fun documentBytes(sha256: String, load: suspend () -> ByteString?): ByteString? =
    documents[sha256] ?: load()?.let { documents.put(sha256, it) }

  /** Default location of a message's signed document when it supplies no URL. */
  suspend fun documentUrl(sha256: String): String =
    resolveUrl(source.manifestUrl, (current()?.blobBase ?: "blobs/") + sha256 + ".rc")

  /** Hosts a message may fetch signed documents from: configured catalog and its verified blob base. */
  suspend fun documentHosts(): Set<String> = listOfNotNull(
    ImageResolver.remoteHost(source.manifestUrl),
    current()?.let { ImageResolver.remoteHost(resolveUrl(source.manifestUrl, it.blobBase)) },
  ).toSet()

  /** The app's own copy of a catalog, produced by the same publisher at build time. */
  class Bundled(manifest: () -> Manifest, val read: suspend (sha256: String) -> ByteString?) {
    constructor(manifest: Manifest, read: suspend (sha256: String) -> ByteString?) : this({ manifest }, read)

    /**
     * The catalog, decoded the first time the repository needs it rather than when this is built: an app builds
     * its repository on the main thread at start, and the first template is usually resolved off it.
     */
    val manifest: Manifest by lazy(manifest)
  }

  private val verifier = ManifestVerifier(crypto, trust)
  /** Guards [current] and its disk copy only; never held across network calls. */
  private val stateLock = Mutex()
  /** Serialises refreshes. Held across the network; nothing on the render path takes it. */
  private val refreshLock = Mutex()
  private var current: Manifest? = null
  /** Replacement blobs remain retained while the previous manifest serves readers. */
  private var preparing: Manifest? = null

  @Serializable
  private data class Meta(
    val etag: String? = null,
    val acceptedSerial: Long = 0,
    val fetchedAtEpochMs: Long = 0,
    val failures: Int = 0,
    val nextAttemptEpochMs: Long = 0,
  )

  private fun k(name: String) = "livery/${source.id}/$name"

  private val _revision = MutableStateFlow(0L)

  /**
   * Bumped whenever what [resolve] can answer changes: a newly accepted catalog, an install or an
   * uninstall. A slot that plans from this repository replans when it changes (`LiverySlot` does).
   */
  val revision: StateFlow<Long> = _revision.asStateFlow()

  suspend fun manifest(): Manifest? = stateLock.withLock { loadCachedLocked() }

  /**
   * The catalog slots draw from: the downloaded manifest while it is usable, else the bundled one.
   * Placement rules and theme packs read this rather than [manifest], so a fresh install (nothing
   * downloaded yet) or an offline one still has them, as selection already does.
   */
  suspend fun current(): Manifest? = usable() ?: bundledManifest()

  /**
   * Drops rebuildable in-memory caches (the parsed manifest and memoized document bytes) without
   * modifying persisted storage or [revision]. Subsequent reads reload from [kv] and [blobs] on
   * demand; call from memory-pressure callbacks such as Android's `onTrimMemory`.
   */
  suspend fun releaseMemory() {
    stateLock.withLock { current = null }
    documents.clear()
  }

  /**
   * A theme pack's named values from [current], to pass as a slot's `extra` bindings (themes are
   * pushed beside the data); null when the catalog has no pack [id].
   */
  suspend fun theme(id: String): Bindings? =
    (usable() ?: bundledManifest())?.themes?.firstOrNull { it.id == id }?.let { Bindings(it.values) }

  /**
   * Resolves a [LoadedTheme] (values + font assets) for [mode] (`"light"` or `"dark"`): when
   * [theme] is given (a theme pack `id` or `group`, e.g. from [Experiments.themeFor]), picks the
   * matching pack for [mode] (even if `automatic = false`); otherwise picks the best automatic
   * theme matching [facts] (by audience rank, then general). Returns null if no theme matches.
   */
  suspend fun resolveTheme(
    mode: String,
    theme: String? = null,
    facts: Map<String, String> = emptyMap(),
  ): LoadedTheme? {
    val m = usable() ?: bundledManifest() ?: return null
    return selectTheme(m, mode, theme, facts)
  }

  /**
   * Non-suspending [resolveTheme] over the already-loaded in-memory or bundled manifest, so a host
   * theme composable can apply the active theme on its very first frame without flickering.
   */
  fun resolveThemeNow(
    mode: String,
    theme: String? = null,
    facts: Map<String, String> = emptyMap(),
  ): LoadedTheme? {
    val m = current?.takeIf { clock.nowEpochMs() < it.expiresAtEpochMs + STALE_GRACE_MS } ?: bundled?.manifest ?: return null
    return selectTheme(m, mode, theme, facts)
  }

  /**
   * Contract → every tag (name to value) a live design or template of it carries, in the downloaded catalog and the bundled
   * one: a query with a tag outside this set chooses nothing ([TemplateSelector.eligible] matches every tag).
   */
  internal suspend fun carriedTags(): Map<String, Set<Pair<String, String>>> {
    val tags = mutableMapOf<String, MutableSet<Pair<String, String>>>()
    for (m in listOfNotNull(usable(), bundledManifest())) {
      val live = m.designs.filterNot { it.revoked }.associateBy { it.id }
      for (d in live.values) tags.getOrPut(d.contract) { mutableSetOf() } += d.tags.toList()
      for (t in m.templates) if (!t.revoked && t.designId in live) tags.getOrPut(t.contract) { mutableSetOf() } += t.tags.toList()
    }
    return tags
  }

  private suspend fun loadCachedLocked(): Manifest? {
    current?.let { return it }
    val text = kv.get(k("manifest")) ?: return null
    return runCatching { json.decodeFromString(Manifest.serializer(), text) }.getOrNull()?.also { current = it }
  }

  /** Apply only withdrawals; replacement content still waits for prefetch. */
  private fun withRevocations(base: Manifest, accepted: Manifest?): Manifest {
    if (accepted == null) return base
    val designs = accepted.designs.filter { it.revoked }.map { it.id to it.contract }.toSet()
    val templates = accepted.templates.filter { it.revoked }.map { Triple(it.designId, it.contract, it.sha256) }.toSet()
    return base.copy(
      designs = base.designs.map { if ((it.id to it.contract) in designs) it.copy(revoked = true) else it },
      templates = base.templates.map { if (Triple(it.designId, it.contract, it.sha256) in templates) it.copy(revoked = true) else it },
    )
  }

  private suspend fun bundledManifest(): Manifest? = bundled?.manifest?.let { base ->
    // Accepted withdrawals can name bundled content absent from the active downloaded snapshot.
    val accepted = kv.get(k("withdrawals"))?.let {
      runCatching { json.decodeFromString(Manifest.serializer(), it) }.getOrNull()
    }
    withRevocations(withRevocations(base, manifest()), accepted)
  }

  private suspend fun meta(): Meta = kv.get(k("meta"))?.let { runCatching { json.decodeFromString(Meta.serializer(), it) }.getOrNull() } ?: Meta()

  private suspend fun putMeta(m: Meta) = kv.put(k("meta"), json.encodeToString(Meta.serializer(), m))

  /**
   * Revalidates the manifest (ETag), verifies it, refuses rollbacks, then downloads every blob the
   * install policy asks for. [force] ignores the TTL and backoff (a user pressed refresh).
   *
   * Refreshes run one at a time ([refreshLock]), but the network work holds no lock that reading
   * the manifest needs: [resolve] keeps drawing from what is on disk while a refresh is in flight.
   */
  suspend fun refresh(force: Boolean = false): RefreshResult = refreshLock.withLock {
    val now = clock.nowEpochMs()
    val m = meta()
    // Another session may have activated a newer snapshot since this instance last read it.
    val cached = stateLock.withLock {
      val previous = current
      current = null
      loadCachedLocked().also { if (previous != null && it != previous) _revision.update { it + 1 } }
    }
    var acceptedSerial = m.acceptedSerial
    if (!force) {
      if (now < m.nextAttemptEpochMs) return RefreshResult.Skipped("backing off")
      if (cached != null && cached.serial == m.acceptedSerial && now - m.fetchedAtEpochMs < cached.ttlSeconds * 1000 && now < cached.expiresAtEpochMs) {
        // A retry of downloads an earlier refresh couldn't finish: new bytes can change an answer.
        if (prefetch(cached).added) _revision.update { it + 1 }
        return RefreshResult.Skipped("fresh")
      }
    }
    suspend fun fail(reason: String, retryAfter: Long? = null): RefreshResult.Failed {
      val failures = m.failures + 1
      val backoff = retryAfter?.times(1000) ?: BACKOFF_MS[minOf(failures - 1, BACKOFF_MS.lastIndex)]
      putMeta(m.copy(acceptedSerial = acceptedSerial, failures = failures, nextAttemptEpochMs = now + backoff))
      return RefreshResult.Failed(reason)
    }
    when (val r = fetcher.get(source.manifestUrl, if (cached != null && cached.serial == m.acceptedSerial) m.etag else null)) {
      is FetchResult.Failed -> fail("manifest: ${r.status} ${r.message}", r.retryAfterSeconds)
      FetchResult.NotModified -> {
        putMeta(m.copy(fetchedAtEpochMs = now, failures = 0, nextAttemptEpochMs = 0))
        if (cached != null && prefetch(cached).added) _revision.update { it + 1 }
        RefreshResult.Unchanged
      }
      is FetchResult.Ok -> {
        val sig = when (val s = fetcher.get(source.signatureUrl, null)) {
          is FetchResult.Ok -> runCatching { json.decodeFromString(ManifestSignature.serializer(), s.bytes.utf8()) }.getOrNull()
          else -> null
        }
        when (val v = verifier.verify(r.bytes, sig) { json.decodeFromString(Manifest.serializer(), it.utf8()) }) {
          is Verification.Rejected -> fail(v.reason)
          is Verification.Accepted -> {
            val next = v.manifest
            val expected = cached ?: bundled?.manifest
            val minSerial = maxOf(m.acceptedSerial, bundled?.manifest?.serial ?: 0L)
            when {
              expected != null && (next.catalog != expected.catalog || next.channel != expected.channel) ->
                fail("catalog/channel mismatch: ${next.catalog}/${next.channel} != ${expected.catalog}/${expected.channel}")
              next.serial < minSerial -> fail("rollback: serial ${next.serial} < $minSerial")
              next.expiresAtEpochMs > 0 && now >= next.expiresAtEpochMs -> fail("expired: ${next.expiresAtEpochMs} <= $now")
              next.minClient > PROTOCOL_LEVEL -> fail("needs client level ${next.minClient}")
              else -> {
                // Remember the verified serial immediately, even if downloads fail or are cancelled.
                // Keep the old ETag and playable manifest until the replacement is ready.
                val bundledBefore = bundledManifest()
                // Persist all accepted withdrawals, even those matching only bundled content.
                kv.put(k("withdrawals"), r.bytes.utf8())
                val previous = cached ?: bundled?.manifest
                val withdrawn = previous?.let { withRevocations(it, next) }
                if (withdrawn != null && withdrawn != previous) {
                  stateLock.withLock {
                    kv.put(k("manifest"), json.encodeToString(Manifest.serializer(), withdrawn))
                    current = withdrawn
                  }
                }
                // Bundle-only withdrawals also change what an already displayed slot may draw.
                if (withdrawn != previous || bundledBefore != bundledManifest()) _revision.update { it + 1 }
                acceptedSerial = next.serial
                putMeta(m.copy(acceptedSerial = acceptedSerial))
                stateLock.withLock { preparing = next }
                try {
                  val prepared = prefetch(next)
                  if (cached != null && !prepared.complete) {
                    if (prepared.added) _revision.update { it + 1 }
                    return@withLock fail("template downloads incomplete; keeping the previous catalog")
                  }
                  stateLock.withLock {
                    kv.put(k("manifest"), r.bytes.utf8())
                    current = next
                  }
                  putMeta(Meta(etag = r.etag, acceptedSerial = next.serial, fetchedAtEpochMs = now))
                  _revision.update { it + 1 }
                  RefreshResult.Updated(next.serial)
                } finally {
                  withContext(NonCancellable) { stateLock.withLock { preparing = null } }
                }
              }
            }
          }
        }
      }
    }
  }

  // --- selection ------------------------------------------------------------------------------

  /**
   * The template for [query], from disk only: the fresh cached manifest, else the stale one (if not
   * past [STALE_GRACE_MS] beyond its expiry), else the bundled catalog. Null means the app draws its
   * native fallback. Never touches the network; [ensure] does for on-demand designs.
   */
  suspend fun resolve(query: TemplateQuery, allowNonAutomaticVariant: Boolean = false): LoadedTemplate? =
    resolveFirst(listOf(query), allowNonAutomaticVariant)?.value

  /**
   * The template for the first of [queries] that has one, with that query's index: [resolve] for a
   * slot that asks most specific first (PROTOCOL.md §5.4). The downloaded catalog answers every
   * query before the bundled one is asked, as for a single query.
   */
  suspend fun resolveFirst(queries: List<TemplateQuery>, allowNonAutomaticVariant: Boolean = false): IndexedValue<LoadedTemplate>? =
    LiveryTrace.async({ "livery:resolve:${queries.firstOrNull()?.let { it.designId ?: it.contract }}" }) {
      resolveFirstUntraced(queries, allowNonAutomaticVariant)
    }

  private suspend fun resolveFirstUntraced(queries: List<TemplateQuery>, allowNonAutomaticVariant: Boolean = false): IndexedValue<LoadedTemplate>? {
    val installed = installedIds()
    // Never draw a skin nobody installed, from the downloaded catalog or the bundled one; a design
    // the query names explicitly is still allowed.
    val automatic = { d: Design -> d.install == InstallPolicy.Always || d.id in installed }
    val m = usable()
    if (m != null) {
      val origin = if (clock.nowEpochMs() < m.expiresAtEpochMs) LoadedTemplate.Origin.Fresh else LoadedTemplate.Origin.Stale
      // Choose among what is on disk, so a preferred template that failed to download never hides
      // a playable cached one. The chosen design first, else the automatic one: never nothing.
      val have = blobs.keys()
      val cached = m.copy(templates = m.templates.filter { t -> t.sha256 in have && t.assets.all { it in have } })
      for ((i, query) in queries.withIndex()) {
        for (q in listOfNotNull(query, query.copy(designId = null).takeIf { query.designId != null })) {
          val e = TemplateSelector.select(cached, q, automatic = automatic, allowNonAutomaticVariant = allowNonAutomaticVariant) ?: continue
          documentBytes(e.sha256) { blobs.get(e.sha256) }?.let { return IndexedValue(i, loaded(m, e, it, origin)) }
        }
      }
    }
    val b = bundled ?: return null
    val bm = bundledManifest() ?: return null
    for ((i, query) in queries.withIndex()) {
      val e = TemplateSelector.select(bm, query, automatic = automatic, allowNonAutomaticVariant = allowNonAutomaticVariant)
        ?: TemplateSelector.select(bm, query.copy(designId = null), automatic = automatic, allowNonAutomaticVariant = allowNonAutomaticVariant)
        ?: continue
      documentBytes(e.sha256) { b.read(e.sha256) }?.let { return IndexedValue(i, loaded(bm, e, it, LoadedTemplate.Origin.Bundled)) }
    }
    return null
  }

  /**
   * The bundled catalog's template with exactly [sha256], when it passes [TemplateSelector.eligible]
   * for [query] and its bytes and assets are bundled: an exact reference (an A2UI message's
   * `sha256`) the app's own catalog vouches for, whatever the downloaded one lists. Never a design
   * the downloaded catalog has revoked.
   */
  suspend fun bundledTemplate(sha256: String, query: TemplateQuery): LoadedTemplate? {
    val b = bundled ?: return null
    val bm = bundledManifest() ?: return null
    val e = bm.templates.firstOrNull { it.sha256 == sha256 && TemplateSelector.eligible(bm, it, query) } ?: return null
    val bytes = documentBytes(e.sha256) { b.read(e.sha256) } ?: return null
    if (e.assets.any { b.read(it) == null }) return null
    return loaded(bm, e, bytes, LoadedTemplate.Origin.Bundled)
  }

  /**
   * Whether automatic selection may pick [designId]: live, and shipped by default (`Always`) or
   * installed. An experiment's design arm is automatic selection, so it uses this too.
   */
  suspend fun automaticallySelectable(designId: String): Boolean {
    val d = (usable() ?: bundledManifest())?.design(designId) ?: return false
    return !d.revoked && (d.install == InstallPolicy.Always || designId in installedIds())
  }

  /** Bumps [revision] so displayed slots observing the repository replan (e.g. after [SlotPlanner.invalidate]). */
  internal fun bumpRevision() {
    _revision.update { it + 1 }
  }

  /**
   * The epoch millisecond after which the answer [resolve] gives now stops holding for age: the cached catalog's
   * expiry plus [STALE_GRACE_MS], or [Long.MAX_VALUE] when the bundled catalog answers (it does not age out).
   */
  internal suspend fun validUntilEpochMs(): Long = usable()?.let { it.expiresAtEpochMs + STALE_GRACE_MS } ?: Long.MAX_VALUE

  /** The cached manifest while it may still be played: until [STALE_GRACE_MS] past its expiry. */
  private suspend fun usable(): Manifest? = manifest()?.takeIf { clock.nowEpochMs() < it.expiresAtEpochMs + STALE_GRACE_MS }

  /**
   * Resolves a feed item's or decision's reference, downloading the blob if needed (on-demand;
   * never inside [CacheOnly], where a missing blob is recorded and the answer is null).
   *
   * An exact reference ([TemplateRef.sha256]) is played exactly or not at all: it must be in the
   * manifest, live, and pass the same eligibility checks as selection ([TemplateSelector.eligible]),
   * and nothing is substituted when it isn't, or when its download fails. A design reference picks
   * that design's template for the player; only a reference that names neither falls back to
   * [resolve].
   */
  suspend fun ensure(ref: TemplateRef, query: TemplateQuery): LoadedTemplate? {
    // A catalog too stale for resolve() is too stale here: same deadline for every slot.
    val m = usable()
    ref.sha256?.let { sha ->
      // The same bytes may be listed for several targets or designs: any entry that matches the
      // reference (and its design, if it names one) and passes the gate will do.
      val catalog = m ?: bundledManifest() ?: return null
      val e = catalog.templates.firstOrNull {
        it.sha256 == sha && (ref.designId == null || it.designId == ref.designId) && TemplateSelector.eligible(catalog, it, query)
      } ?: return null
      if (m == null) {
        val b = bundled ?: return null
        if (e.assets.any { b.read(it) == null }) return null
        return documentBytes(sha) { b.read(sha) }?.let { loaded(catalog, e, it, LoadedTemplate.Origin.Bundled) }
      }
      val bytes = obtain(m, e) ?: return null
      return loaded(m, e, bytes, originOf(m))
    }
    val designId = ref.designId ?: return resolve(query)
    if (m != null) {
      TemplateSelector.select(m, query.copy(designId = designId)) { false }?.let { e ->
        obtain(m, e)?.let { return loaded(m, e, it, originOf(m)) }
      }
    }
    // Offline or not downloadable: the bundled copy of that same design, if the app ships one.
    return resolve(query.copy(designId = designId))?.takeIf { it.entry.designId == designId }
  }

  private fun originOf(m: Manifest) =
    if (clock.nowEpochMs() < m.expiresAtEpochMs) LoadedTemplate.Origin.Fresh else LoadedTemplate.Origin.Stale

  private fun loaded(m: Manifest, e: TemplateEntry, bytes: ByteString, origin: LoadedTemplate.Origin) =
    LoadedTemplate(e, m.design(e.designId), bytes, origin, m.contract(e.contract), m.assetsFor(e))

  // --- install / list / preview ---------------------------------------------------------------

  /**
   * Every live design for [contract], as a picker lists them, with previews and download size.
   * With [facts], a design made for an audience is listed only when one of its audiences matches
   * them, with its [DesignSummary.audience] rank; without, every design is listed.
   */
  suspend fun designs(contract: String, facts: Map<String, String>? = null): List<DesignSummary> {
    val m = manifest() ?: bundled?.manifest ?: return emptyList()
    val installed = installedIds()
    val have = blobs.keys()
    // A design that isn't automatic (a season's) is drawn by an arm, never chosen in a picker.
    return m.designs.filter { it.contract == contract && !it.revoked && it.automatic }.mapNotNull { d ->
      val rank = facts?.let { d.audienceRank(it) }
      if (facts != null && d.audience.isNotEmpty() && rank == null) return@mapNotNull null
      val needed = entriesForTargets(m, d.id)
      DesignSummary(
        design = d,
        previews = (d.previews + needed.flatMap { it.previews }).distinctBy { it.sha256 }
          .map { PreviewRef(it, resolveUrl(source.manifestUrl, m.previewBase + it.fileName)) },
        installed = d.install == InstallPolicy.Always || d.id in installed,
        downloadBytes = needed.filter { it.sha256 !in have }.sumOf { it.bytes } +
          needed.flatMap { m.assetsFor(it) }.distinctBy { it.sha256 }.filter { it.sha256 !in have }.sumOf { it.bytes },
        playable = needed.isNotEmpty(),
        audience = rank,
      )
    }
  }

  /** Downloads [designId] for every configured target, then records it. A failed download installs nothing. */
  suspend fun install(designId: String): Boolean {
    val m = manifest() ?: return false
    val needed = entriesForTargets(m, designId)
    if (needed.isEmpty()) return false
    for (e in needed) if (obtain(m, e) == null) return false
    kv.put(k("installed"), json.encodeToString(SetSerializer, installedIds() + designId))
    _revision.update { it + 1 }
    return true
  }

  suspend fun uninstall(designId: String) {
    kv.put(k("installed"), json.encodeToString(SetSerializer, installedIds() - designId))
    _revision.update { it + 1 }
  }

  suspend fun installedIds(): Set<String> =
    kv.get(k("installed"))?.let { runCatching { json.decodeFromString(SetSerializer, it) }.getOrNull() } ?: emptySet()

  /**
   * A design that isn't installed, playable once: its blob for [query] is downloaded into the
   * cache (evictable, not installed), so the app can show it live with its contract's examples or
   * the person's own data before they commit.
   */
  suspend fun preview(designId: String, query: TemplateQuery): LoadedTemplate? =
    ensure(TemplateRef(designId = designId), query.copy(designId = designId))?.takeIf { it.entry.designId == designId }

  /**
   * Drops cached blobs nothing needs: not installed, not `Always`, not in [keep] (e.g. what visible
   * feed items use). Previewed and on-demand blobs go first; installed ones never.
   *
   * Only blobs this repository downloaded are candidates, so a blob store shared with another
   * catalog keeps that catalog's blobs. When repositories share a store, prune them together with
   * [TemplateRepository.prune] on the companion, so a blob either of them needs survives.
   */
  suspend fun prune(keep: Set<String> = emptySet()) = prune(listOf(this), keep)

  /** Hashes this repository needs on disk: `Always` and installed designs, for every target, with their assets, plus theme font assets. */
  suspend fun retained(): Set<String> {
    val manifests = stateLock.withLock { listOfNotNull(loadCachedLocked(), preparing) }
    val installed = installedIds()
    val entries = manifests.flatMap { m ->
      m.designs.filter { it.install == InstallPolicy.Always || it.id in installed }.flatMap { entriesForTargets(m, it.id) }
    }
    val themeAssets = manifests.flatMap { m -> m.themes.flatMap { it.assets } }
    return (entries.map { it.sha256 } + entries.flatMap { it.assets } + themeAssets).toSet()
  }

  /**
   * An asset's bytes from the cache (or the bundled catalog), e.g. for a player's font or image
   * loader. Only assets of templates this repository handed out are on disk.
   */
  suspend fun asset(sha256: String): ByteString? = blobs.get(sha256) ?: bundled?.read?.invoke(sha256)

  private suspend fun owned(): Set<String> =
    kv.get(k("owned"))?.let { runCatching { json.decodeFromString(SetSerializer, it) }.getOrNull() } ?: emptySet()

  private suspend fun setOwned(owned: Set<String>) = kv.put(k("owned"), json.encodeToString(SetSerializer, owned))

  // --- internals ------------------------------------------------------------------------------

  private data class Prefetched(val added: Boolean, val complete: Boolean)

  /** Downloads what the install policy asks for without publishing a partially ready catalog. */
  private suspend fun prefetch(m: Manifest): Prefetched {
    val installed = installedIds()
    var added = false
    var complete = true
    m.designs.filter { !it.revoked && (it.install == InstallPolicy.Always || it.id in installed) }
      .flatMap { entriesForTargets(m, it.id) }
      .forEach { e ->
        val had = blobs.get(e.sha256) != null && e.assets.all { blobs.get(it) != null }
        if (!had) {
          if (obtain(m, e) != null) added = true else complete = false
        }
      }
    for (sha in m.themes.flatMap { it.assets }.distinct()) {
      if (blobs.get(sha) != null) continue
      val a = m.asset(sha)
      if (a == null) {
        complete = false
        continue
      }
      if (fetchVerified(resolveUrl(source.manifestUrl, m.assetBase + a.fileName), a.sha256, a.bytes) != null) added = true
      else complete = false
    }
    return Prefetched(added, complete)
  }

  private fun selectTheme(
    manifest: Manifest,
    mode: String,
    theme: String?,
    facts: Map<String, String>,
  ): LoadedTheme? {
    fun order(list: List<ee.schimke.livery.protocol.ThemePack>): ee.schimke.livery.protocol.ThemePack? =
      list.minWithOrNull(
        compareBy<ee.schimke.livery.protocol.ThemePack> { if (theme != null && it.id == theme) 0 else 1 }
          .thenBy { it.id },
      )

    fun pick(pool: List<ee.schimke.livery.protocol.ThemePack>): ee.schimke.livery.protocol.ThemePack? {
      if (pool.isEmpty()) return null
      val (targeted, general) = pool.partition { it.audience.isNotEmpty() }
      val ranked = targeted.mapNotNull { t -> t.audienceRank(facts)?.let { t to it } }
      ranked.maxOfOrNull { it.second }?.let { top ->
        order(ranked.filter { it.second == top }.map { it.first })?.let { return it }
      }
      return order(general)
    }
    val candidates = if (theme != null) {
      manifest.themes.filter { it.mode == mode && (it.id == theme || it.group == theme) }
    } else {
      manifest.themes.filter { it.automatic && it.mode == mode }
    }
    val pack = pick(candidates) ?: return null
    val resolvedAssets = pack.assets.mapNotNull(manifest::asset)
    return LoadedTheme(pack, Bindings(pack.values), resolvedAssets)
  }


  private fun entriesForTargets(m: Manifest, designId: String): List<TemplateEntry> =
    m.templatesFor(designId).filter { e -> !e.revoked && targets.any { e.target.fits(it) && e.bytes <= it.maxBytes } }

  /**
   * The template's bytes once it and every asset it needs are on disk, downloading what is missing
   * (each verified by size and hash). Null if anything can't be had: a template is never handed
   * out without its fonts and images.
   */
  private suspend fun obtain(m: Manifest, e: TemplateEntry): ByteString? {
    // A render on a deadline: download nothing, and tell the host what to fetch afterwards.
    currentCoroutineContext()[CacheOnly]?.let { cacheOnly ->
      val complete = blobs.get(e.sha256)?.takeIf { e.assets.all { blobs.get(it) != null } }
      if (complete == null) cacheOnly.miss { obtain(m, e) != null }
      return complete
    }
    for (sha in e.assets) {
      if (blobs.get(sha) != null) continue
      val a = m.asset(sha) ?: return null
      fetchVerified(resolveUrl(source.manifestUrl, m.assetBase + a.fileName), a.sha256, a.bytes) ?: return null
    }
    return blobs.get(e.sha256) ?: fetchVerified(resolveUrl(source.manifestUrl, m.blobBase + e.sha256 + ".rc"), e.sha256, e.bytes)
  }

  private suspend fun fetchVerified(url: String, sha256: String, size: Long): ByteString? {
    val r = fetcher.get(url, null) as? FetchResult.Ok ?: return null
    if (r.bytes.size.toLong() != size || crypto.sha256Hex(r.bytes) != sha256) return null
    blobs.put(sha256, r.bytes)
    setOwned(owned() + sha256)
    return r.bytes
  }


  companion object {
    /**
     * The protocol level this client implements; manifests set `minClient` against it. Level 2
     * added resources (assets, fonts, the image proxy): a level-1 client would hand out templates
     * without them, so catalogs that use them require level 2. Level 3 added contract minors
     * (`requiresMinor`, `TemplateQuery.minor`): a catalog whose minor policy is strict requires it.
     * Level 4 added experiments: a catalog with placement rules limited to an arm requires it.
     * Level 5 added secondary screens: a catalog with `present` actions or screen rules requires it.
     * Level 6 added designs that aren't automatic: a catalog with one requires it.
     * Level 9 added design audiences: a catalog with a design that has one requires it.
     */
    const val PROTOCOL_LEVEL: Int = 9
    val BACKOFF_MS = longArrayOf(60_000, 3_600_000, 4 * 3_600_000, 24 * 3_600_000)
    const val STALE_GRACE_MS: Long = 30L * 24 * 3_600_000
    /**
     * Prunes [repositories] that share one blob store: a blob goes only when one of them downloaded
     * it and none of them retains it.
     */
    suspend fun prune(repositories: List<TemplateRepository>, keep: Set<String> = emptySet()) {
      val retained = repositories.flatMap { it.retained() }.toSet() + keep
      for (r in repositories) {
        val owned = r.owned()
        val drop = owned - retained
        drop.forEach { r.blobs.delete(it) }
        r.setOwned(owned - drop)
      }
    }

    val DefaultJson = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val SetSerializer = SetSerializer(String.serializer())
  }
}
