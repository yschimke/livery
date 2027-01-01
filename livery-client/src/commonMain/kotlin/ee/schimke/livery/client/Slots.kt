package ee.schimke.livery.client

import ee.schimke.livery.protocol.AssetEntry
import ee.schimke.livery.protocol.Contract
import ee.schimke.livery.protocol.Decision
import ee.schimke.livery.protocol.FeedItem
import ee.schimke.livery.protocol.TemplateEvent
import ee.schimke.livery.protocol.TemplateRef
import kotlinx.serialization.json.JsonObject
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * Everything a player needs for one slot: the document, the values to push (or bake in), and who
 * to tell about it. Platform modules turn this into a composable, a View, RemoteViews, or a Wear
 * widget document; this layer stays platform-free.
 */
data class RenderPlan(
  val template: LoadedTemplate,
  val contract: Contract,
  val bindings: Bindings,
  val decision: Decision? = null,
  val feedItem: FeedItem? = null,
  /** Experiment → arm for every experiment that shaped this plan (the decision's, a design arm's): on every event. */
  val experiments: Map<String, String> = decision?.experiments.orEmpty(),
  /**
   * The id every event carries: the decision's by default, or a host override such as an A2UI
   * component's `a2ui:<surfaceId>/<componentId>`. [decision] retains the original server identity.
   */
  val decisionId: String? = decision?.decisionId,
)

/**
 * A stable tag for the node a plan draws in, for tools that name a tapped node by its tag (UI tests,
 * Sentry, Datadog): `livery:<placement, or the contract>:<design>`. The same on every platform.
 */
val RenderPlan.slotTag: String get() = "livery:${decision?.placement ?: template.entry.contract}:${template.entry.designId}"

sealed interface PlanResult {
  data class Ready(val plan: RenderPlan) : PlanResult
  /** Draw the app's native fallback (or nothing), and report why. */
  data class Fallback(val reason: String) : PlanResult
}

fun interface EventSink {
  fun emit(event: TemplateEvent)
}

/**
 * Turns "what goes here" into a [RenderPlan] for the three ways data arrives: the app's own (live
 * content), a decision (ads, promotions), or a feed item. All three end at the same contract gate.
 *
 * With [experiments], a slot whose query names no design draws the design the user's experiment arm
 * picks for the contract (PROTOCOL.md §8.1); an arm that picks none (a control) draws the usual
 * choice. Either way the plan carries the arm, and its exposure is reported when it draws, through
 * [Experiments.sink].
 */
