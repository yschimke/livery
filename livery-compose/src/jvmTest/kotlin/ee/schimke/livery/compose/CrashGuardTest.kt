package ee.schimke.livery.compose

import de.infix.testBalloon.framework.core.testSuite
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import ee.schimke.composeai.rccreation.compose.capture.RemoteCreationDisplayInfo
import ee.schimke.composeai.rccreation.compose.capture.captureCommonRemoteDocument
import ee.schimke.composeai.rccreation.compose.layout.RemoteCanvas
import ee.schimke.composeai.rccreation.compose.layout.RemoteOffset
import ee.schimke.composeai.rccreation.compose.layout.RemoteSize
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxSize
import ee.schimke.composeai.rccreation.compose.state.RemoteColor
import ee.schimke.composeai.rccreation.compose.state.RemotePaint
import ee.schimke.composeai.rccreation.compose.state.rf
import ee.schimke.livery.client.ActionRouter
import ee.schimke.livery.client.Bindings
import ee.schimke.livery.client.Clock
import ee.schimke.livery.client.CrashGuard
import ee.schimke.livery.client.FetchResult
import ee.schimke.livery.client.Fetcher
import ee.schimke.livery.client.JavaCrypto
import ee.schimke.livery.client.KeyValueStore
import ee.schimke.livery.client.LoadedTemplate
import ee.schimke.livery.client.MemoryBlobStore
import ee.schimke.livery.client.MemoryKeyValueStore
import ee.schimke.livery.client.PlanResult
import ee.schimke.livery.client.RenderPlan
import ee.schimke.livery.client.StaticSource
import ee.schimke.livery.client.TemplateRepository
import ee.schimke.livery.client.TrustPolicy
import ee.schimke.livery.client.slotTag
import ee.schimke.livery.protocol.Contract
import ee.schimke.livery.protocol.NamedValue
import ee.schimke.livery.protocol.PlayerCapabilities
import ee.schimke.livery.protocol.Surfaces
import ee.schimke.livery.protocol.Target
import ee.schimke.livery.protocol.TemplateEntry
import ee.schimke.livery.protocol.TemplateEvent
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import okio.ByteString.Companion.toByteString

/**
 * A template that takes the app down as it draws does so once: the next launch (a host on the same
 * store) draws the app's fallback for it, reports it, and still plays every other template.
 */
