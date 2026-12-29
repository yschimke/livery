package ee.schimke.livery.client

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.livery.protocol.AskRule
import ee.schimke.livery.protocol.Conditions
import ee.schimke.livery.protocol.FrequencyCap
import ee.schimke.livery.protocol.Manifest
import ee.schimke.livery.protocol.PlacementRule
import ee.schimke.livery.protocol.TemplateEvent
import ee.schimke.livery.protocol.TemplateRef
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Slots that know from the catalog whether to show nothing, something, or ask the server (PROTOCOL.md §8.4). */
val OptionalSlotsTest by testSuite {
  test("no rule and no ask is no, without a request") {
    val app = App(testScope)
    assertEquals(SlotContent.No, app.slots.content("home"))
    app.visit { delay(60_000) }
    assertEquals(0, app.asked.size)
    assertEquals(listOf<String?>(null), app.shown)
  }

  test("a rule is yes, without a request") {
    val app = App(testScope, rules = listOf(rule("house")))
    app.visit { delay(60_000) }
    assertEquals(0, app.asked.size)
    assertEquals(listOf<String?>("local:house"), app.shown)
  }

  test("an ask is maybe, and the server decides") {
    val app = App(testScope, asks = listOf(ask()))
    app.answer = { card("poll") }
    assertIs<SlotContent.Maybe>(app.slots.content("home"))
    app.visit { delay(100) }
    assertEquals(listOf(null, "poll"), app.shown)
  }

  test("an ask for someone else is no, without a request") {
    val app = App(testScope, asks = listOf(ask().copy(conditions = Conditions(segments = setOf("attendee")))))
    app.visit { delay(60_000) }
    assertEquals(0, app.asked.size)
  }

  test("nothing is an answer that holds for its time") {
    val app = App(testScope, asks = listOf(ask(ttl = 300, every = 5)))
    app.visit { delay(100_000) }
    app.visit { delay(100_000) }
    assertEquals(1, app.asked.size)
    app.visit { delay(150_000) }
    assertEquals(2, app.asked.size)
  }

  test("a card on screen is asked about every few seconds, and changes in place") {
    val app = App(testScope, asks = listOf(ask(ttl = 300, every = 5)))
    app.answer = { card("poll", revision = it.toLong()) }
    app.visit { delay(21_000) }
    assertEquals(5, app.asked.size)
    assertEquals(listOf(null, "poll", "poll", "poll", "poll", "poll"), app.shown)
    // Nothing asks once the slot has left.
    delay(60_000)
    assertEquals(5, app.asked.size)
  }

  test("an answer that still holds is there on the first frame") {
    val app = App(testScope, asks = listOf(ask(ttl = 300)))
    app.answer = { card("poll") }
    app.visit { delay(100) }
    assertEquals("poll", app.first())
    delay(300_000)
    assertNull(app.first())
  }

  test("a card shows at most three times, then the server isn't asked") {
    val app = App(testScope, asks = listOf(ask(ttl = 10).copy(frequency = FrequencyCap(3, 86_400))))
    app.answer = { card("poll") }
    val visits = (1..5).map {
      app.visit { delay(1_000) }
      delay(120_000)
      app.shown.last() == "poll"
    }
    assertEquals(listOf(true, true, true, false, false), visits)
    assertEquals(3, app.asked.size)
  }

  test("each card has its own count") {
    val app = App(testScope, asks = listOf(ask(ttl = 10).copy(answerFrequency = FrequencyCap(1, 86_400))))
    var id = "first"
    app.answer = { card(id) }
    val visits = listOf("first", "first", "second", "second").map {
      id = it
      app.visit { delay(1_000) }
      delay(120_000)
      app.shown.last()
    }
    assertEquals(listOf("first", null, "second", null), visits)
  }

  test("a slot back within the visit is the same showing") {
    val app = App(testScope, asks = listOf(ask().copy(frequency = FrequencyCap(1, 86_400))))
    app.answer = { card("poll") }
    repeat(4) {
      app.visit { delay(5_000) }
      assertEquals("poll", app.shown.last())
      delay(10_000)
    }
    delay(120_000)
    app.visit { delay(5_000) }
    assertNull(app.shown.last())
  }

  test("reaching the cap doesn't take the card off the screen") {
    val app = App(testScope, asks = listOf(ask(every = 5).copy(frequency = FrequencyCap(1, 86_400))))
    app.answer = { card("poll") }
    app.visit {
      delay(10_000)
      // A refreshed catalog works everything out again.
      app.planner.invalidate()
      delay(120_000)
      assertEquals("poll", app.shown.last())
    }
  }

  test("the catalogs own content fills in when the server has nothing") {
    val app = App(testScope, rules = listOf(rule("house")), asks = listOf(ask().copy(priority = 1)))
    app.visit { delay(1_000) }
    assertEquals(listOf(null, "local:house"), app.shown)
  }

  test("a rule as important as an ask draws without asking") {
    val app = App(testScope, rules = listOf(rule("house")), asks = listOf(ask()))
    app.visit { delay(1_000) }
    assertEquals(listOf<String?>("local:house"), app.shown)
    assertEquals(0, app.asked.size)
  }

  test("an ask starts and ends while its slot is on screen") {
    val app = App(testScope, asks = listOf(ask(ttl = 10).copy(startEpochMs = 60_000, endEpochMs = 120_000)))
    app.answer = { card("poll") }
    app.visit {
      delay(50_000)
      assertEquals(0, app.asked.size)
      delay(20_000)
      assertEquals("poll", app.shown.last())
      delay(60_000)
      assertNull(app.shown.last())
      val asked = app.asked.size
      delay(600_000)
      assertEquals(asked, app.asked.size)
    }
  }

  test("a card back after another took its place counts again") {
    val app = App(testScope, asks = listOf(ask(ttl = 10, every = 10).copy(answerFrequency = FrequencyCap(1, 86_400))))
    var id = "first"
    app.answer = { card(id) }
    app.visit {
      delay(5_000)
      assertEquals("first", app.shown.last())
      id = "second"
      delay(120_000)
      assertEquals("second", app.shown.last())
      id = "first"
      delay(20_000)
      assertNull(app.shown.last())
    }
  }

  test("two screens with the same slot ask once") {
    val app = App(testScope, asks = listOf(ask(ttl = 300, every = 5)))
    app.answer = { card("poll") }
    val other = testScope.launch { app.slots.follow("home").collect {} }
    app.visit { delay(11_000) }
    other.cancel()
    assertEquals(3, app.asked.size)
  }

  test("an open slot asks again for someone who signs in") {
    val app = App(testScope, asks = listOf(ask(ttl = 300)))
    app.visit {
      delay(1_000)
      app.answer = { card("theirs") }
      app.slots.clear()
      delay(1_000)
      assertEquals("theirs", app.shown.last())
    }
    assertEquals(2, app.asked.size)
  }

  test("signing in and out changes whether an open slot asks") {
    val app = App(testScope, asks = listOf(ask(ttl = 10).copy(conditions = Conditions(segments = setOf("attendee")))))
    app.answer = { card("theirs") }
    app.visit {
      delay(30_000)
      assertEquals(0, app.asked.size)
      app.segments = setOf("attendee")
      app.slots.clear()
      delay(1_000)
      assertEquals("theirs", app.shown.last())
      app.segments = emptySet()
      app.slots.clear()
      delay(1_000)
      assertNull(app.shown.last())
      delay(60_000)
      assertEquals(1, app.asked.size)
    }
  }

  test("an open slot starts no new card once the ask's cap is reached") {
    val app = App(testScope, asks = listOf(ask(ttl = 120, every = 5).copy(frequency = FrequencyCap(1, 86_400))))
    app.answer = { if (it == 1) card("first") else null }
    app.visit {
      delay(10_000)
      assertNull(app.shown.last())
      assertEquals(2, app.asked.size)
      app.answer = { card("second") }
      delay(600_000)
      assertNull(app.shown.last())
      assertEquals(2, app.asked.size)
    }
  }

  test("the catalog's own content keeps to its cap after a card took its place") {
    val house = rule("house").copy(frequency = FrequencyCap(1, 86_400))
    val app = App(testScope, rules = listOf(house), asks = listOf(ask(ttl = 10, every = 10).copy(priority = 1)))
    app.visit {
      delay(5_000)
      assertEquals("local:house", app.shown.last())
      app.answer = { card("poll") }
      delay(120_000)
      assertEquals("poll", app.shown.last())
      app.answer = { null }
      delay(20_000)
      assertNull(app.shown.last())
    }
  }

  test("a card at its cap isn't on the first frame of a later visit") {
    val app = App(testScope, asks = listOf(ask(ttl = 300, every = 5).copy(frequency = FrequencyCap(1, 86_400))))
    app.answer = { card("poll") }
    app.visit { delay(21_000) }
    assertEquals("poll", app.first())
    delay(120_000)
    assertNull(app.first())
  }

  test("an answer that holds for a second isn't shown anew after it") {
    val app = App(testScope, asks = listOf(ask(ttl = 1)))
    app.answer = { card("poll") }
    app.visit { delay(100) }
    assertEquals("poll", app.first())
    delay(1_400)
    assertNull(app.first())
  }

  test("a server that fails is asked again more and more rarely") {
    val app = App(testScope, asks = listOf(ask(ttl = 3_600)))
    app.answer = { error("down") }
    app.visit { delay(600_000) }
    // At 0, 30, 90, 210, 450 seconds, then every 300 at most.
    assertEquals(5, app.asked.size)
    assertEquals(listOf<String?>(null), app.shown)
  }

  test("an open slot asks again once its cap has run its time") {
    val app = App(testScope, asks = listOf(ask(ttl = 10).copy(frequency = FrequencyCap(1, 3_600))))
    app.answer = { card("poll") }
    app.visit { delay(1_000) }
    delay(120_000)
    app.visit {
      delay(3_000_000)
      assertNull(app.shown.last())
      assertEquals(1, app.asked.size)
      delay(600_000)
      assertEquals("poll", app.shown.last())
    }
  }

  test("a capped ask takes over from the catalog's own content once its cap has run its time") {
    val app = App(testScope, rules = listOf(rule("house")), asks = listOf(ask(ttl = 10).copy(priority = 1, frequency = FrequencyCap(1, 3_600))))
    app.answer = { card("poll") }
    app.visit { delay(1_000) }
    delay(120_000)
    app.visit {
      delay(3_000_000)
      assertEquals("local:house", app.shown.last())
      delay(600_000)
      assertEquals("poll", app.shown.last())
    }
  }

  test("the catalog's own content at its cap isn't on the first frame of a later visit") {
    val house = rule("house").copy(frequency = FrequencyCap(1, 86_400))
    val app = App(testScope, rules = listOf(house), asks = listOf(ask(ttl = 300).copy(priority = 1)))
    app.visit { delay(5_000) }
    assertEquals("local:house", app.first())
    delay(120_000)
    assertNull(app.first())
  }

  test("the catalog's own content without a cap is on the first frame of every visit") {
    val app = App(testScope, rules = listOf(rule("house")), asks = listOf(ask(ttl = 300).copy(priority = 1, frequency = FrequencyCap(3, 86_400))))
    repeat(3) {
      app.visit { delay(5_000) }
      delay(120_000)
      if (it < 2) assertEquals("local:house", app.first())
    }
    val alone = App(testScope, rules = listOf(rule("house")))
    alone.visit { delay(5_000) }
    delay(120_000)
    assertEquals("local:house", alone.first())
  }

  for ((what, limited) in listOf(
    "the ask's" to ask(ttl = 3_600).copy(frequency = FrequencyCap(2, 86_400)),
    "its own" to ask(ttl = 3_600).copy(answerFrequency = FrequencyCap(2, 86_400)),
  )) test("a card scrolled away counts again when it is back, and at $what cap stays away") {
    val app = App(testScope, asks = listOf(limited))
    app.answer = { card("poll") }
    val events = app.slots.events(EventSink {}, testScope.backgroundScope)
    fun event(type: TemplateEvent.Type) = events.emit(TemplateEvent(type, testScope.currentTime, "home", "poll"))
    suspend fun counted() = app.counts.impressions("ask:cards:poll", 0)
    val screen = testScope.launch { app.slots.follow("home").collect { app.last = it } }
    delay(1_000)
    event(TemplateEvent.Type.Impression)
    delay(300_000)
    // Out of the list and soon back: the same showing.
    event(TemplateEvent.Type.Leave)
    delay(10_000)
    event(TemplateEvent.Type.Impression)
    delay(300_000)
    assertEquals(1, counted())
    event(TemplateEvent.Type.Leave)
    delay(120_000)
    assertIs<SlotShown.Answered>(app.last)
    event(TemplateEvent.Type.Impression)
    delay(300_000)
    assertEquals(2, counted())
    assertIs<SlotShown.Answered>(app.last)
    event(TemplateEvent.Type.Leave)
    delay(120_000)
    assertEquals(SlotShown.Nothing, app.last)
    screen.cancel()
  }

  test("a card scrolled away isn't shown anew from an expired answer") {
    val app = App(testScope, asks = listOf(ask(ttl = 100, every = 5)))
    app.answer = { card("poll") }
    val events = app.slots.events(EventSink {}, testScope.backgroundScope)
    fun event(type: TemplateEvent.Type) = events.emit(TemplateEvent(type, testScope.currentTime, "home", "poll"))
    val screen = testScope.launch { app.slots.follow("home").collect { app.last = it } }
    delay(1_000)
    event(TemplateEvent.Type.Impression)
    delay(10_000)
    app.answer = { error("down") }
    delay(300_000)
    // On screen it stays, however old.
    assertIs<SlotShown.Answered>(app.last)
    event(TemplateEvent.Type.Leave)
    delay(70_000)
    assertEquals(SlotShown.Nothing, app.last)
    app.answer = { card("poll") }
    delay(300_000)
    assertIs<SlotShown.Answered>(app.last)
    screen.cancel()
  }

  test("a card scrolled away is asked about as rarely as an empty slot") {
    val app = App(testScope, asks = listOf(ask(ttl = 1_000, every = 5)))
    app.answer = { card("poll") }
    val events = app.slots.events(EventSink {}, testScope.backgroundScope)
    fun event(type: TemplateEvent.Type) = events.emit(TemplateEvent(type, testScope.currentTime, "home", "poll"))
    val screen = testScope.launch { app.slots.follow("home").collect { app.last = it } }
    delay(1_000)
    event(TemplateEvent.Type.Impression)
    event(TemplateEvent.Type.Leave)
    delay(70_000)
    val asked = app.asked.size
    delay(300_000)
    assertEquals(asked, app.asked.size)
    // Back on screen: asked about at once, then every few seconds again.
    event(TemplateEvent.Type.Impression)
    delay(11_000)
    assertEquals(asked + 3, app.asked.size)
    screen.cancel()
  }

  test("a card that never draws is asked about as rarely as an empty slot") {
    val app = App(testScope, asks = listOf(ask(ttl = 300, every = 5)))
    app.answer = { PlacementAnswer("new", "unheard-of", data("new")) }
    val screen = testScope.launch { app.slots.follow("home").collect { app.last = it } }
    delay(290_000)
    assertIs<SlotShown.Answered>(app.last)
    assertEquals(1, app.asked.size)
    screen.cancel()
  }

  test("screens share the wait after a failure") {
    val app = App(testScope, asks = listOf(ask(ttl = 3_600)))
    app.answer = { error("down") }
    val other = testScope.launch { app.slots.follow("home").collect {} }
    app.visit { delay(20_000) }
    other.cancel()
    assertEquals(1, app.asked.size)
    // Opened again: still waiting.
    app.visit { delay(5_000) }
    assertEquals(1, app.asked.size)
    app.visit { delay(10_000) }
    assertEquals(2, app.asked.size)
  }

  test("a screen opened and closed quickly asks at most every two seconds") {
    val app = App(testScope, asks = listOf(ask()))
    repeat(10) { app.visit { delay(20) } }
    assertEquals(1, app.asked.size)
    app.visit { delay(3_000) }
    assertEquals(2, app.asked.size)
  }

  test("a second card of a kind is planned from memory") {
    val app = App(testScope, asks = listOf(ask()))
    val first = SlotShown.Answered(ask(), card("first"))
    val second = SlotShown.Answered(ask(), card("second"))
    app.slots.prepare()
    assertNull(app.slots.planNow("home", first))
    val usual = assertIs<PlanResult.Ready>(app.slots.plan("home", second))
    app.slots.plan("home", first)
    assertEquals(usual, app.slots.planNow("home", second))
  }

  test("a card on screen stays while the server is down") {
    val app = App(testScope, asks = listOf(ask(ttl = 10, every = 5)))
    app.answer = { if (it == 1) card("poll") else error("down") }
    app.visit { delay(60_000) }
    assertEquals(listOf(null, "poll"), app.shown)
  }

  test("each thing has its own answer") {
    val app = App(testScope, asks = listOf(ask()))
    app.answer = { card(app.asked.last().params["session"].orEmpty()) }
    app.visit(mapOf("session" to "1")) { delay(100) }
    app.visit(mapOf("session" to "2")) { delay(100) }
    assertEquals(listOf(null, "1", null, "2"), app.shown)
  }

  test("the answer to an action replaces the card, unless it is older") {
    val app = App(testScope, asks = listOf(ask()))
    app.answer = { card("poll", revision = 5) }
    app.visit {
      delay(100)
      app.slots.update(card("poll", revision = 4))
      app.slots.update(card("poll", revision = 6))
      delay(100)
    }
    assertEquals(listOf(null, 5L, 6L), app.revisions)
  }

  test("answers are kept between runs, and forgotten on request") {
    val app = App(testScope, asks = listOf(ask()))
    app.answer = { card("poll") }
    app.visit { delay(100) }
    val again = App(testScope, asks = listOf(ask()), store = app.store)
    again.slots.prepare()
    assertEquals("poll", again.first())
    again.slots.clear()
    assertNull(again.first())
    val third = App(testScope, asks = listOf(ask()), store = app.store)
    third.slots.prepare()
    assertNull(third.first())
  }

  test("an answer for someone who signed out meanwhile is dropped") {
    val app = App(testScope, asks = listOf(ask()))
    app.answer = { delay(1_000); card("poll") }
    app.visit { delay(500); app.slots.clear(); delay(1_000) }
    assertNull(app.shown.last())
  }

  test("an answer is drawn as the reader says, and its events say where") {
    val app = App(testScope, asks = listOf(ask()))
    app.answer = { card("poll") }
    app.visit { delay(100) }
    val plan = assertIs<PlanResult.Ready>(app.slots.plan("home", app.last)).plan
    assertEquals("tile-default", plan.template.entry.designId)
    assertEquals("home", plan.decision?.placement)
    assertEquals("poll", plan.decisionId)
  }

  test("a kind the catalog doesnt know draws nothing") {
    val app = App(testScope, asks = listOf(ask()))
    app.answer = { card("poll").copy(kind = "new") }
    app.visit { delay(100) }
    assertIs<PlanResult.Fallback>(app.slots.plan("home", app.last))
  }
}

