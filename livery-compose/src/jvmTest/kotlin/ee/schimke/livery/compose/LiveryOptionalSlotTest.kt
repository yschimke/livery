@file:OptIn(ExperimentalTestApi::class)

package ee.schimke.livery.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testScope
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.livery.client.ActionRouter
import ee.schimke.livery.client.Clock
import ee.schimke.livery.client.ContractDataset
import ee.schimke.livery.client.DecisionContext
import ee.schimke.livery.client.EventSink
import ee.schimke.livery.client.FetchResult
import ee.schimke.livery.client.Fetcher
import ee.schimke.livery.client.JavaCrypto
import ee.schimke.livery.client.LocalRulesDecider
import ee.schimke.livery.client.MemoryBlobStore
import ee.schimke.livery.client.MemoryFrequencyStore
import ee.schimke.livery.client.MemoryKeyValueStore
import ee.schimke.livery.client.OptionalSlots
import ee.schimke.livery.client.PlacementAnswer
import ee.schimke.livery.client.SlotPlanner
import ee.schimke.livery.client.SlotShown
import ee.schimke.livery.client.StaticSource
import ee.schimke.livery.client.TemplateQuery
import ee.schimke.livery.client.TemplateRepository
import ee.schimke.livery.client.TrustPolicy
import ee.schimke.livery.protocol.AskRule
import ee.schimke.livery.protocol.Contract
import ee.schimke.livery.protocol.Design
import ee.schimke.livery.protocol.FrequencyCap
import ee.schimke.livery.protocol.InstallPolicy
import ee.schimke.livery.protocol.Manifest
import ee.schimke.livery.protocol.PlacementRule
import ee.schimke.livery.protocol.PlayerCapabilities
import ee.schimke.livery.protocol.Surfaces
import ee.schimke.livery.protocol.Target
import ee.schimke.livery.protocol.TemplateEntry
import ee.schimke.livery.protocol.TemplateRef
import java.io.File
import kotlin.test.assertEquals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import okio.ByteString.Companion.toByteString

/** An optional slot on a screen: no room when empty, the catalog's own content on the first frame, the server's when it answers. */
val LiveryOptionalSlotTest by testSuite(testConfig = TestConfig.testScope(isEnabled = false)) {
  test("a slot no rule names takes no room and asks nobody") {
    val app = SlotApp()
    runComposeUiTest {
      screen(app)
      waitForIdle()
      assertEquals(0.dp, height())
      assertEquals(0, app.asked)
    }
  }

  test("the catalogs own content is there on the first frame, without a request") {
    val app = SlotApp(rules = listOf(PlacementRule("house", "home", TemplateRef(designId = "banner-classic"))))
    runComposeUiTest {
      mainClock.autoAdvance = false
      screen(app)
      mainClock.advanceTimeByFrame()
      assertEquals(120.dp, height())
      assertEquals(0, app.asked)
    }
  }

  test("a slot the server may fill takes room once it has") {
    val app = SlotApp(asks = listOf(AskRule("cards", "home")))
    runComposeUiTest {
      screen(app)
      waitForIdle()
      assertEquals(0.dp, height())
      app.answer = PlacementAnswer("poll", "promo", JsonObject(emptyMap()))
      app.gate.complete(Unit)
      waitUntil(timeoutMillis = 10_000) { height() == 120.dp }
      onNodeWithTag("livery:home:banner-classic").assertExists()
    }
  }

  test("a card that takes anothers place leaves no gap") {
    val app = SlotApp(asks = listOf(AskRule("cards", "home")))
    app.answer = PlacementAnswer("first", "promo", JsonObject(emptyMap()))
    app.gate.complete(Unit)
    lateinit var state: OptionalSlotState
    runComposeUiTest {
      screen(app) { state = it }
      waitUntil(timeoutMillis = 10_000) { height() == 120.dp }
      mainClock.autoAdvance = false
      val shown = state.shown as SlotShown.Answered
      runOnUiThread { state.shown = shown.copy(answer = shown.answer.copy(id = "second")) }
      mainClock.advanceTimeByFrame()
      assertEquals(120.dp, height())
    }
  }

  test("the catalogs own card that takes anothers place leaves no gap") {
    val app = SlotApp(rules = listOf(PlacementRule("house", "home", TemplateRef(designId = "banner-classic"))))
    lateinit var state: OptionalSlotState
    runComposeUiTest {
      screen(app) { state = it }
      waitUntil(timeoutMillis = 10_000) { height() == 120.dp }
      mainClock.autoAdvance = false
      val shown = state.shown as SlotShown.Local
      runOnUiThread { state.shown = SlotShown.Local(shown.decision.copy(decisionId = "local:other")) }
      mainClock.advanceTimeByFrame()
      assertEquals(120.dp, height())
    }
  }

  test("a kind nothing draws takes no room") {
    val app = SlotApp(asks = listOf(AskRule("cards", "home")))
    app.answer = PlacementAnswer("new", "unheard-of", JsonObject(emptyMap()))
    app.gate.complete(Unit)
    lateinit var state: OptionalSlotState
    runComposeUiTest {
      screen(app) { state = it }
      waitUntil(timeoutMillis = 10_000) { app.asked == 1 && state.shown != SlotShown.Nothing && state.isEmpty }
      assertEquals(0.dp, height())
    }
  }

  test("a card that drew counts towards its cap") {
    val counts = MemoryFrequencyStore()
    val app = SlotApp(asks = listOf(AskRule("cards", "home", frequency = FrequencyCap(1, 3_600))), counts = counts)
    app.answer = PlacementAnswer("poll", "promo", JsonObject(emptyMap()))
    app.gate.complete(Unit)
    runComposeUiTest {
      screen(app)
      waitUntil(timeoutMillis = 10_000) { runBlocking { counts.impressions("ask:cards", 0) } == 1 }
    }
  }

  test("nothing is asked while the screen is stopped") {
    val app = SlotApp(asks = listOf(AskRule("cards", "home")), state = Lifecycle.State.CREATED)
    app.gate.complete(Unit)
    runComposeUiTest {
      screen(app)
      waitForIdle()
      assertEquals(0, app.asked)
      runOnIdle { app.lifecycle.currentState = Lifecycle.State.RESUMED }
      waitUntil(timeoutMillis = 10_000) { app.asked == 1 }
    }
  }
}