@OptIn(ExperimentalTestApi::class)
val CrashGuardTest by testSuite {
  test("the crash policy fails the app with the players exception") {
    val thrown = assertFails { show(Launch(Storage(), clock), crasher) }
    assertEquals("Too many operations executed", thrown.message)
  }

  test("the fallback policy draws the slots fallback in the same launch") {
    val store = Storage()
    val launch = Launch(store, clock, CardFailurePolicy.Fallback)
    val reason = show(launch, crasher)
    assertTrue(reason != null && "cannot be played" in reason, "the app's fallback, not the card: $reason")
    val error = launch.events.single { it.type == TemplateEvent.Type.Error }
    assertTrue(error.detail.orEmpty().startsWith(CardFailurePolicy.FAILURE_DETAIL_PREFIX), error.detail)
    assertEquals(crasher.entry.sha256, error.sha256)
    // It never took the app down, so nothing is quarantined; other templates still play.
    assertEquals(null, show(launch, fixed))
    assertEquals(emptySet(), runBlocking { Launch(store, clock).repository.crashGuard.quarantined() })
  }

  test("the warning policy draws a warning in the cards place") {
    val launch = Launch(Storage(), clock, CardFailurePolicy.Warning { Box(Modifier.size(320.dp, 48.dp).testTag("warning")) })
    val reason = show(launch, crasher) {
      assertEquals(1, onAllNodesWithTag("warning").fetchSemanticsNodes().size)
    }
    assertEquals(null, reason, "the warning, not the app's fallback")
    assertTrue(launch.events.single { it.type == TemplateEvent.Type.Error }.detail.orEmpty().startsWith(CardFailurePolicy.FAILURE_DETAIL_PREFIX))
  }

  test("under the fallback policy every card of the template draws the fallback") {
    val launch = Launch(Storage(), clock, CardFailurePolicy.Fallback)
    runComposeUiTest {
      var failing by mutableStateOf(false)
      setContent {
        Column {
          LiverySlot(key = "fine", host = launch.host, modifier = Modifier.width(320.dp), fallback = { Box(Modifier.size(320.dp, 48.dp).testTag("native")) }) {
            PlanResult.Ready(RenderPlan(sometimes, contract, times(1)))
          }
          if (failing) {
            LiverySlot(key = "failing", host = launch.host, modifier = Modifier.width(320.dp), fallback = { Box(Modifier.size(320.dp, 48.dp).testTag("native")) }) {
              PlanResult.Ready(RenderPlan(sometimes, contract, times(50_000)))
            }
          }
        }
      }
      repeat(4) { mainClock.advanceTimeBy(16); waitForIdle() }
      assertEquals(0, onAllNodesWithTag("native").fetchSemanticsNodes().size, "the template plays for the first card's data")
      failing = true
      repeat(6) { mainClock.advanceTimeBy(16); waitForIdle() }
      // The card that was already playing it switches too, not only the one that failed.
      assertEquals(2, onAllNodesWithTag("native").fetchSemanticsNodes().size)
    }
  }

  test("a warning is for its own item not the next one of the template") {
    val launch = Launch(Storage(), clock, CardFailurePolicy.Warning { Box(Modifier.size(320.dp, 48.dp).testTag("warning")) })
    runComposeUiTest {
      var plan by mutableStateOf(RenderPlan(sometimes, contract, times(50_000), decisionId = "a"))
      setContent { LiveryTemplate(plan, launch.host, Modifier.width(320.dp)) }
      repeat(4) { mainClock.advanceTimeBy(16); waitForIdle() }
      assertEquals(1, onAllNodesWithTag("warning").fetchSemanticsNodes().size)
      plan = RenderPlan(sometimes, contract, times(1), decisionId = "b")
      repeat(4) { mainClock.advanceTimeBy(16); waitForIdle() }
      assertEquals(0, onAllNodesWithTag("warning").fetchSemanticsNodes().size, "the next item plays")
    }
  }

  test("a template that failed stays out however many others fail") {
    // Room for one prepared template: the failures must outlast the caches' evictions.
    val resources = LiveryResources(Launch(Storage(), clock).repository, maxTemplates = 1)
    resources.markUnplayable(crasher)
    resources.markUnplayable(other)
    assertTrue(resources.cannotPlay(crasher))
    assertTrue(resources.cannotPlay(other))
    assertTrue(!resources.cannotPlay(fixed))
  }

  test("a templates failure is reported once however many others fail") {
    val resources = LiveryResources(Launch(Storage(), clock).repository, maxTemplates = 1)
    assertTrue(resources.newFailure(crasher))
    assertTrue(resources.newFailure(other))
    assertTrue(!resources.newFailure(crasher), "reported again after another template's failure")
  }

  test("a slot prepared ahead on the next launch still draws the fallback") {
    val store = Storage()
    assertFails { show(Launch(store, clock), crasher) }

    // The next launch plans the slot ahead (a feed page arriving), so the slot draws its kept answer
    // on its first frame: that answer must not play the template that took the app down.
    val second = Launch(store, clock)
    store.readDelayMs = 1_000
    runBlocking { second.host.resources.prepareSlot("feed", crasher.entry.sha256) { PlanResult.Ready(RenderPlan(crasher, contract, Bindings(emptyMap()))) } }
    val reason = show(second, crasher, slotId = "feed")
    assertTrue(reason != null && "cannot be played" in reason, "the app's fallback, not the card: $reason")
  }

  test("a template that crashed the app draws the fallback on the next launch") {
    val store = Storage()
    // The first launch: the card fails the app as it draws, as it would on a device.
    assertFails { show(Launch(store, clock), crasher) }

    val second = Launch(store, clock)
    val reason = show(second, crasher)
    assertTrue(reason != null && "cannot be played" in reason, "the app's fallback, not the card: $reason")
    val error = second.events.single { it.type == TemplateEvent.Type.Error }
    assertEquals(crasher.entry.sha256, error.sha256)
    assertTrue(error.detail.orEmpty().startsWith(CrashGuard.CRASH_DETAIL_PREFIX), error.detail)

    // The catalog's fixed template is another hash: it plays, in the same launch.
    assertEquals(null, show(second, fixed))
    // Reported once per launch, however many slots show it.
    show(second, crasher)
    assertEquals(1, second.events.count { it.type == TemplateEvent.Type.Error })
  }

  test("a template that drew is never quarantined") {
    val store = Storage()
    assertEquals(null, show(Launch(store, clock), fixed))
    val next = Launch(store, clock)
    assertEquals(emptySet(), runBlocking { next.repository.crashGuard.quarantined() })
    assertEquals(null, show(next, fixed))
  }

  test("clearing the guard lets a template try again") {
    val store = Storage()
    assertFails { show(Launch(store, clock), crasher) }
    runBlocking { CrashGuard(store.also { it.dead = false }).clear() }
    // Not quarantined any more: it draws, and fails, again.
    assertFails { show(Launch(store, clock), crasher) }
  }

  /**
   * A slot that leaves before its card draws: its plan, still running in the background past the
   * first-frame budget, finishes after it left. The template is not suspected on the next launch.
   */
  test("a slot that left before its card drew quarantines nothing") {
    val store = Storage()
    val launch = Launch(store, clock)
    val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
    runComposeUiTest {
      var shown by androidx.compose.runtime.mutableStateOf(true)
      setContent {
        if (shown) {
          LiverySlot(key = fixed.entry.sha256, host = launch.host, modifier = Modifier.width(320.dp)) {
            gate.await()
            PlanResult.Ready(RenderPlan(fixed, contract, Bindings(emptyMap())))
          }
        }
      }
      repeat(4) { mainClock.advanceTimeBy(16); waitForIdle() }
      shown = false
      waitForIdle()
    }
    // The plan finishes now, with no slot to draw it.
    gate.complete(Unit)
    runBlocking {
      kotlinx.coroutines.withTimeout(5_000) {
        while (launch.host.resources.firstFrameScope.coroutineContext[kotlinx.coroutines.Job]!!.children.any { it.isActive }) {
          kotlinx.coroutines.delay(10)
        }
      }
      assertEquals(emptySet(), Launch(store, clock).repository.crashGuard.quarantined())
    }
  }

  test("a plan superseded by a new key quarantines nothing") {
    val store = Storage()
    val launch = Launch(store, clock)
    val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
    runComposeUiTest {
      var key by androidx.compose.runtime.mutableStateOf("first")
      setContent {
        val k = key
        LiverySlot(key = k, host = launch.host, modifier = Modifier.width(320.dp)) {
          // The first key's plan runs past the first-frame budget; the next key's answers at once.
          if (k == "first") gate.await()
          PlanResult.Ready(RenderPlan(if (k == "first") other else fixed, contract, Bindings(emptyMap())))
        }
      }
      repeat(4) { mainClock.advanceTimeBy(16); waitForIdle() }
      key = "second"
      repeat(4) { mainClock.advanceTimeBy(16); waitForIdle() }
      // The first key's plan finishes now, while the slot shows the second key's answer.
      gate.complete(Unit)
      runBlocking {
        kotlinx.coroutines.withTimeout(5_000) {
          while (launch.host.resources.firstFrameScope.coroutineContext[kotlinx.coroutines.Job]!!.children.any { it.isActive }) {
            kotlinx.coroutines.delay(10)
          }
        }
      }
      repeat(4) { mainClock.advanceTimeBy(16); waitForIdle() }
      // The process dies here, with the slot still on screen.
      store.dead = true
    }
    assertEquals(emptySet(), runBlocking { Launch(store, clock).repository.crashGuard.quarantined() })
  }

  test("a slot that leaves while its marker is written quarantines nothing") {
    val store = Storage()
    // No first-frame wait: the slot plans in its own effect, which leaving cancels.
    val launch = Launch(store, clock, firstFrameBudgetMillis = 0)
    val write = kotlinx.coroutines.CompletableDeferred<Unit>()
    runComposeUiTest {
      var shown by androidx.compose.runtime.mutableStateOf(true)
      store.writeGate = write
      setContent {
        if (shown) {
          LiverySlot(key = other.entry.sha256, host = launch.host, modifier = Modifier.width(320.dp)) {
            PlanResult.Ready(RenderPlan(other, contract, Bindings(emptyMap())))
          }
        }
      }
      repeat(4) { mainClock.advanceTimeBy(16); waitForIdle() }
      // The marker is on disk, its write not yet returned, when the slot leaves.
      shown = false
      waitForIdle()
      store.writeGate = null
      write.complete(Unit)
      runBlocking {
        kotlinx.coroutines.withTimeout(5_000) {
          while (launch.host.resources.firstFrameScope.coroutineContext[kotlinx.coroutines.Job]!!.children.any { it.isActive }) {
            kotlinx.coroutines.delay(10)
          }
          kotlinx.coroutines.delay(200)
        }
      }
      store.dead = true
    }
    assertEquals(emptySet(), runBlocking { Launch(store, clock).repository.crashGuard.quarantined() })
  }

  test("a card shown at once is recorded before it draws") {
    val store = Storage()
    // A feed page planned ahead: the slot draws its kept answer at once, before its own plan runs.
    // With no marker written ahead (warmGuardMillis = 0) the card writes its own and waits for it.
    val launch = Launch(store, clock)
    launch.host.resources.warmGuardMillis = 0
    runBlocking { launch.host.resources.prepareSlot("feed", crasher.entry.sha256) { PlanResult.Ready(RenderPlan(crasher, contract, Bindings(emptyMap()))) } }
    val hold = kotlinx.coroutines.CompletableDeferred<Unit>()
    store.writeHold = hold
    runCatching {
      show(launch, crasher, slotId = "feed") {
        // The marker is still being written: the card holds its place rather than draw unrecorded.
        hold.complete(Unit)
        // The write finishes off the test's clock, so on a slow machine it can take more than a few
        // frames: frames until the card draws and takes the app down. A card that never drew would
        // leave and take its marker with it, so it must get there.
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) { mainClock.advanceTimeBy(16); waitForIdle(); Thread.sleep(5) }
      }
    }.also { assertTrue(it.isFailure, "the card drew, and took the app down") }
    // The next launch knows it.
    assertTrue(crasher.entry.sha256 in runBlocking { Launch(store, clock).repository.crashGuard.quarantined() })
  }

  test("a prepared card draws on its first frame and is still recorded") {
    assertTrue(firstFrameOfAPreparedCard(warmGuardMillis = 3_000), "a prepared card shown after the screen's first frame waited a frame")
    // The same card with no marker written ahead waits a frame for its own: what the warm guard saves.
    assertTrue(!firstFrameOfAPreparedCard(warmGuardMillis = 0), "this test means something")

    // A prepared card that takes the app down is still quarantined.
    val second = Launch(Storage(), clock)
    runBlocking { second.host.resources.prepareSlot("feed", crasher.entry.sha256) { PlanResult.Ready(RenderPlan(crasher, contract, Bindings(emptyMap()))) } }
    assertFails { show(second, crasher, slotId = "feed") }
    assertTrue(crasher.entry.sha256 in runBlocking { Launch(second.storage, clock).repository.crashGuard.quarantined() })
  }

  test("a marker written ahead expires when no card draws it") {
    val store = Storage()
    val launch = Launch(store, clock)
    launch.host.resources.warmGuardMillis = 50
    runBlocking {
      launch.host.resources.preload(RenderPlan(crasher, contract, Bindings(emptyMap())))
      kotlinx.coroutines.delay(500)
    }
    // The process ends having drawn nothing: nothing is quarantined.
    store.dead = true
    assertEquals(emptySet(), runBlocking { Launch(store, clock).repository.crashGuard.quarantined() })
  }

  test("a process that ends while a marker is held ahead quarantines its template") {
    // The cost of writing markers ahead: a process that ends while one is held (before its card
    // draws, before it expires, before releaseWarmGuards) quarantines a template that never drew.
    val store = Storage()
    val launch = Launch(store, clock)
    launch.host.resources.warmGuardMillis = 60_000
    runBlocking { launch.host.resources.preload(RenderPlan(crasher, contract, Bindings(emptyMap()))) }
    store.dead = true
    assertEquals(setOf(crasher.entry.sha256), runBlocking { Launch(store, clock).repository.crashGuard.quarantined() })
  }

  test("releasing the warm guards leaves nothing to quarantine") {
    val store = Storage()
    val launch = Launch(store, clock)
    launch.host.resources.warmGuardMillis = 60_000
    runBlocking {
      launch.host.resources.preload(RenderPlan(crasher, contract, Bindings(emptyMap())))
      // The app leaves the foreground before the card is shown.
      launch.host.resources.releaseWarmGuards()
    }
    store.dead = true
    assertEquals(emptySet(), runBlocking { Launch(store, clock).repository.crashGuard.quarantined() })
  }
}