private fun rule(id: String) = PlacementRule(id, "home", TemplateRef(designId = "tile-default"), data("House"))

private fun ask(ttl: Long = 300, every: Long? = null) = AskRule("cards", "home", ttlSeconds = ttl, everySeconds = every)

private fun card(id: String, revision: Long = 0) = PlacementAnswer(id, "test.tile", data(id), revision)

private fun data(name: String) = JsonObject(mapOf("name" to JsonPrimitive(name)))

/** An app with one catalog and a server, in virtual time. */
@OptIn(ExperimentalCoroutinesApi::class)
private class App(
  private val scope: TestScope,
  rules: List<PlacementRule> = emptyList(),
  asks: List<AskRule> = emptyList(),
  val store: KeyValueStore = MemoryKeyValueStore(),
) {
  private val clock = Clock { scope.currentTime }
  private val manifest: Manifest = Fx.manifest(expires = Long.MAX_VALUE).copy(placements = rules, asks = asks)
  private val repository = TemplateRepository(
    StaticSource("https://cdn.example/c"), { _, _ -> FetchResult.Failed(503, "down") }, FakeCrypto, TrustPolicy.AllowUnsigned,
    MemoryBlobStore(), MemoryKeyValueStore(), clock, listOf(Fx.inApp),
    TemplateRepository.Bundled(manifest) { sha -> Fx.blob("default-v7").takeIf { FakeCrypto.sha(it) == sha } ?: Fx.blob("default-v8") },
  )
  val planner = SlotPlanner(repository, {}, clock)

  /** The server's answer to its nth question. */
  var answer: suspend (Int) -> PlacementAnswer? = { null }
  val asked = mutableListOf<PlacementAsk>()
  val counts = MemoryFrequencyStore()

  /** Who is signed in. */
  var segments = emptySet<String>()

  val slots = OptionalSlots(
    repository, LocalRulesDecider({ repository.current() }, counts),
    server = { asked += it; delay(50); answer(asked.size) },
    reader = { _, a -> if (a.kind == "test.tile") ContractDataset("live/status-tile@1", a.value) else null },
    planner = planner, clock = clock,
    context = { DecisionContext(platform = "test", locale = "en", appVersion = 1, bucketingId = "u", segments = segments) },
    query = { TemplateQuery(it, Fx.inApp) },
    store = store,
  )

  val shown = mutableListOf<String?>()
  val revisions = mutableListOf<Long?>()
  var last: SlotShown = SlotShown.Nothing

  fun first(): String? = id(slots.now("home") ?: SlotShown.Nothing)

  /** A screen with the slot, open for as long as [block] runs. What it draws is reported as a player would. */
  suspend fun visit(params: Map<String, String> = emptyMap(), block: suspend CoroutineScope.() -> Unit) {
    val job = scope.launch {
      var drawn: String? = null
      slots.follow("home", params).collect {
        last = it
        shown += id(it)
        revisions += (it as? SlotShown.Answered)?.answer?.revision
        if (id(it) != drawn) id(it)?.let { id -> slots.count(TemplateEvent(TemplateEvent.Type.Impression, scope.currentTime, "home", id)) }
        drawn = id(it)
      }
    }
    scope.block()
    job.cancel()
    job.join()
  }

  private fun id(shown: SlotShown) = when (shown) {
    SlotShown.Nothing -> null
    is SlotShown.Local -> shown.decision.decisionId
    is SlotShown.Answered -> shown.answer.id
  }
}
