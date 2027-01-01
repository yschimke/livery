package ee.schimke.livery.embed

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ee.schimke.livery.a2ui.A2uiPlanner
import ee.schimke.livery.a2ui.LiveryA2ui
import ee.schimke.livery.client.BlobStore
import ee.schimke.livery.client.Clock
import ee.schimke.livery.client.Crypto
import ee.schimke.livery.client.Decider
import ee.schimke.livery.client.EventSink
import ee.schimke.livery.client.Fetcher
import ee.schimke.livery.client.ImageResolver
import ee.schimke.livery.client.KeyValueStore
import ee.schimke.livery.client.KtorDecider
import ee.schimke.livery.client.KtorFetcher
import ee.schimke.livery.client.RedirectingFetcher
import ee.schimke.livery.client.SlotPlanner
import ee.schimke.livery.client.StaticSource
import ee.schimke.livery.client.TemplateRepository
import ee.schimke.livery.client.TrustPolicy
import ee.schimke.livery.client.TrustedKey
import ee.schimke.livery.client.defaultHttpClient
import ee.schimke.livery.compose.LiveryResources
import ee.schimke.livery.instantiate.AgentBytesPolicy
import ee.schimke.livery.instantiate.DocumentAdmission
import ee.schimke.livery.instantiate.RiskyFeature
import ee.schimke.livery.protocol.Contract
import ee.schimke.livery.protocol.TemplateEvent
import io.ktor.client.HttpClient
import kotlin.concurrent.Volatile
import kotlin.io.encoding.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString

/** What a session needs of the device. [stores] is given a name that is its own per catalog and keys. */
class EmbedPlatform(
  val crypto: Crypto,
  val stores: (name: String) -> Stores,
  val clock: Clock,
  val bundled: (path: String) -> TemplateRepository.Bundled? = { null },
  /** Serves catalog URLs that aren't `https:` (a file, an asset); for tests and development. */
  val local: Fetcher? = null,
  /** Answers agents' queries in place of the configuration's decision endpoint; for tests. */
  val decider: Decider? = null,
) {
  class Stores(val blobs: BlobStore, val values: KeyValueStore)
}

/**
 * One catalog, for as many cards ([LiveryEmbedCard]) as the app shows. Everything crosses as JSON
 * text, so a bridge only forwards strings.
 */
