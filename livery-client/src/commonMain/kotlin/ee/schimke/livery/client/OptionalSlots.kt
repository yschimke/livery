package ee.schimke.livery.client

import ee.schimke.livery.protocol.AskRule
import ee.schimke.livery.protocol.Decision
import ee.schimke.livery.protocol.Manifest
import ee.schimke.livery.protocol.TemplateEvent
import ee.schimke.livery.protocol.TemplateRef
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** One question to the app's server: what goes at [placement], for the thing [params] names (a session's id). */
data class PlacementAsk(val placement: String, val params: Map<String, String>, val context: DecisionContext)

/**
 * What the server has for a placement: a [kind] and plain JSON, which the app needn't know. The catalog
 * says what they draw ([AnswerReader]). A higher [revision] of the same [id] is newer.
 */
@Serializable
data class PlacementAnswer(val id: String, val kind: String, val value: JsonObject, val revision: Long = 0)

/** The app's own way to ask its server. Null is "nothing here"; an exception is "no answer", and is tried again later. */
fun interface PlacementServer {
  suspend fun ask(ask: PlacementAsk): PlacementAnswer?
}

/** Turns an answer into a contract's data with what the catalog says: `ProjectedAnswers` in `livery-projection`. */
fun interface AnswerReader {
  /** Null when the catalog has nothing for the answer's kind. */
  fun read(manifest: Manifest, answer: PlacementAnswer): ContractDataset?
}

/** A dataset for [contract] (`id@major`), and the facts to select its design with. */
data class ContractDataset(val contract: String, val data: JsonObject, val facts: Map<String, String> = emptyMap())

/** What an optional slot shows now. */
sealed interface SlotShown {
  data object Nothing : SlotShown
  /** The catalog's own content. */
  data class Local(val decision: Decision) : SlotShown
  /** The server's answer to [ask]. */
  data class Answered(val ask: AskRule, val answer: PlacementAnswer) : SlotShown
}

/**
 * Slots that are usually empty (PROTOCOL.md §8.4). The rules in the catalog, downloaded ahead, say for
 * each placement whether it shows nothing, something the catalog has, or whether to ask the app's
 * server, so a screen knows without the network whether to expect anything. Keep one per app.
 *
 * - [now] is what a slot shows on its first frame, from memory. Call [prepare] at launch so it knows.
 * - [follow] is what it shows from then on, asking the server as the rule says while it is collected.
 * - [events] counts what drew, for the caps, and says what is on screen, for `everySeconds`. Give the slots' `LiveryHost` the sink it returns.
 *
 * A cap decides whether something may start to show, never whether it must leave: what is on screen
 * stays, and a slot back within [sameVisitMillis] (a scroll, a rotation) is the same showing, counted once.
 * A card scrolled out of a list for longer has left: it counts again when it is back, or stays away at its cap.
 */