@OptIn(ExperimentalTestApi::class)
/**
   * The app's storage, which outlives a process. A crash on a device ends the process at once, so
   * nothing the app would write as it is torn down reaches the disk: here the test's teardown,
   * which cancels the card's effects, is that moment ([dead]).
   */
  private class Storage : KeyValueStore {
    private val store = MemoryKeyValueStore()
    var dead = false
    /** How long a read takes: a disk slower than the screen's first-frame budget. */
    var readDelayMs = 0L
    /** Holds each write, once it is on disk, before it returns (a file store's switch back from its IO thread). */
    var writeGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null
    override suspend fun get(key: String): String? {
      if (readDelayMs > 0) kotlinx.coroutines.delay(readDelayMs)
      return store.get(key)
    }
    /** Holds each write before it reaches the disk (a slow disk). */
    var writeHold: kotlinx.coroutines.CompletableDeferred<Unit>? = null
    override suspend fun put(key: String, value: String) {
      writeHold?.await()
      if (!dead) store.put(key, value)
      writeGate?.await()
    }
    override suspend fun remove(key: String) { if (!dead) store.remove(key) }
  }

@OptIn(ExperimentalTestApi::class)
/** A process: a repository and host on [storage]. */
  private class Launch(
    val storage: Storage,
    clock: Clock,
    policy: CardFailurePolicy = CardFailurePolicy.Crash,
    firstFrameBudgetMillis: Long = DEFAULT_FIRST_FRAME_BUDGET_MILLIS,
  ) {
    init { storage.dead = false }
    val events = mutableListOf<TemplateEvent>()
    val repository = TemplateRepository(
      StaticSource("https://catalog.invalid/"),
      Fetcher { _, _ -> FetchResult.Failed(503, "offline") },
      JavaCrypto,
      TrustPolicy.AllowUnsigned,
      MemoryBlobStore(),
      storage,
      clock,
      listOf(PlayerCapabilities(Surfaces.IN_APP, maxRcApiLevel = 7, profiles = setOf("androidx"))),
    )
    val host = LiveryHost(
      repository, ActionRouter(emptyMap(), { false }, { }, clock), { events += it }, clock,
      firstFrameBudgetMillis = firstFrameBudgetMillis, failurePolicy = policy,
    )
  }

