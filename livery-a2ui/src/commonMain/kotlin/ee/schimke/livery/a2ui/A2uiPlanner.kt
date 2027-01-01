package ee.schimke.livery.a2ui

import ee.schimke.livery.client.BindResult
import ee.schimke.livery.client.CacheOnly
import ee.schimke.livery.client.Clock
import ee.schimke.livery.client.ContractBinder
import ee.schimke.livery.client.Decider
import ee.schimke.livery.client.DecisionContext
import ee.schimke.livery.client.DecisionRequest
import ee.schimke.livery.client.LoadedTemplate
import ee.schimke.livery.client.PlanResult
import ee.schimke.livery.client.RedirectingFetcher
import ee.schimke.livery.client.RenderPlan
import ee.schimke.livery.client.SlotPlanner
import ee.schimke.livery.client.TemplateQuery
import ee.schimke.livery.client.TemplateRepository
import ee.schimke.livery.instantiate.Admission
import ee.schimke.livery.instantiate.DocumentAdmission
import ee.schimke.livery.instantiate.NamedDocuments
import ee.schimke.livery.protocol.Contract
import ee.schimke.livery.protocol.ManifestSignature
import ee.schimke.livery.protocol.PlayerCapabilities
import ee.schimke.livery.protocol.Target
import ee.schimke.livery.protocol.TemplateEntry
import kotlin.io.encoding.Base64
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okio.ByteString
import okio.ByteString.Companion.toByteString

/**
 * From an agent's component to a [RenderPlan], for a host that is not A2UI's Compose renderer: the
 * web (`livery-web`) and the React Native and Flutter bridge (`livery-embed`). The planner picks and
 * binds a catalog template, or the agent's own document is admitted ([DocumentAdmission]), or a
 * query is answered. Planning never waits on the network: [fetchPending] does, off the render path.
 */