class OptionalSlots(
  val repository: TemplateRepository,
  private val rules: LocalRulesDecider,
  private val server: PlacementServer,
  private val reader: AnswerReader,
  private val planner: SlotPlanner,
  private val clock: Clock,
  /** The device and user now. Its time is ignored: [clock]'s is used. */
  private val context: () -> DecisionContext,
  /** The app's query for a contract: its player, and what it knows of the slot. */
  private val query: (contract: String) -> TemplateQuery,
  /** Where answers are kept between runs. Null keeps them for this run. */
  private val store: KeyValueStore? = null,
  private val sameVisitMillis: Long = 60_000,
) {
  private data class Place(val placement: String, val params: Map<String, String>)

  @Serializable
  private data class Held(val placement: String, val params: Map<String, String>, val answer: PlacementAnswer?, val askedAtEpochMs: Long)

  /** [capped] is what has a cap at this placement, and [doubted] what may have reached it since, or only passed for being on screen. */
  private data class Known(
    val content: SlotContent, val revision: Long, val context: DecisionContext, val untilEpochMs: Long,
    val capped: Set<String>, val doubted: Set<String>,
  )

  /** The last question about a place that brought no answer, or is still out, and how many in a row failed. */
  private data class Attempt(val atEpochMs: Long, val failures: Int)

  /** The device's answer per placement, as last worked out. */
  private val known = MutableStateFlow(emptyMap<String, Known>())
  private val held = MutableStateFlow(emptyMap<Place, Held>())
  /** What each thing shown counts against, by placement and decision id. */
  private val counters = MutableStateFlow(emptyMap<Pair<String?, String?>, List<String>>())
  /** When each counted thing was last on screen, as of when its slot last left. */
  private val seen = MutableStateFlow(emptyMap<String, Long>())
  /** The visits each counted thing is part of now. */
  private val visible = MutableStateFlow(emptyMap<String, Int>())
  /** The cards drawing each thing now, by their events. */
  private val drawn = MutableStateFlow(emptyMap<String, Int>())
  /** What its slot still shows but no card draws: scrolled out of a list. As of [seen], it has left the screen. */
  private val away = MutableStateFlow(emptySet<String>())
  /** Something drew, is back, or has been [away] too long to be the same showing. */
  private val recheck = MutableStateFlow(0)
  private val askedForKind = MutableStateFlow(emptyMap<String, Long>())
  private val generation = MutableStateFlow(0)
  private val turns = MutableStateFlow(emptyMap<Place, Mutex>())
  /** Kept here, not by each screen: a second one, or the same one opened again, waits as long. */
  private val attempts = MutableStateFlow(emptyMap<Place, Attempt>())
  /** The catalog [content] last read and its revision, for [planNow]. */
  private val catalog = MutableStateFlow<Pair<Long, Manifest>?>(null)
  private val io = Mutex()
  private val counting = Mutex()
  private var loaded = store == null
  private var saved = emptyMap<Place, Held>()

  /** Works out every placement of the current catalog, for [now]. For launch, and after a refresh. */
  suspend fun prepare() {
    load()
    val m = repository.current() ?: return
    for (placement in (m.placements.map { it.placement } + m.asks.map { it.placement }).distinct()) content(placement)
  }

  /** Whether [placement] has something to show: no, yes, or only the server knows. Never asks the server. */
  suspend fun content(placement: String): SlotContent {
    val revision = repository.revision.value
    val m = repository.current()
    if (m != null) catalog.value = revision to m
    val c = contextNow()
    val exempt = seen.value.keys.filterTo(mutableSetOf(), ::lately)
    val content = rules.content(placement, c, exempt)
    // What time alone can change: a rule, an ask or an experiment that starts or ends.
    val until = (
      m?.placements.orEmpty().filter { it.placement == placement }.flatMap { listOf(it.startEpochMs, it.endEpochMs) } +
        m?.asks.orEmpty().filter { it.placement == placement }.flatMap { listOf(it.startEpochMs, it.endEpochMs) } +
        m?.experiments.orEmpty().flatMap { listOf(it.startEpochMs, it.endEpochMs) }
      ).filterNotNull().filter { it > c.nowEpochMs }.minOrNull() ?: Long.MAX_VALUE
    // What is on screen now, or was just now, passed its caps for that: [now] can't take it for a later showing.
    val capped = m?.placements.orEmpty().filter { it.placement == placement && it.frequency != null }.map { it.id }.toSet() +
      m?.asks.orEmpty().filter { it.placement == placement && it.frequency != null }.map(LocalRulesDecider::askKey)
    known.update { it + (placement to Known(content, revision, c.copy(nowEpochMs = 0), until, capped, capped.filterTo(mutableSetOf()) { k -> k in exempt || lately(k) })) }
    return content
  }

  /**
   * What the slot shows on its first frame, from memory: [SlotShown.Nothing] both when nothing can show and
   * when only the server can say. Null when the device's answer isn't known ([prepare] wasn't called, or
   * the catalog, the user or the time has moved on); [follow] works it out.
   */
  fun now(placement: String, params: Map<String, String> = emptyMap()): SlotShown? {
    val k = known.value[placement] ?: return null
    if (k.revision != repository.revision.value || k.context != context().copy(nowEpochMs = 0) || clock.nowEpochMs() >= k.untilEpochMs) return null
    val shown = when (val c = k.content) {
      SlotContent.No -> SlotShown.Nothing
      is SlotContent.Always -> SlotShown.Local(c.decision)
      is SlotContent.Maybe -> {
        val h = held.value[Place(placement, params)]?.takeIf { fresh(c.ask, it) } ?: return SlotShown.Nothing
        val answer = h.answer
        when {
          answer == null -> c.otherwise?.let { SlotShown.Local(it) } ?: SlotShown.Nothing
          // Its count is on the disk: [follow] reads it.
          c.ask.answerFrequency != null && !lately(answerKey(c.ask, answer)) -> SlotShown.Nothing
          else -> SlotShown.Answered(c.ask, answer)
        }
      }
    }
    // Its cap may be reached by now: worked out again. What has no cap is as good as before.
    return shown.takeIf { keysOf(shown).all { it !in k.doubted || lately(it) } }
  }

  /**
   * What the slot shows, while it is collected: collect it while the slot's screen is visible. The server
   * is asked only when the rules say so, when no answer still holds, and again as the rule says.
   */
  fun follow(placement: String, params: Map<String, String> = emptyMap()): Flow<SlotShown> = channelFlow {
    load()
    val place = Place(placement, params)
    val visit = Visit()
    try {
      // A new catalog, or another person ([clear]), changes what applies.
      combine(repository.revision, generation, ::Pair).collectLatest {
        while (true) {
          val c = content(placement)
          // Worked out again when a rule, an ask or an experiment starts or ends with the slot on screen.
          val until = known.value[placement]?.untilEpochMs ?: Long.MAX_VALUE
          val left = if (until == Long.MAX_VALUE) until else max(1, until - clock.nowEpochMs())
          withTimeoutOrNull(left) {
            when (c) {
              SlotContent.No -> { show(visit, placement, SlotShown.Nothing); still(placement, c) }
              is SlotContent.Always -> { show(visit, placement, SlotShown.Local(c.decision)); still(placement, c) }
              // Until the ask no longer applies.
              is SlotContent.Maybe -> asking(visit, place, c.ask)
            }
          }
        }
      }
    } finally {
      leave(visit, visit.keys.toSet())
    }
  }.distinctUntilChanged()

  /**
   * Waits while [content] is what the device says for [placement]. A cap that has run its time lets something
   * show again; the counts don't say when, so a placement with caps is worked out again now and then.
   */
  private suspend fun still(placement: String, content: SlotContent) {
    val m = repository.current()
    val windows = m?.placements.orEmpty().filter { it.placement == placement }.mapNotNull { it.frequency?.perSeconds } +
      m?.asks.orEmpty().filter { it.placement == placement }.mapNotNull { it.frequency?.perSeconds }
    val every = (windows.minOrNull() ?: awaitCancellation()).coerceIn(1, CAP_CHECK_SECONDS) * 1000
    do {
      val r = recheck.value
      withTimeoutOrNull(every) { recheck.first { it != r } }
    } while (content(placement) == content)
  }

  private class Visit {
    val shown = MutableStateFlow<SlotShown>(SlotShown.Nothing)
    val keys = mutableSetOf<String>()
  }

  private suspend fun ProducerScope<SlotShown>.show(visit: Visit, placement: String, shown: SlotShown) {
    val keys = keysOf(shown)
    leave(visit, visit.keys - keys.toSet())
    idOf(shown)?.let { id ->
      val new = keys.filter { it !in visit.keys }
      // Another showing than the last: its impression counts.
      seen.update { s -> s - new.filterNot(::lately).toSet() }
      visible.update { v -> v + new.associateWith { (v[it] ?: 0) + 1 } }
      away.update { it - new.toSet() }
      visit.keys += new
      counters.update { it + ((placement to id) to keys) }
    }
    visit.shown.value = shown
    send(shown)
  }

  /** [keys] are no longer on screen in [visit]: when they were last seen decides whether they count again. */
  private fun leave(visit: Visit, keys: Set<String>) {
    val now = clock.nowEpochMs()
    seen.update { s -> s + keys.filter { it in s && it !in away.value }.associateWith { now } }
    visible.update { v -> v - keys + keys.filter { (v[it] ?: 0) > 1 }.associateWith { v.getValue(it) - 1 } }
    away.update { a -> a - keys.filter { it !in visible.value }.toSet() }
    visit.keys -= keys
  }

  /**
   * Shows what the server says, asking as [ask] says, until [ask] is no longer the one for the slot: its cap
   * is reached and its last card has left, or the user no longer meets its conditions.
   */
  private suspend fun ProducerScope<SlotShown>.asking(visit: Visit, place: Place, ask: AskRule): Unit = coroutineScope {
    val failures = attempts.map { it[place]?.failures ?: 0 }.distinctUntilChanged()
    val over = MutableStateFlow(false)
    val polling = launch {
      poll(visit, place, ask)
      over.value = true
    }
    combine(held.map { it[place] }.distinctUntilChanged(), failures, over, recheck) { h, failed, ended, _ -> Triple(h, failed > 0, ended) }.transformWhile { (h, failed, ended) ->
      // Worked out for each answer: a cap reached since keeps what isn't on screen from starting to show.
      val c = if (ended) null else applying(place, ask)
      if (c != null) emit(choose(visit.shown.value, c, h, failed))
      c != null
    }.collect { show(visit, place.placement, it) }
    polling.cancel()
  }

  /** What the device says now, while it is still to ask with [ask]. */
  private suspend fun applying(place: Place, ask: AskRule): SlotContent.Maybe? =
    (content(place.placement) as? SlotContent.Maybe)?.takeIf { it.ask == ask }

  /** Asks the server whenever it is time to, for as long as [ask] applies. */
  private suspend fun poll(visit: Visit, place: Place, ask: AskRule) {
    while (true) {
      val h = held.value[place]
      val tried = attempts.value[place]
      val onScreen = onScreen(visit.shown.value)
      val interval = max(MIN_INTERVAL_MILLIS, (ask.everySeconds?.takeIf { onScreen } ?: ask.ttlSeconds) * 1000)
      val wait = if (tried != null && tried.failures > 0) {
        left(tried.atEpochMs, min(MAX_RETRY_MILLIS, min(interval, RETRY_MILLIS) shl min(tried.failures - 1, 8)))
      } else {
        max(h?.let { left(it.askedAtEpochMs, interval) } ?: 0, tried?.let { left(it.atEpochMs, MIN_INTERVAL_MILLIS) } ?: 0)
      }
      // A card that comes or goes meanwhile changes how long to wait.
      // So does another screen's answer or attempt, or one forgotten when someone signs in.
      if (wait > 0 && withTimeoutOrNull(wait) {
          combine(visit.shown, held.map { it[place]?.askedAtEpochMs }.distinctUntilChanged(), attempts.map { it[place] }.distinctUntilChanged(), recheck) { shown, asked, attempt, _ ->
            asked != h?.askedAtEpochMs || attempt != tried || onScreen(shown) != onScreen
          }.first { it }
        } != null
      ) continue
      if (applying(place, ask) == null) return
      ask(place, h?.askedAtEpochMs, tried)
    }
  }

  /** Whether [shown] is a server's card that drew: not one nothing can draw, or scrolled away so long that it has left. */
  private fun onScreen(shown: SlotShown): Boolean = shown is SlotShown.Answered && lately(answerKey(shown.ask, shown.answer))

  /** How much of [interval] is left since [atEpochMs]: never more than all of it, for a clock set back since. */
  private fun left(atEpochMs: Long, interval: Long): Long = min(interval, atEpochMs + interval - clock.nowEpochMs())

  /** What to show for the answer held: what is on screen stays until the server says otherwise. */
  private suspend fun choose(shown: SlotShown, c: SlotContent.Maybe, h: Held?, failing: Boolean): SlotShown {
    val otherwise = c.otherwise?.let { SlotShown.Local(it) } ?: SlotShown.Nothing
    val answer = h?.answer
    val capped = answer != null && c.ask.answerFrequency?.let { cap ->
      answerKey(c.ask, answer).let { !lately(it) && rules.reached(it, cap, clock.nowEpochMs()) }
    } == true
    val fresh = h != null && fresh(c.ask, h)
    if (answer != null && !capped && (shown as? SlotShown.Answered)?.answer?.id == answer.id && (fresh || onScreen(shown))) return SlotShown.Answered(c.ask, answer)
    if (!fresh) return if (failing) otherwise else shown.takeIf { it == otherwise } ?: SlotShown.Nothing
    if (answer == null) return otherwise
    return if (capped) otherwise else SlotShown.Answered(c.ask, answer)
  }

  /** Asks the server once, unless another screen did since [asked] and [tried], while this one waited its turn. */
  private suspend fun ask(place: Place, asked: Long?, tried: Attempt?): Unit = turn(place).withLock {
    if (held.value[place]?.askedAtEpochMs == asked && attempts.value[place] == tried) askNow(place)
  }

  /** One question at a time about [place]. */
  private fun turn(place: Place): Mutex = turns.updateAndGet { if (place in it) it else it + (place to Mutex()) }.getValue(place)

  private suspend fun askNow(place: Place) {
    val asked = generation.value
    val failures = attempts.value[place]?.failures ?: 0
    // Before the question: a screen that leaves while it is out has still asked.
    attempted(place, failures)
    val answer = try {
      server.ask(PlacementAsk(place.placement, place.params, contextNow()))
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      if (asked == generation.value) attempted(place, failures + 1)
      return
    }
    // Asked for someone who has since signed out.
    if (asked != generation.value) return
    val now = clock.nowEpochMs()
    held.update { all ->
      val next = all + (place to Held(place.placement, place.params, answer?.newest(all[place]?.answer), now))
      if (next.size <= MAX_HELD) next else next.entries.sortedByDescending { it.value.askedAtEpochMs }.take(MAX_HELD).associate { it.toPair() }
    }
    attempts.update { it - place }
    save()
  }

  private fun attempted(place: Place, failures: Int) = attempts.update { all ->
    val next = all + (place to Attempt(clock.nowEpochMs(), failures))
    if (next.size <= MAX_HELD) next else next.entries.sortedByDescending { it.value.atEpochMs }.take(MAX_HELD).associate { it.toPair() }
  }

  /**
   * Puts [answer] in place of the held answer with its id, unless that one is newer: what the server said
   * to an action on the card, so the slot needn't wait for its next question.
   */
  suspend fun update(answer: PlacementAnswer) {
    held.update { all -> all.mapValues { (_, h) -> if (h.answer?.id == answer.id) h.copy(answer = answer.newest(h.answer)) else h } }
    save()
  }

  /**
   * Forgets every answer: they may be one person's. For signing in or out, once the app's context is the new
   * person's: open slots are worked out again with it.
   */
  suspend fun clear() {
    load()
    generation.update { it + 1 }
    attempts.value = emptyMap()
    held.value = emptyMap()
    save()
  }

  /**
   * How to draw [shown]: a decision by its template, an answer by what the catalog makes of its kind. A kind
   * the catalog doesn't have can be newer than the catalog, so a new one is asked for, once in a while.
   */
  suspend fun plan(placement: String, shown: SlotShown, extra: Bindings = Bindings.EMPTY): PlanResult = when (shown) {
    SlotShown.Nothing -> PlanResult.Fallback("nothing to show")
    is SlotShown.Local -> {
      val ref = shown.decision.template
      val contract = contractOf(ref, repository.current())
      if (contract == null) PlanResult.Fallback("no contract for $ref") else planner.forDecision(query(contract), shown.decision, extra)
    }
    is SlotShown.Answered -> read(shown.answer)?.let { planAnswer(placement, shown, it, extra) } ?: PlanResult.Fallback("nothing draws ${shown.answer.kind}")
  }

  private fun contractOf(ref: TemplateRef, m: Manifest?): String? =
    ref.contract ?: ref.designId?.let { m?.design(it)?.contract } ?: m?.templates?.firstOrNull { it.sha256 == ref.sha256 }?.contract

  /**
   * [plan] from memory, for `LiverySlot`'s `planNow`: a card whose template was planned before at this catalog draws in
   * the frame it arrives in, so one that takes another's place leaves no gap. Null when that isn't known yet.
   */
  fun planNow(placement: String, shown: SlotShown, extra: Bindings = Bindings.EMPTY): PlanResult? {
    val m = catalog.value?.takeIf { it.first == repository.revision.value }?.second ?: return null
    if (shown is SlotShown.Local) return contractOf(shown.decision.template, m)?.let { planner.forDecisionNow(query(it), shown.decision, extra) }
    if (shown !is SlotShown.Answered) return null
    val d = reader.read(m, shown.answer) ?: return null
    val q = query(d.contract)
    return planner.forAppDataNow(q.copy(facts = q.facts + d.facts), d.data, extra, shown.answer.id)?.let { placed(placement, shown, d, it) }
  }

  private suspend fun planAnswer(placement: String, shown: SlotShown.Answered, d: ContractDataset, extra: Bindings): PlanResult {
    val q = query(d.contract)
    val r = planner.forAppData(q.copy(facts = q.facts + d.facts), d.data, extra, decisionId = shown.answer.id)
    return if (r is PlanResult.Ready) placed(placement, shown, d, r) else r
  }

  private fun placed(placement: String, shown: SlotShown.Answered, d: ContractDataset, r: PlanResult.Ready): PlanResult.Ready {
    // Its events say where it showed, as a rule's do.
    val arms = LocalRulesDecider.armsOf(shown.ask.rollout, shown.ask.arm)
    val decision = Decision(placement, shown.answer.id, TemplateRef(designId = r.plan.template.entry.designId), d.data, shown.ask.ttlSeconds, experiments = arms)
    return PlanResult.Ready(r.plan.copy(decision = decision, experiments = arms + r.plan.experiments))
  }

  private suspend fun read(answer: PlacementAnswer): ContractDataset? {
    repository.current()?.let { reader.read(it, answer) }?.let { return it }
    val now = clock.nowEpochMs()
    if (now - (askedForKind.value[answer.kind] ?: Long.MIN_VALUE / 2) < NEWER_CATALOG_MILLIS) return null
    askedForKind.update { it + (answer.kind to now) }
    repository.refresh(force = true)
    return repository.current()?.let { reader.read(it, answer) }
  }

  /** [sink], with each impression of an optional slot counted for its caps, in [scope]. */
  fun events(sink: EventSink, scope: CoroutineScope): EventSink = EventSink { e ->
    sink.emit(e)
    val keys = counters.value[e.placement to e.decisionId]
    when {
      keys == null -> Unit
      e.type == TemplateEvent.Type.Impression -> {
        drawn.update { d -> d + keys.associateWith { (d[it] ?: 0) + 1 } }
        scope.launch { count(e) }
      }
      e.type == TemplateEvent.Type.Leave -> {
        drawn.update { d -> d - keys.toSet() + keys.filter { (d[it] ?: 0) > 1 }.associateWith { d.getValue(it) - 1 } }
        val gone = keys.filter { it !in drawn.value }
        val now = clock.nowEpochMs()
        seen.update { s -> s + gone.filter { it in s }.associateWith { now } }
        away.update { it + gone.filter { k -> k in visible.value } }
        if (gone.isNotEmpty()) scope.launch {
          delay(sameVisitMillis + 1)
          recheck.update { it + 1 }
        }
      }
    }
  }

  /** Counts an impression, unless it is of the same showing. What [events] does with each. */
  suspend fun count(impression: TemplateEvent): Unit = counting.withLock {
    val placement = impression.placement ?: return
    val keys = counters.value[placement to (impression.decisionId ?: return)] ?: return
    val new = keys.filterNot(::lately)
    val now = clock.nowEpochMs()
    seen.update { s -> s + keys.associateWith { now } }
    // Back on screen, unless it has left again meanwhile.
    val back = keys.filter { it in away.value && it in drawn.value }
    away.update { it - back.toSet() }
    for (key in new) rules.frequency.record(key, impression.atEpochMs)
    if (new.isNotEmpty()) known.update { all -> all[placement]?.let { all + (placement to it.copy(doubted = it.doubted + new.filter { k -> k in it.capped })) } ?: all }
    if (new.isNotEmpty() || back.isNotEmpty()) recheck.update { it + 1 }
  }

  private fun lately(key: String): Boolean = seen.value[key]?.let { (key in visible.value && key !in away.value) || clock.nowEpochMs() - it < sameVisitMillis } == true

  private fun fresh(ask: AskRule, h: Held): Boolean = clock.nowEpochMs() - h.askedAtEpochMs in 0 until ask.ttlSeconds * 1000

  private fun contextNow() = context().copy(nowEpochMs = clock.nowEpochMs())

  private fun answerKey(ask: AskRule, answer: PlacementAnswer) = "${LocalRulesDecider.askKey(ask)}:${answer.id}"

  private fun idOf(shown: SlotShown): String? = when (shown) {
    SlotShown.Nothing -> null
    is SlotShown.Local -> shown.decision.decisionId
    is SlotShown.Answered -> shown.answer.id
  }

  private fun keysOf(shown: SlotShown): List<String> = when (shown) {
    SlotShown.Nothing -> emptyList()
    is SlotShown.Local -> listOf(shown.decision.decisionId.removePrefix("local:"))
    is SlotShown.Answered -> listOf(LocalRulesDecider.askKey(shown.ask), answerKey(shown.ask, shown.answer))
  }

  private fun PlacementAnswer.newest(held: PlacementAnswer?) = if (held?.id == id && held.revision > revision) held else this

  private suspend fun load() = io.withLock {
    if (loaded) return@withLock
    loaded = true
    val kept = store?.get(STORE_KEY)?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()
      .associateBy { Place(it.placement, it.params) }
    saved = kept
    held.update { kept + it }
  }

  /** Written when an answer changed, and at most every [SAVE_MILLIS] when only its time did. */
  private suspend fun save() = io.withLock {
    val s = store ?: return@withLock
    val now = held.value
    val same = now.keys == saved.keys && now.all { (k, h) -> saved.getValue(k).let { it.answer == h.answer && h.askedAtEpochMs - it.askedAtEpochMs < SAVE_MILLIS } }
    if (same) return@withLock
    s.put(STORE_KEY, json.encodeToString(serializer, now.values.toList()))
    saved = now
  }

  private companion object {
    const val STORE_KEY = "livery.optional-slots"
    /** A catalog's mistake never has an app ask more often than this. */
    const val MIN_INTERVAL_MILLIS = 2_000L
    const val RETRY_MILLIS = 30_000L
    const val MAX_RETRY_MILLIS = 5 * 60_000L
    const val NEWER_CATALOG_MILLIS = 5 * 60_000L
    const val SAVE_MILLIS = 30_000L
    const val MAX_HELD = 32
    const val CAP_CHECK_SECONDS = 60L
    val json = Json { ignoreUnknownKeys = true }
    val serializer = ListSerializer(Held.serializer())
  }
}