@OptIn(ExperimentalAtomicApi::class)
class SlotPlanner(
  private val repository: TemplateRepository,
  private val events: EventSink,
  private val clock: Clock,
  private val experiments: Experiments? = null,
) {
  /**
   * What each kind of slot chose, and the catalog revision and deadline it holds until: what [forAppDataNow] plans from. A kind
   * is its queries as [Carried.kind] reduces them.
   */
  private val chosen = AtomicReference<Map<List<TemplateQuery>, Chosen>>(emptyMap())

  /** The tags the catalog's live designs carry, per contract, at one revision: what reduces queries to a kind. */
  private val carried = AtomicReference<Carried?>(null)

  /**
   * What single queries choose, from [prepareTagged]: whether each has a template of its own, and the choice it makes. What
   * [forAppDataNow] composes a kind from when no slot of that kind was planned yet.
   */
  private val answers = AtomicReference<Map<TemplateQuery, Answer>>(emptyMap())

  /** The template each decided reference loaded, per query: what [forDecisionNow] plans from. */
  private val decided = AtomicReference<Map<Pair<TemplateQuery, TemplateRef>, Chosen>>(emptyMap())

  private fun answer(query: TemplateQuery, answer: Answer) {
    while (true) {
      val current = answers.load()
      val next = LinkedHashMap<TemplateQuery, Answer>(current.size + 1)
      next.putAll(current)
      next.remove(query)
      next[query] = answer
      while (next.size > MAX_ANSWERS) next.remove(next.keys.first())
      if (answers.compareAndSet(current, next)) return
    }
  }

  private fun keep(kind: List<TemplateQuery>, choice: Chosen) {
    while (true) {
      val current = chosen.load()
      val next = LinkedHashMap<List<TemplateQuery>, Chosen>(current.size + 1)
      next.putAll(current)
      next.remove(kind)
      next[kind] = choice
      while (next.size > MAX_CHOSEN) next.remove(next.keys.first())
      if (chosen.compareAndSet(current, next)) return
    }
  }

  /** The tags the catalog carries at [revision], read once per revision. */
  private suspend fun carried(revision: Long): Carried =
    carried.load()?.takeIf { it.revision == revision } ?: Carried(revision, repository.carriedTags()).also { carried.store(it) }

  /**
   * [forAppData] from memory, for [LiverySlot]'s `planNow`: the plan when the template [query] chooses is already known at this
   * catalog revision, otherwise null. See [forAppDataNow] with queries.
   */
  fun forAppDataNow(query: TemplateQuery, data: JsonObject, extra: Bindings = Bindings.EMPTY, decisionId: String? = null): PlanResult.Ready? =
    forAppDataNow(listOf(query), data, extra, decisionId)

  /**
   * [forAppData] for [queries] from memory, for [LiverySlot]'s `planNow`: the plan when a slot of the same kind was planned (or
   * [prepareAppData]) at this catalog revision and [data] fits its contract, otherwise null. It never suspends and reads nothing
   * from the disk, so a slot can plan new data in the composition that has it and draw it in that frame, not a frame later: a card
   * scrolling into a list draws its design, not the app's fallback while it plans.
   *
   * A slot's kind is its queries less those no template can answer: a query whose tags no live design or template of the
   * contract carries chooses nothing, so a card asking first for a design made for its own item (`session=<id>`) is the same
   * kind as every other card when the catalog has none for it. A plan an experiment's arm shaped is remembered with its arm,
   * until the next start or end of an experiment over the contract.
   *
   * With [lessSpecific], a kind not planned yet draws the nearest less specific kind that was: the queries without their most
   * specific first. A card made for its own item (a keynote's) then draws the slot's usual design for the frames its own takes
   * to plan, never the app's fallback, and changes to its own when the usual plan, which still runs, has it ready.
   *
   * Null means "plan the usual way": no plan of the kind yet, a catalog change or one that aged out, or data the contract
   * rejects (the usual plan reports it). The plan assumes the experiment context it was planned in; the usual plan behind it
   * replaces it when that changed.
   */
  fun forAppDataNow(
    queries: List<TemplateQuery>,
    data: JsonObject,
    extra: Bindings = Bindings.EMPTY,
    decisionId: String? = null,
    lessSpecific: Boolean = false,
  ): PlanResult.Ready? {
    if (queries.isEmpty()) return null
    val revision = repository.revision.value
    val tags = carried.load()?.takeIf { it.revision == revision } ?: return null
    val kind = tags.kind(queries)
    val known = chosen.load()
    val now = clock.nowEpochMs()
    val candidates = if (lessSpecific) kind.indices.map { kind.subList(it, kind.size) } else listOf(kind)
    val choice = candidates.firstNotNullOfOrNull { k ->
      known[k]?.takeIf { it.revision == revision && now < it.deadline } ?: composed(k, queries.last(), revision, now)
    } ?: return null
    val template = choice.template
    val contract = template.contract ?: return null
    val bound = ContractBinder.bind(contract, data) as? BindResult.Ok ?: return null
    return PlanResult.Ready(RenderPlan(template, contract, bound.bindings + extra, null, null, choice.arms, decisionId))
  }

  /**
   * Chooses, without data, the template [forAppData] would draw for [queries], and remembers it for [forAppDataNow]: for a slot
   * a screen is about to show (a page's header), so its first frame is its design, not the app's fallback. Returns the template,
   * for the host to ready ([LiveryResources.readyToDraw]), or null when none would draw.
   */
  suspend fun prepareAppData(queries: List<TemplateQuery>): LoadedTemplate? {
    require(queries.isNotEmpty()) { "no queries" }
    require(queries.all { it.contract == queries[0].contract }) { "queries for more than one contract" }
    val revision = repository.revision.value
    val kind = carried(revision).kind(queries)
    val found = repository.resolveFirst(queries)
    val choice = choose(found?.let { queries[it.index] } ?: queries.last(), found?.value) ?: return null
    keep(kind, choice.copy(revision = revision))
    return choice.template
  }

  /**
   * [prepareAppData] for [query] and for every design the catalog has for one tag more: [query] with each tag (name to value)
   * a live design or template of its contract carries, beyond the tags [query] already names. Call it when a catalog loads or a
   * screen is coming, for a slot that asks first for a design made for its item, then its track, then the usual one
   * ([forAppData] with queries): afterwards [forAppDataNow] plans any such slot from memory, a keynote's card in the keynote's
   * own design, not only the kinds of slot already planned.
   *
   * Returns the templates those queries choose, each once, for the host to ready ([LiveryResources.readyToDraw]); a tag whose
   * query chooses nothing (its design is for another player) adds none. Once per catalog revision is enough: a refreshed
   * catalog, an uninstall, or an experiment starting or ending over the contract means preparing again.
   */
  suspend fun prepareTagged(query: TemplateQuery): List<LoadedTemplate> {
    val revision = repository.revision.value
    val carried = carried(revision)
    // [query] last: the answers are bounded, oldest out first, and every slot of the kind needs its answer.
    val variants = carried.of(query.contract)
      .filter { (name, _) -> name !in query.tags }
      .map { (name, value) -> query.copy(tags = query.tags + (name to value)) } + query
    // Each document once per set of assets it draws with: two designs can share a document's bytes but not its fonts.
    val ready = LinkedHashMap<Pair<String, List<AssetEntry>>, LoadedTemplate>()
    for (q in variants) {
      val found = repository.resolve(q)
      val choice = choose(q, found)?.copy(revision = revision)
      // A query with no template of its own still answers: a slot asking for it draws the next query's choice.
      val deadline = choice?.deadline ?: minOf(repository.validUntilEpochMs(), experiments?.changesAfter(q.contract) ?: Long.MAX_VALUE)
      answer(q, Answer(revision, deadline, found != null, found?.origin == LoadedTemplate.Origin.Bundled, choice))
      // Every choice, an arm's for a tag with no usual template of its own included: a slot asking only for it draws it.
      choice?.template?.let { ready.getOrPut(it.entry.sha256 to it.assets) { it } }
    }
    return ready.values.toList()
  }

  /**
   * [kind]'s choice from the single queries [prepareTagged] answered, when every one of them was answered at [revision]: the
   * choice [forAppData] makes for it. As in [TemplateRepository.resolveFirst], the downloaded catalog answers every query
   * before the bundled one is asked: a query the downloaded catalog has wins over a more specific one only the bundled catalog
   * has. A query answered from the downloaded catalog says nothing of the bundled one, which is never asked then. With no
   * template for any, the slot's [last] query decides, as there; null when something wasn't answered.
   */
  private fun composed(kind: List<TemplateQuery>, last: TemplateQuery, revision: Long, now: Long): Chosen? {
    val known = answers.load()
    fun valid(q: TemplateQuery) = known[q]?.takeIf { it.revision == revision && now < it.deadline }
    // Only the queries before the answer need answers: the first the downloaded catalog has decides at once.
    val each = ArrayList<Answer>(kind.size)
    for (q in kind) {
      val a = valid(q) ?: return null
      if (a.found && !a.bundled) return a.choice
      each += a
    }
    each.firstOrNull { it.found }?.let { return it.choice }
    return valid(last)?.choice
  }

  /**
   * App-owned data, e.g. a smart-home card: [data] is recomputed and pushed on every change.
   * [decisionId] is what every event of the plan carries, the planner's own included (an A2UI
   * component's `a2ui:<surfaceId>/<componentId>`); no decision placed it.
   */
  suspend fun forAppData(query: TemplateQuery, data: JsonObject, extra: Bindings = Bindings.EMPTY, decisionId: String? = null): PlanResult =
    LiveryTrace.async({ "livery:plan:${query.designId ?: query.contract}" }) { planAppData(listOf(query), data, extra, decisionId) }

  /**
   * App-owned data for a slot that prefers a more specific design: [queries], most specific first
   * (tagged for this talk, then its track, then its category, then none), all for one contract. The
   * first query that has a template decides, in one pass over the catalog (PROTOCOL.md §5.4); an
   * experiment's design arm still applies within it, as for [forAppData] with that query.
   */
  suspend fun forAppData(queries: List<TemplateQuery>, data: JsonObject, extra: Bindings = Bindings.EMPTY, decisionId: String? = null): PlanResult =
    LiveryTrace.async({ "livery:plan:${queries.firstOrNull()?.let { it.designId ?: it.contract }}" }) { planAppData(queries, data, extra, decisionId) }

  private suspend fun planAppData(queries: List<TemplateQuery>, data: JsonObject, extra: Bindings, decisionId: String?): PlanResult {
    require(queries.isNotEmpty()) { "no queries" }
    require(queries.all { it.contract == queries[0].contract }) { "queries for more than one contract" }
    val revision = repository.revision.value
    val kind = carried(revision).kind(queries)
    // Nothing automatic for any query: the plain one still draws an arm's design that only an arm
    // may pick (`automatic = false`), exactly as a single query does.
    val found = repository.resolveFirst(queries)
    val query = found?.let { queries[it.index] } ?: queries.last()
    val choice = choose(query, found?.value) ?: return fallback(query, "no template", null, decisionId)
    keep(kind, choice.copy(revision = revision))
    return plan(choice.template, data, extra, null, null, choice.arms, decisionId)
  }

  /**
   * Drops remembered slot choices and bumps [TemplateRepository.revision] so displayed slots
   * replan immediately with updated experiments, seasons and user opt-outs.
   */
  fun invalidate() {
    chosen.store(emptyMap())
    answers.store(emptyMap())
    decided.store(emptyMap())
    repository.bumpRevision()
  }

  /**
   * The template for [query], whose usual choice is [resolved] when the caller already has it, with the experiment arm that
   * chose it; null when none would draw.
   */
  private suspend fun choose(query: TemplateQuery, resolved: LoadedTemplate?): Chosen? {
    val usual = suspend { resolved ?: repository.resolve(query) }
    // Until the catalog ages out, or an experiment over the contract starts or ends (its arm may change). Read before the
    // arm: every boundary after this moment is kept, so an experiment that ends while the arm is chosen still bounds it.
    val deadline = minOf(repository.validUntilEpochMs(), experiments?.changesAfter(query.contract) ?: Long.MAX_VALUE)
    val arm = if (query.designId == null) experiments?.designFor(query.contract) else null
    val design = arm?.designId
    val variant = arm?.variant
    if (arm != null && design == null && variant == null) {
      // An arm without a design or variant (a control) draws the usual choice, tagged with its arm.
      return usual()?.let { Chosen(0, deadline, it, mapOf(arm.experiment to arm.arm)) }
    }
    // An arm's design is automatic selection: never a skin nobody installed (AGENTS.md).
    if (arm != null && design != null && repository.automaticallySelectable(design)) {
      // The arm's design, when it has a template for this slot; otherwise the usual choice, and the
      // user wasn't exposed to the arm here.
      repository.resolve(query.copy(designId = design))?.takeIf { it.entry.designId == design }?.let { t ->
        return Chosen(0, deadline, t, mapOf(arm.experiment to arm.arm))
      }
    }
    // A variant arm keeps per-audience selection and falls back to the usual design when this
    // audience has no design in that variant (or the resolved design itself was opted out).
    if (arm != null && variant != null) {
      repository.resolve(query.copy(variant = variant), allowNonAutomaticVariant = true)
        ?.takeIf { it.design?.variant == variant && experiments?.isDesignOptedOut(it.entry.designId) != true }
        ?.let { t -> return Chosen(0, deadline, t, mapOf(arm.experiment to arm.arm)) }
    }
    return usual()?.let { Chosen(0, deadline, it, emptyMap()) }
  }

  /** The server's exact choice and data; [decisionId] also overrides planner error/fallback events. */
  suspend fun forDecision(query: TemplateQuery, decision: Decision, extra: Bindings = Bindings.EMPTY, decisionId: String? = decision.decisionId): PlanResult =
    LiveryTrace.async({ "livery:plan:${decision.template.designId ?: query.contract}" }) { planDecision(query, decision, extra, decisionId) }

  /**
   * [forDecision] from memory, for [LiverySlot]'s `planNow`: the plan when a decision with the same template reference was
   * planned at this catalog revision and [decision]'s data fits its contract, otherwise null (plan the usual way). As
   * [forAppDataNow], it never suspends and reads nothing from the disk.
   */
  fun forDecisionNow(query: TemplateQuery, decision: Decision, extra: Bindings = Bindings.EMPTY, decisionId: String? = decision.decisionId): PlanResult.Ready? {
    if (decision.template.contract != null && decision.template.contract != query.contract) return null
    val template = decided.load()[query to decision.template]
      ?.takeIf { it.revision == repository.revision.value && clock.nowEpochMs() < it.deadline }?.template ?: return null
    val contract = template.contract ?: return null
    val bound = ContractBinder.bind(contract, decision.data) as? BindResult.Ok ?: return null
    return PlanResult.Ready(RenderPlan(template, contract, bound.bindings + extra, decision, null, decision.experiments, decisionId))
  }

  private fun keepDecided(key: Pair<TemplateQuery, TemplateRef>, choice: Chosen) {
    while (true) {
      val current = decided.load()
      val next = LinkedHashMap(current)
      next.remove(key)
      next[key] = choice
      while (next.size > MAX_CHOSEN) next.remove(next.keys.first())
      if (decided.compareAndSet(current, next)) return
    }
  }

  private suspend fun planDecision(query: TemplateQuery, decision: Decision, extra: Bindings, decisionId: String?): PlanResult {
    val revision = repository.revision.value
    val deadline = repository.validUntilEpochMs()
    if (decision.template.contract != null && decision.template.contract != query.contract) return fallback(query, "decision contract mismatch", decision, decisionId)
    val t = repository.ensure(decision.template, query) ?: return fallback(query, "no template for ${decision.template}", decision, decisionId)
    val ref = decision.template
    if ((ref.sha256 != null && t.entry.sha256 != ref.sha256) || (ref.designId != null && t.entry.designId != ref.designId)) {
      // A decision draws as decided or not at all: its data and tracking belong to that creative.
      return fallback(query, "decided template $ref unavailable", decision, decisionId)
    }
    keepDecided(query to ref, Chosen(revision, deadline, t, emptyMap()))
    return plan(t, decision.data, extra, decision, null, decisionId = decisionId)
  }

  suspend fun forFeedItem(query: TemplateQuery, item: FeedItem, extra: Bindings = Bindings.EMPTY): PlanResult =
    LiveryTrace.async({ "livery:plan:${item.template.designId ?: query.contract}" }) { planFeedItem(query, item, extra) }

  private suspend fun planFeedItem(query: TemplateQuery, item: FeedItem, extra: Bindings): PlanResult {
    val t = repository.ensure(item.template, query.copy(contract = item.template.contract ?: query.contract))
      ?: return fallback(query, "no template for item ${item.id}", null)
    return plan(t, item.data, extra, null, item)
  }

  private suspend fun plan(
    t: LoadedTemplate, data: JsonObject, extra: Bindings, d: Decision?, f: FeedItem?, arms: Map<String, String> = emptyMap(),
    decisionId: String? = d?.decisionId,
  ): PlanResult {
    val contract = t.contract ?: return PlanResult.Fallback("contract ${t.entry.contract} unknown")
    val experiments = d?.experiments.orEmpty() + arms
    return when (val b = ContractBinder.bind(contract, data)) {
      is BindResult.Ok -> PlanResult.Ready(RenderPlan(t, contract, b.bindings + extra, d, f, experiments, decisionId))
      is BindResult.Invalid -> {
        val problems = b.problems.joinToString { "${it.name}: ${it.message}" }
        events.emit(TemplateEvent(TemplateEvent.Type.Error, clock.nowEpochMs(), d?.placement, decisionId, f?.id, t.entry.designId, t.entry.sha256, detail = problems, experiments = experiments))
        PlanResult.Fallback("invalid data: $problems")
      }
    }
  }

  private fun fallback(q: TemplateQuery, reason: String, d: Decision?, decisionId: String? = d?.decisionId): PlanResult {
    events.emit(TemplateEvent(TemplateEvent.Type.Fallback, clock.nowEpochMs(), d?.placement, decisionId, detail = "${q.contract}: $reason", experiments = d?.experiments.orEmpty()))
    return PlanResult.Fallback(reason)
  }
}