@OptIn(ExperimentalTestApi::class)
private val clock = Clock { 1_000L }

@OptIn(ExperimentalTestApi::class)
private val contract = Contract("promo/banner", 1)

@OptIn(ExperimentalTestApi::class)
private val red = RemotePaint { color = RemoteColor(Color.Red) }

@OptIn(ExperimentalTestApi::class)
private fun capture(content: @androidx.compose.runtime.Composable () -> Unit): LoadedTemplate {
    val bytes = runBlocking { captureCommonRemoteDocument(RemoteCreationDisplayInfo(320, 120, 160), content = content) }.toByteString()
    return LoadedTemplate(
      entry = TemplateEntry(bytes.sha256().hex(), bytes.size.toLong(), "crafted", contract.ref, Target(Surfaces.IN_APP, 7)),
      design = null, bytes = bytes, origin = LoadedTemplate.Origin.Bundled, contract = contract,
    )
  }

@OptIn(ExperimentalTestApi::class)
// Past the player's cap on draw operations, which it enforces by throwing as it draws.
  private val crasher by lazy {
    capture {
      RemoteCanvas(RemoteModifier.fillMaxSize()) {
        loop(0f.rf, 50_000f.rf, 1f.rf) { i -> drawRect(red, RemoteOffset(i * 0.001f, 0f.rf), RemoteSize(1f.rf, 1f.rf)) }
      }
    }
  }

