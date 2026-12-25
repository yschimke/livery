package ee.schimke.livery.compose

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testScope
import de.infix.testBalloon.framework.core.testSuite
import okio.ByteString.Companion.toByteString
import okio.ByteString.Companion.encodeUtf8
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import ee.schimke.composeai.rcplayer.compose.RcDisplay
import ee.schimke.composeai.rcplayer.compose.RcPreparation
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.livery.client.ActionRouter
import ee.schimke.livery.client.Bindings
import ee.schimke.livery.client.Clock
import ee.schimke.livery.client.FetchResult
import ee.schimke.livery.client.Fetcher
import ee.schimke.livery.client.JavaCrypto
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
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking

/**
 * A host prepares its templates off the main thread by default ([LiveryHost.preparation]): a list
 * of slots that scrolls prepares each template once, in the background, and no slot ever composes a
 * template that is not prepared yet.
 */
@OptIn(ExperimentalTestApi::class)
val BackgroundPreparationTest by testSuite(testConfig = TestConfig.testScope(isEnabled = false)) {
  testFixture {
    object {
      val repository = TemplateRepository(
        StaticSource("https://catalog.invalid/"),
        Fetcher { _, _ -> FetchResult.Failed(503, "offline") },
        JavaCrypto,
        TrustPolicy.AllowUnsigned,
        MemoryBlobStore(),
        MemoryKeyValueStore(),
        clock,
        listOf(PlayerCapabilities(Surfaces.IN_APP, maxRcApiLevel = 7, profiles = setOf("androidx"))),
      )

      val host = LiveryHost(repository, ActionRouter(emptyMap(), { false }, { }, clock), { }, clock)
    }
  } asContextForEach {
    test("the default is to prepare in the background") {
      assertIs<RcPreparation.Background>(host.preparation)
    }

    test("scrolling a list of slots never composes an unprepared template") {
      runComposeUiTest {
        val list = LazyListState()
        setContent {
          LazyColumn(Modifier.size(320.dp, 360.dp), state = list) {
            items(60) { item ->
              LiverySlot(key = item, host = host, modifier = Modifier.size(320.dp, 120.dp), slotId = "feed") {
                PlanResult.Ready(plan(item))
              }
            }
          }
        }
        val tag = plan(0).slotTag
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        for (item in 1 until 60 step 2) {
          runOnIdle { runBlocking { list.scrollToItem(item) } }
          waitForIdle()
        }
        val documents = host.resources.documents
        assertTrue(list.firstVisibleItemIndex > 50, "the list scrolled")
        assertEquals(1, documents.prepared, "one template, prepared once for every card")
        assertEquals(0, host.resources.misses, "a slot composed a template before it was prepared")
      }
    }

    test("a template is rewritten for the display it is drawn on") {
      val display = RcDisplay(density = 2f)
      val published = RcDocumentCodec.decode(template.bytes.toByteArray())
      val prepared = host.resources.prepare(template, display)
      assertTrue(prepared.document.operations.size < published.operations.size, "forDisplay left the template as published")
      assertSame(prepared, host.resources.preparedNow(template, display))
      assertNull(host.resources.preparedNow(template, RcDisplay(density = 3f)), "another display is another rewrite")
      Unit
    }

    /**
     * A splash screen's `startup` runs before anything has composed. Where the platform cannot say
     * what display that will be (here, the desktop JVM), the template is prepared as published; the
     * first card still draws on its first frame, from that.
     */
    test("a template prepared before the display was known still draws on the first frame") {
      runComposeUiTest {
        runBlocking {
          host.resources.readyToDraw(template, display = null)
        }
        mainClock.autoAdvance = false
        setContent { LiveryTemplate(plan(1), host, Modifier.size(320.dp, 120.dp)) }
        mainClock.advanceTimeByFrame()
        assertEquals(1, onAllNodesWithTag(plan(1).slotTag).fetchSemanticsNodes().size)
      }
    }

    /**
     * A card that cannot draw yet (its template's first, not prepared) holds the height the template
     * last drew at for its width, so the list does not move when it arrives.
     */
    test("a card that cannot draw yet holds its templates height") {
      runComposeUiTest {
        // Preparation held until the height is checked, so the card certainly cannot draw yet.
        val gate = java.util.concurrent.CountDownLatch(1)
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
        executor.execute { gate.await() }
        val resources = LiveryResources(repository)
        val waiting = LiveryHost(
          repository, ActionRouter(emptyMap(), { false }, { }, clock), { }, clock,
          resources = resources,
          preparation = RcPreparation.Background(resources.documents, executor.asCoroutineDispatcher()),
        )
        try {
          val widthPx = with(density) { 320.dp.roundToPx() }
          waiting.resources.keepHeight(template, widthPx, 240)
          setContent {
            androidx.compose.foundation.layout.Box(Modifier.testTag("holder")) {
              LiveryTemplate(plan(1), waiting, Modifier.width(320.dp))
            }
          }
          waitForIdle()
          val height = onNodeWithTag("holder").fetchSemanticsNode().size.height
          assertEquals(240, height, "the waiting card did not hold its template's height")
          assertNull(waiting.resources.preparedNow(template), "preparation ran despite the gate")
        } finally {
          gate.countDown()
          executor.shutdown()
        }
      }
    }

    /**
     * A catalog can hold bytes this player cannot play (a placeholder, a newer wire format). Warming
     * skips it and its card draws nothing, rather than failing the app.
     */
    test("a template the player cannot play draws no card and does not fail the app") {
      runComposeUiTest {
        val placeholder = template.copy(
          entry = template.entry.copy(sha256 = "placeholder"),
          bytes = "PLACEHOLDER banner-bold".encodeUtf8(),
        )
        runBlocking { host.resources.readyToDraw(placeholder, RcDisplay(density.density, density.fontScale)) }
        assertTrue(host.resources.cannotPlay(placeholder))
        setContent {
          androidx.compose.foundation.layout.Box(Modifier.testTag("holder")) {
            LiveryTemplate(RenderPlan(placeholder, contract, Bindings(emptyMap())), host, Modifier.width(320.dp))
          }
        }
        waitForIdle()
        assertEquals(0, onNodeWithTag("holder").fetchSemanticsNode().size.height)
      }
    }

    /** Not warmed: the card finds out itself, in the background, and still draws nothing. */
    test("a card of a template the player cannot play does not fail the app") {
      runComposeUiTest {
        val placeholder = template.copy(
          entry = template.entry.copy(sha256 = "placeholder-2"),
          bytes = "PLACEHOLDER article-card".encodeUtf8(),
        )
        setContent { LiveryTemplate(RenderPlan(placeholder, contract, Bindings(emptyMap())), host, Modifier.width(320.dp)) }
        waitUntil(timeoutMillis = 10_000) { host.resources.cannotPlay(placeholder) }
        waitForIdle()
      }
    }

    /** In a slot, a template the player cannot play draws the app's fallback, never nothing. */
    test("a slot whose template cannot play draws the apps fallback") {
      runComposeUiTest {
        val placeholder = template.copy(
          entry = template.entry.copy(sha256 = "placeholder-3"),
          bytes = "PLACEHOLDER banner-bold".encodeUtf8(),
        )
        var reason: String? = null
        setContent {
          LiverySlot(key = 1, host = host, modifier = Modifier.width(320.dp), fallback = { r ->
            reason = r
            androidx.compose.foundation.layout.Box(Modifier.size(320.dp, 48.dp).testTag("native"))
          }) { PlanResult.Ready(RenderPlan(placeholder, contract, Bindings(emptyMap()))) }
        }
        waitUntil(timeoutMillis = 10_000) { reason != null }
        assertEquals(1, onAllNodesWithTag("native").fetchSemanticsNodes().size)
        assertTrue(reason!!.contains("cannot be played"), "$reason")
      }
    }

    /**
     * A host that prepares in composition: the slot readies only the fonts, so the card itself finds
     * out the template cannot play, and tells its slot, which draws the app's fallback.
     */
    test("a slot that prepares in composition draws the apps fallback for a template that cannot play") {
      runComposeUiTest {
        val inComposition = LiveryHost(repository, ActionRouter(emptyMap(), { false }, { }, clock), { }, clock, preparation = RcPreparation.InComposition)
        val placeholder = template.copy(
          entry = template.entry.copy(sha256 = "placeholder-4"),
          bytes = "PLACEHOLDER banner-bold".encodeUtf8(),
        )
        var reason: String? = null
        setContent {
          LiverySlot(key = 1, host = inComposition, modifier = Modifier.width(320.dp), fallback = { r ->
            reason = r
            androidx.compose.foundation.layout.Box(Modifier.size(320.dp, 48.dp).testTag("native"))
          }) { PlanResult.Ready(RenderPlan(placeholder, contract, Bindings(emptyMap()))) }
        }
        waitUntil(timeoutMillis = 10_000) { reason != null }
        assertEquals(1, onAllNodesWithTag("native").fetchSemanticsNodes().size)
        assertTrue(reason!!.contains("cannot be played"), "$reason")
      }
    }

    test("a warmed template draws without a player ever waiting") {
      runComposeUiTest {
        // The test's own density: the display the template is drawn on.
        runBlocking { host.resources.readyToDraw(template, RcDisplay(density.density, density.fontScale)) }
        mainClock.autoAdvance = false
        setContent { LiveryTemplate(plan(1), host, Modifier.size(320.dp, 120.dp)) }
        mainClock.advanceTimeByFrame()
        assertEquals(1, onAllNodesWithTag(plan(1).slotTag).fetchSemanticsNodes().size)
        assertEquals(0, host.resources.misses)
      }
    }
  }
}

@OptIn(ExperimentalTestApi::class)
private val samples by lazy { File(requireNotNull(System.getProperty("livery.samples")) { "run through Gradle: gradle/sample-catalogs.gradle.kts" }) }

@OptIn(ExperimentalTestApi::class)
private val clock = Clock { 1_000L }

@OptIn(ExperimentalTestApi::class)
private val contract = Contract("promo/banner", 1)

@OptIn(ExperimentalTestApi::class)
private val template by lazy {
  LoadedTemplate(
      entry = TemplateEntry("banner", 0, "banner-classic", contract.ref, Target(Surfaces.IN_APP, 7)),
      design = null,
      bytes = File(samples, "designs/banner-classic/in-app.rc").readBytes().toByteString(),
      origin = LoadedTemplate.Origin.Bundled,
      contract = contract,
    )
}

@OptIn(ExperimentalTestApi::class)
private fun plan(item: Int) = RenderPlan(template, contract, Bindings(mapOf("headline" to NamedValue.Str("Item $item"))))