private fun ComposeUiTest.screen(app: SlotApp, seen: (OptionalSlotState) -> Unit = {}) = setContent {
  CompositionLocalProvider(LocalLifecycleOwner provides app) {
    val state = rememberOptionalSlot(app.slots, "home").also(seen)
    Column(Modifier.testTag("screen")) { LiveryOptionalSlot(state, app.host, Modifier.size(320.dp, 120.dp)) }
  }
}

private fun ComposeUiTest.height() = if (onAllNodesWithTag("screen").fetchSemanticsNodes().isEmpty()) 0.dp else onNodeWithTag("screen").getUnclippedBoundsInRoot().height

private val samples by lazy { File(requireNotNull(System.getProperty("livery.samples")) { "run through Gradle: gradle/sample-catalogs.gradle.kts" }) }

private class SlotApp(
  rules: List<PlacementRule> = emptyList(), asks: List<AskRule> = emptyList(),
  counts: MemoryFrequencyStore = MemoryFrequencyStore(), state: Lifecycle.State = Lifecycle.State.RESUMED,
) : LifecycleOwner {
  override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = state }
  private val clock = Clock { System.currentTimeMillis() }
  private val caps = PlayerCapabilities(Surfaces.IN_APP, maxRcApiLevel = 7, profiles = setOf("androidx"))
  private val contract = Contract("promo/banner", 1)
  private val bytes = File(samples, "designs/banner-classic/in-app.rc").readBytes().toByteString()
  private val repository = TemplateRepository(
    StaticSource("https://catalog.invalid/"), Fetcher { _, _ -> FetchResult.Failed(503, "offline") }, JavaCrypto, TrustPolicy.AllowUnsigned,
    MemoryBlobStore(), MemoryKeyValueStore(), clock, listOf(caps),
    TemplateRepository.Bundled(
      Manifest(
        catalog = "slots", serial = 1, generatedAtEpochMs = 0, expiresAtEpochMs = Long.MAX_VALUE,
        contracts = listOf(contract), designs = listOf(Design("banner-classic", contract.ref, "Classic", install = InstallPolicy.Always)),
        templates = listOf(TemplateEntry(bytes.sha256().hex(), bytes.size.toLong(), "banner-classic", contract.ref, Target(Surfaces.IN_APP, 7, listOf("androidx")))),
        placements = rules, asks = asks,
      ),
    ) { sha -> bytes.takeIf { it.sha256().hex() == sha } },
  )

  @Volatile var asked = 0
  @Volatile var answer: PlacementAnswer? = null
  /** The server says nothing until this is done. */
  val gate = kotlinx.coroutines.CompletableDeferred<Unit>()

  val slots = OptionalSlots(
    repository, LocalRulesDecider({ repository.current() }, counts),
    server = { asked++; gate.await(); answer },
    reader = { _, a -> if (a.kind == "promo") ContractDataset(contract.ref, a.value) else null },
    planner = SlotPlanner(repository, {}, clock), clock = clock,
    context = { DecisionContext(platform = "test", locale = "en", appVersion = 1, bucketingId = "u") },
    query = { TemplateQuery(it, caps) },
  )
  val host = LiveryHost(repository, ActionRouter(emptyMap(), { false }, {}, clock), slots.events(EventSink { }, CoroutineScope(Dispatchers.Default)), clock)

  init {
    // As an app does behind its splash screen.
    runBlocking { slots.prepare() }
  }
}