@OptIn(ExperimentalTestApi::class)
private val other by lazy {
    capture { RemoteCanvas(RemoteModifier.fillMaxSize()) { drawRect(red, RemoteOffset(0f.rf, 0f.rf), RemoteSize(20f.rf, 20f.rf)) } }
  }

@OptIn(ExperimentalTestApi::class)
private val fixed by lazy {
    capture { RemoteCanvas(RemoteModifier.fillMaxSize()) { drawRect(red, RemoteOffset(0f.rf, 0f.rf), RemoteSize(10f.rf, 10f.rf)) } }
  }

@OptIn(ExperimentalTestApi::class)
// Past the cap only for some data: its loop runs `n` times, a value the card binds.
  private val sometimes by lazy {
    capture {
      val n = androidx.compose.runtime.remember { ee.schimke.composeai.rccreation.compose.state.RemoteFloat.createNamedRemoteFloat("n", 1f) }
      RemoteCanvas(RemoteModifier.fillMaxSize()) {
        loop(0f.rf, n, 1f.rf) { i -> drawRect(red, RemoteOffset(i * 0.001f, 0f.rf), RemoteSize(1f.rf, 1f.rf)) }
      }
    }
  }

@OptIn(ExperimentalTestApi::class)
private fun times(n: Int) = Bindings(mapOf("n" to NamedValue.F(n.toFloat())))