/**
 * Routes a template's host action to a handler by the kind its contract declares (PROTOCOL.md §7).
 * [ActionGate] checks it first: undeclared actions, missing or ill-typed declared arguments, and
 * URLs outside the allowlist are dropped and reported. A `track` action is recorded and needs no
 * handler (one registered for `track` still runs). Every event carries only the declared
 * arguments; a handler gets all of them.
 */
class ActionRouter(
  private val handlers: Map<String, suspend (plan: RenderPlan, action: String, args: Map<String, String>) -> Unit>,
  private val urlAllowlist: (String) -> Boolean,
  private val events: EventSink,
  private val clock: Clock,
) {
  suspend fun dispatch(plan: RenderPlan, action: String, args: Map<String, String>) {
    val check = ActionGate.check(plan.contract, action, args)
    val base = TemplateEvent(TemplateEvent.Type.Action, clock.nowEpochMs(), plan.decision?.placement, plan.decisionId, plan.feedItem?.id, plan.template.entry.designId, plan.template.entry.sha256, action, experiments = plan.experiments, args = check.args)
    val spec = check.spec
    if (spec == null || check.problem != null) { events.emit(base.copy(type = TemplateEvent.Type.Error, detail = check.problem)); return }
    if (spec.kind == "open-url" && args["url"]?.let(urlAllowlist) != true) { events.emit(base.copy(type = TemplateEvent.Type.Error, detail = "url not allowed")); return }
    val h = handlers[spec.kind]
    if (h == null && !ActionGate.isTrackOnly(spec.kind)) { events.emit(base.copy(type = TemplateEvent.Type.Error, detail = "no handler for ${spec.kind}")); return }
    events.emit(base)
    // A handler gets every argument, with the checked ones as the gate passed them (a `set` of a
    // bool arrives as true or false, not a document's 1 or 0).
    h?.invoke(plan, action, args + check.args)
  }
}