class A2uiPlanner(
  val repository: TemplateRepository,
  private val planner: SlotPlanner,
  val capabilities: PlayerCapabilities,
  private val clock: Clock,
  private val documents: DocumentAdmission? = null,
  documentHosts: ((String) -> Boolean)? = null,
  documentFetcher: RedirectingFetcher? = null,
  private val decider: Decider? = null,
  private val decisionContext: (() -> DecisionContext)? = null,
) {
  /**
   * The space the component gets, its theme roles, the [decisionId] its events carry, and the app's
   * own [facts] ([TemplateQuery.facts]), which an agent never gives.
   */
  data class Space(
    val widthDp: Int? = null,
    val heightDp: Int? = null,
    val themeArgb: Map<String, Long> = emptyMap(),
    val decisionId: String? = null,
    val theme: String? = null,
    val facts: Map<String, String> = emptyMap(),
  )

  sealed interface Planned {
    data class Ready(val plan: RenderPlan) : Planned

    /** A document is not on the device yet: [fetchPending], then plan again. */
    data class Waiting(val reason: String) : Planned

    /** Nothing can draw; tell the agent [reason]. */
    data class Refused(val reason: String) : Planned
  }

  /**
   * The contracts worth advertising: one per major, those the repository can resolve a template for
   * now, from disk alone.
   */
  suspend fun playable(): List<Contract> {
    val manifest = repository.current() ?: return emptyList()
    return LiveryA2ui.newestMinors(manifest.contracts).filter { repository.resolve(TemplateQuery(it.ref, capabilities)) != null }
  }

  private val named = NamedDocuments(repository, documents, documentFetcher, documentHosts)
  private data class NamedKey(val template: A2uiTemplate.Named, val query: TemplateQuery)
  private data class NamedAnswer(val template: LoadedTemplate?, val retryAtEpochMs: Long = Long.MAX_VALUE)
  private data class QueryKey(val component: String?, val request: DecisionRequest)
  private val namedAnswers = LinkedHashMap<NamedKey, NamedAnswer>()
  private val pendingNames = LinkedHashMap<NamedKey, Contract>()
  private val queries = LinkedHashMap<QueryKey, A2uiDecision>()
  private val pendingQueries = LinkedHashSet<A2uiDecision>()

  /** Whether [fetchPending] has anything to fetch. */
  val hasPending: Boolean get() = pendingNames.isNotEmpty() || pendingQueries.isNotEmpty()
  private fun <K, V> trim(map: MutableMap<K, V>) { while (map.size > 128) map.remove(map.keys.first()) }

  /** Fetches queued documents/decisions off the render path; render again after completion. */
  suspend fun fetchPending(): Boolean {
    val names = pendingNames.toMap()
    pendingNames.clear()
    val asked = pendingQueries.toList()
    pendingQueries.clear()
    var documentsOk = true
    for ((key, contract) in names) {
      val t = key.template
      val loaded = named.load(t.sha256, t.url, t.signature, contract, key.query)
      documentsOk = documentsOk && loaded != null
      // Catalog documents live in the repository, signed standalone ones in this bounded session cache.
      if (loaded == null) namedAnswers[key] = NamedAnswer(null, clock.nowEpochMs() + NAMED_RETRY_MS)
      else if (loaded.design == null) namedAnswers[key] = NamedAnswer(loaded)
      trim(namedAnswers)
    }
    for (answer in asked) decider?.let { answer.fetch(it, repository, clock) }
    return (names.isNotEmpty() || asked.isNotEmpty()) && documentsOk
  }

  /**
   * Plans [contract] with an agent's [props] (its inputs and lists as A2UI resolved them, `design`,
   * `variant`, `template`) in [space]. Cache only: what is not on the device answers [Planned.Waiting].
   */
  suspend fun plan(contract: Contract, props: JsonObject, space: Space = Space()): Planned {
    return when (val p = choose(contract, props, dataset(contract, props, space), space)) {
      is RenderPlan -> Planned.Ready(p)
      is Planned -> p
      else -> Planned.Refused(p.toString())
    }
  }

  /**
   * [plan] from memory, for a slot's `planNow`: the plan when a component of the same kind was planned at this catalog
   * revision, otherwise null ([SlotPlanner.forAppDataNow]). A component whose `template` names its own document has none.
   */
  fun planNow(contract: Contract, props: JsonObject, space: Space = Space()): RenderPlan? {
    if (LiveryA2ui.TEMPLATE in props) return null
    return planner.forAppDataNow(query(contract, props, space), dataset(contract, props, space), decisionId = space.decisionId)?.plan
  }

  private fun dataset(contract: Contract, props: JsonObject, space: Space) =
    JsonObject(LiveryA2ui.dataset(contract, props.mapValues { it.value }) + LiveryA2ui.themeValues(contract, space.themeArgb))

  private fun query(contract: Contract, props: JsonObject, space: Space) = TemplateQuery(
    contract.ref, capabilities, widthDp = space.widthDp, heightDp = space.heightDp, theme = space.theme,
    designId = props.str(LiveryA2ui.DESIGN), variant = props.str(LiveryA2ui.VARIANT), minor = contract.minor, facts = space.facts,
  )

  /** A [RenderPlan], a [Planned], or why there is neither. */
  private suspend fun choose(contract: Contract, props: JsonObject, dataset: JsonObject, space: Space): Any {
    val query = query(contract, props, space)
    if (LiveryA2ui.TEMPLATE in props) {
      when (val t = A2uiTemplate.parse(props.getValue(LiveryA2ui.TEMPLATE))) {
        is A2uiTemplate.Invalid -> return t.reason
        is A2uiTemplate.Inline -> return inline(contract, props.getValue(LiveryA2ui.TEMPLATE), dataset, space.decisionId)
        is A2uiTemplate.Named -> {
          val key = NamedKey(t, query)
          // Catalog plans are checked again on each render, including revocations and eligibility.
          val cacheOnly = CacheOnly()
          val local = withContext(cacheOnly) { named.load(t.sha256, t.url, t.signature, contract, query, network = false) }
          val answer = namedAnswers[key]?.takeUnless { it.template == null && clock.nowEpochMs() >= it.retryAtEpochMs }
          if (answer == null) namedAnswers.remove(key)
          val loaded = local ?: answer?.template?.takeUnless { repository.current()?.templates?.any { entry -> entry.sha256 == t.sha256 } == true }
          if (loaded != null) return when (val b = ContractBinder.bind(contract, dataset)) {
            is BindResult.Ok -> RenderPlan(loaded, contract, b.bindings, decisionId = space.decisionId)
            is BindResult.Invalid -> "invalid data: " + b.problems.joinToString { "${it.name}: ${it.message}" }
          }
          if (answer != null) return "named document unavailable or refused"
          if (t.signature == null && cacheOnly.misses == 0) return "${t.sha256} is in no trusted catalog for ${contract.ref}"
          if (t.signature != null && !named.allows(t.url ?: repository.documentUrl(t.sha256))) return "named document URL is not on a host the page's catalog uses"
          pendingNames[key] = contract
          return Planned.Waiting("fetching ${t.sha256}")
        }
        is A2uiTemplate.Query -> {
          val context = decisionContext?.invoke()?.copy(nowEpochMs = 0)
          if (decider != null && context != null) {
            val key = QueryKey(space.decisionId, DecisionRequest(query, t.params, context))
            val answer = queries[key]?.takeUnless { it.expired(clock.nowEpochMs()) }
              ?: A2uiDecision(key.request).also { queries[key] = it; trim(queries) }
            if (!answer.completed) pendingQueries += answer
            answer.decision?.let { d ->
              val themed = d.copy(data = JsonObject(d.data + LiveryA2ui.themeValues(contract, space.themeArgb)))
              val chosen = withContext(CacheOnly()) { planner.forDecision(query, themed, decisionId = space.decisionId ?: d.decisionId) }
              if (chosen is PlanResult.Ready) return chosen.plan
            }
          }
          return when (val auto = planner.forAppData(query.copy(designId = null), dataset, decisionId = space.decisionId)) {
            is PlanResult.Ready -> auto.plan
            is PlanResult.Fallback -> auto.reason
          }
        }
      }
    }
    return when (val r = planner.forAppData(query, dataset, decisionId = space.decisionId)) {
      is PlanResult.Ready -> r.plan
      is PlanResult.Fallback -> r.reason
    }
  }

  /**
   * The document the agent sent (PROTOCOL.md §3.4), as `LiveryA2uiComponent` reads it: exactly it
   * or nothing, never a catalog design in its place. A `template` that is there but malformed is
   * refused, and a signature that is there must verify.
   */
  private suspend fun inline(contract: Contract, template: JsonElement, dataset: JsonObject, decisionId: String?): Any {
    val t = template as? JsonObject ?: return "template must be {\"inline\": <base64>, \"signature\"?} or {\"sha256\", \"url\"?, \"signature\"?}"
    val text = t.str("inline") ?: return "template needs inline: the document as base64"
    val bytes = runCatching { Base64.decode(text).toByteString() }.getOrNull() ?: return "inline is not base64"
    val signature = when (val s = signatureOf(t)) {
      is String -> return s
      else -> s as ManifestSignature?
    }
    return admitted(contract, bytes, signature, dataset, decisionId)
  }

  /** `{"signature": {keyId, signature, alg?}}`'s signature, null when there is none, or why it is malformed. */
  private fun signatureOf(t: JsonObject): Any? {
    if ("signature" !in t) return null
    val s = t["signature"] as? JsonObject ?: return "signature must be {\"keyId\", \"signature\", \"alg\"?}"
    val alg = if ("alg" in s) s.str("alg") ?: return "signature alg must be a string" else "Ed25519"
    val keyId = s.str("keyId")
    val value = s.str("signature")
    if (keyId == null || value == null) return "signature needs keyId and signature"
    return ManifestSignature(alg = alg, keyId = keyId, signature = value)
  }

  /** [bytes] through [DocumentAdmission], then bound: the agent's own document, as it was sent. */
  private suspend fun admitted(contract: Contract, bytes: ByteString, signature: ManifestSignature?, dataset: JsonObject, decisionId: String?, expected: String? = null): Any {
    val admission = documents?.admit(bytes, contract, signature) ?: return "the page accepts no documents sent with a message"
    val admitted = when (admission) {
      is Admission.Refused -> return admission.reason
      is Admission.Admitted -> admission
    }
    if (expected != null && admission.sha256 != expected) return "the document fetched is not $expected"
    val bindings = when (val b = ContractBinder.bind(contract, dataset)) {
      is BindResult.Invalid -> return "invalid data: " + b.problems.joinToString { "${it.name}: ${it.message}" }
      is BindResult.Ok -> b.bindings
    }
    // Its events say whose bytes these were, so analytics never mix them with reviewed designs.
    val label = admitted.signedBy?.let { "a2ui:signed:$it" } ?: "a2ui:unsigned"
    val entry = TemplateEntry(admitted.sha256, admitted.bytes.size.toLong(), label, contract.ref, Target(capabilities.surface, capabilities.maxRcApiLevel))
    return RenderPlan(LoadedTemplate(entry, null, admitted.bytes, LoadedTemplate.Origin.Fresh, contract), contract, bindings, decisionId = decisionId)
  }

  /** Forgets every answer and everything pending. */
  fun close() { namedAnswers.clear(); pendingNames.clear(); queries.clear(); pendingQueries.clear() }

  private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

  private companion object {
    const val NAMED_RETRY_MS = 30_000L
  }
}