@OptIn(ExperimentalTestApi::class)
/** Shows [t] in a slot for a few frames; the fallback's reason, null when the card drew. */
  private fun show(
    launch: Launch,
    t: LoadedTemplate,
    slotId: String? = null,
    check: androidx.compose.ui.test.ComposeUiTest.() -> Unit = {},
  ): String? {
    var reason: String? = null
    runComposeUiTest {
      try {
        setContent {
          LiverySlot(key = t.entry.sha256, host = launch.host, modifier = Modifier.width(320.dp), slotId = slotId, fallback = { r ->
            reason = r
            Box(Modifier.size(320.dp, 48.dp).testTag("native"))
          }) { PlanResult.Ready(RenderPlan(t, contract, Bindings(emptyMap()))) }
        }
        repeat(4) { mainClock.advanceTimeBy(16); waitForIdle() }
        check()
      } catch (e: Throwable) {
        // The process ends here.
        launch.storage.dead = true
        throw e
      }
      if (reason == null) assertEquals(0, onAllNodesWithTag("native").fetchSemanticsNodes().size)
    }
    return reason
  }

@OptIn(ExperimentalTestApi::class)
/** Whether a slot kept by `prepareSlot`, shown after the screen's first frame, draws on the frame it is added. */
  private fun firstFrameOfAPreparedCard(warmGuardMillis: Long): Boolean {
    val launch = Launch(Storage(), clock)
    launch.host.resources.warmGuardMillis = warmGuardMillis
    val plan = RenderPlan(fixed, contract, Bindings(emptyMap()))
    var drawn = false
    runComposeUiTest {
      var shown by mutableStateOf(false)
      setContent {
        Column {
          // Another template's card: Livery's own record that the screen's first frame has drawn.
          LiveryTemplate(RenderPlan(other, contract, Bindings(emptyMap())), launch.host, Modifier.size(320.dp, 48.dp))
          if (shown) {
            LiverySlot(key = fixed.entry.sha256, host = launch.host, modifier = Modifier.width(320.dp), slotId = "feed", fallback = { Box(Modifier.size(320.dp, 48.dp)) }) {
              PlanResult.Ready(plan)
            }
          }
        }
      }
      // Past the screen's first frame, so the first-frame wait can't cover the marker.
      repeat(3) { mainClock.advanceTimeBy(16); waitForIdle() }
      // A feed page arriving: planned ahead for the display the screen composed on.
      waitUntil(timeoutMillis = 10_000) { launch.host.resources.firstFrameDrawn }
      kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
        launch.host.resources.prepareSlot("feed", fixed.entry.sha256) { PlanResult.Ready(plan) }
      }
      mainClock.autoAdvance = false
      shown = true
      mainClock.advanceTimeByFrame()
      // The tag is on drawn cards only, and both templates here share it: the card above and this one.
      drawn = onAllNodesWithTag(plan.slotTag).fetchSemanticsNodes().size == 2
    }
    return drawn
  }