class LiveryEmbedSession private constructor(
  internal val config: EmbedConfig,
  internal val repository: TemplateRepository,
  internal val planner: A2uiPlanner,
  internal val images: ImageResolver,
  internal val clock: Clock,
  private val emitter: Emitter,
  private val http: HttpClient,
  private val decider: KtorDecider?,
) {
  internal val events: EventSink get() = emitter
  internal val resources = LiveryResources(repository, images)
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  private val planningThread = Dispatchers.Default.limitedParallelism(1)

  /** Uses the planner for one card at a time: it keeps what it waits for in plain maps, and cards plan at once. */
  internal suspend fun <T> planning(use: suspend A2uiPlanner.() -> T): T = withContext(planningThread) { planner.use() }

  /**
   * Livery's events (impressions, viewability, actions, errors), each a `TemplateEvent` as JSON, for
   * the app's analytics. Those emitted before there is a listener are kept for it.
   */
  var onEvent: ((String) -> Unit)?
    get() = emitter.listener
    set(value) { emitter.listen(value) }

  /** Fetches the catalog again: `Updated`, `NotModified`, or what failed. Cards on screen choose again. */
  suspend fun refresh(): String = repository.refresh(force = true)::class.simpleName.orEmpty()

  /**
   * The A2UI components this device can draw now: `[{name, contract, description, schema,
   * properties: [{key, kind, required, properties?}], setInputs}]`.
   */
  suspend fun components(): String = buildJsonArray {
    for (spec in planner.playable().map { LiveryA2ui.component(it) }) add(buildJsonObject {
      put("name", spec.name)
      put("contract", spec.contract.ref)
      put("description", spec.description)
      put("schema", spec.schema())
      put("properties", JsonArray(spec.properties.map { p ->
        buildJsonObject {
          put("key", p.key); put("kind", p.kind.name); put("required", p.required)
          if (p.properties.isNotEmpty()) put("properties", JsonArray(p.properties.map { JsonPrimitive(it.key) }))
        }
      }))
      put("setInputs", JsonArray(LiveryA2ui.setInputs(spec.contract).map(::JsonPrimitive)))
    })
  }.toString()

  /** The A2UI catalog JSON of [components], as `livery build --a2ui` writes it: what an agent is told. */
  suspend fun catalogSchema(catalogId: String): String = LiveryA2ui.catalogSchema(catalogId, planner.playable()).toString()

  internal suspend fun contract(request: EmbedRequest): Contract? {
    val revision = repository.revision.value
    val contracts = LiveryA2ui.newestMinors(repository.current()?.contracts.orEmpty())
    known = revision to contracts
    return find(request, contracts)
  }

  /** The contracts [contract] last read, and the catalog revision it read them at. */
  @Volatile private var known: Pair<Long, List<Contract>>? = null

  /** [contract] from memory: null until a card of this catalog revision has asked. */
  internal fun contractNow(request: EmbedRequest): Contract? =
    known?.takeIf { it.first == repository.revision.value }?.let { find(request, it.second) }

  private fun find(request: EmbedRequest, contracts: List<Contract>) =
    if (request.contract != null) contracts.firstOrNull { it.ref == request.contract }
    else contracts.firstOrNull { LiveryA2ui.componentName(it) == request.component }

  /** Cards on screen watch this: a closed session draws nothing more. */
  internal var closed by mutableStateOf(false)
    private set

  fun close() {
    closed = true
    scope.cancel()
    planner.close()
    decider?.close()
    http.close()
  }

  internal class Emitter : EventSink {
    private val kept = ArrayDeque<String>()
    var listener: ((String) -> Unit)? = null
      private set

    fun listen(to: ((String) -> Unit)?) {
      listener = to
      if (to != null) while (kept.isNotEmpty()) to(kept.removeFirst())
    }

    override fun emit(event: TemplateEvent) {
      val text = EmbedJson.encodeToString(TemplateEvent.serializer(), event)
      listener?.invoke(text) ?: run {
        kept += text
        if (kept.size > MAX_KEPT) kept.removeFirst()
      }
    }
  }

  companion object {
    private const val MAX_KEPT = 256

    /**
     * Opens [config] (an [EmbedConfig] as JSON). A device that has the catalog already opens at once
     * and refreshes behind it; a first start waits for the download. Without a network it opens with
     * what there is, which may be nothing: [components] is then empty until a [refresh].
     */
    suspend fun open(config: String, platform: EmbedPlatform): LiveryEmbedSession {
      val c = EmbedJson.decodeFromString(EmbedConfig.serializer(), config)
      require(c.keys.isNotEmpty() || c.unsigned) { "a catalog needs a trusted key, or unsigned: true for development" }
      val keys = c.keys.map { TrustedKey(it.keyId, Base64.decode(it.publicKey).toByteString(), it.contracts) }
      // Trust is part of the name: what an unsigned session stored can never be read by a signed one.
      val name = EmbedJson.encodeToString(EmbedConfig.serializer(), EmbedConfig(c.catalog, c.keys, c.unsigned, capabilities = c.capabilities))
        .encodeUtf8().sha256().hex().take(32)
      val stores = platform.stores(name)
      val http = defaultHttpClient()
      val fetcher: RedirectingFetcher = KtorFetcher(http, local = platform.local)
      val emitter = Emitter()
      val repository = TemplateRepository(
        StaticSource(c.catalog), fetcher, platform.crypto,
        if (keys.isEmpty()) TrustPolicy.AllowUnsigned else TrustPolicy.Signed(keys),
        stores.blobs, stores.values, platform.clock, listOf(c.capabilities), bundled = c.bundled?.let(platform.bundled),
      )
      val documents = if (c.agentBytes == null && keys.isEmpty()) null else DocumentAdmission(
        platform.crypto, keys,
        signedFeatures = c.signedFeatures.mapNotNull(RiskyFeature::fromWire).toSet(),
        agentBytes = c.agentBytes?.let { AgentBytesPolicy(it.contracts, it.maxBytes, it.allowedKinds) },
      )
      val decider = c.decisionEndpoint?.let { KtorDecider(it, http) }
      val planner = A2uiPlanner(
        repository, SlotPlanner(repository, emitter, platform.clock), c.capabilities, platform.clock, documents,
        documentFetcher = fetcher, decider = platform.decider ?: decider,
        decisionContext = c.decisionContext?.let { context -> { context.copy(nowEpochMs = platform.clock.nowEpochMs()) } },
      )
      val images = ImageResolver(repository, fetcher, platform.crypto, directHosts = c.imageHosts)
      val session = LiveryEmbedSession(c, repository, planner, images, platform.clock, emitter, http, decider)
      try {
        // A saved manifest alone isn't a catalog that can draw: its downloads may have been cut short.
        if (planner.playable().isEmpty()) repository.refresh()
        else session.scope.launch {
          try { repository.refresh() } catch (e: CancellationException) { throw e } catch (_: Exception) { /* What is cached still draws. */ }
        }
      } catch (e: Throwable) {
        session.close()
        throw e
      }
      return session
    }
  }
}