private const val MAX_CHOSEN = 64
private const val MAX_ANSWERS = 256

/** A kind of slot's choice: the catalog revision and deadline it holds until, the template, and the arms that chose it. */
private data class Chosen(val revision: Long, val deadline: Long, val template: LoadedTemplate, val arms: Map<String, String>)

/**
 * One query's answer from [SlotPlanner.prepareTagged]: whether it has a template of its own ([found]), from the bundled catalog
 * only ([bundled]), and what it chooses.
 */
private class Answer(val revision: Long, val deadline: Long, val found: Boolean, val bundled: Boolean, val choice: Chosen?)

/** The tags (name to value) each contract's live designs and templates carry, at one catalog revision. */
private class Carried(val revision: Long, private val tags: Map<String, Set<Pair<String, String>>>) {
  /** The tags [contract]'s live designs and templates carry. */
  fun of(contract: String): Set<Pair<String, String>> = tags[contract].orEmpty()

  /**
   * [queries] less those no template can answer: a query naming no design whose tags are not all carried by the contract's
   * designs and templates (a template matches only with every tag, on it or its design) chooses nothing, here or in
   * [TemplateRepository.resolveFirst].
   */
  fun kind(queries: List<TemplateQuery>): List<TemplateQuery> = queries.filter { q ->
    q.designId != null || q.tags.isEmpty() || tags[q.contract].orEmpty().let { have -> q.tags.all { (k, v) -> (k to v) in have } }
  }
}
