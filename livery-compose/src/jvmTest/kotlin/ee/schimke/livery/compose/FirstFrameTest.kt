@file:OptIn(ExperimentalTestApi::class)

package ee.schimke.livery.compose

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testScope
import de.infix.testBalloon.framework.core.testSuite
import okio.ByteString
import okio.ByteString.Companion.toByteString
import androidx.compose.foundation.layout.Column
import kotlinx.coroutines.delay
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import ee.schimke.livery.client.ActionRouter
import ee.schimke.livery.client.Bindings
import ee.schimke.livery.client.Clock
import ee.schimke.livery.client.FetchResult
import ee.schimke.livery.client.Fetcher
import ee.schimke.livery.client.ImageResolver
import ee.schimke.livery.client.JavaCrypto
import ee.schimke.livery.client.LoadedTemplate
import ee.schimke.livery.client.MemoryBlobStore
import ee.schimke.livery.client.MemoryKeyValueStore
import ee.schimke.livery.client.PlanResult
import ee.schimke.livery.client.RedirectingFetcher
import ee.schimke.livery.client.RenderPlan
import ee.schimke.livery.client.StaticSource
import ee.schimke.livery.client.TemplateRepository
import ee.schimke.livery.client.TrustPolicy
import ee.schimke.livery.client.slotTag
import ee.schimke.composeai.rcplayer.protocol.RcBitmapData
import ee.schimke.livery.protocol.AssetEntry
import ee.schimke.livery.protocol.AssetKind
import ee.schimke.livery.protocol.Contract
import ee.schimke.livery.protocol.FontFace
import ee.schimke.livery.protocol.NamedValue
import ee.schimke.livery.protocol.PlayerCapabilities
import ee.schimke.livery.protocol.Surfaces
import ee.schimke.livery.protocol.Target
import ee.schimke.livery.protocol.TemplateEntry
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * A feed draws many cards of few templates, and none of them may show a user a blank or
 * half-drawn frame that only the first card of a template had a reason for. These play the sample
 * catalog's real banner document, given a font asset so that typefaces have to be loaded.
 */
val FirstFrameTest by testSuite(testConfig = TestConfig.testScope(isEnabled = false)) {
  testFixture {
    object {
      val blobs = MemoryBlobStore()

      val repository = TemplateRepository(
        StaticSource("https://catalog.invalid/"),
        Fetcher { _, _ -> FetchResult.Failed(503, "offline") },
        JavaCrypto,
        TrustPolicy.AllowUnsigned,
        blobs,
        MemoryKeyValueStore(),
        clock,
        listOf(PlayerCapabilities(Surfaces.IN_APP, maxRcApiLevel = 7, profiles = setOf("androidx"))),
      )

      val host = host()

      fun host(
        firstFrameBudgetMillis: Long = DEFAULT_FIRST_FRAME_BUDGET_MILLIS,
        placeholder: @androidx.compose.runtime.Composable (LiveryPlaceholder) -> Unit = {},
      ) = LiveryHost(
        repository = repository,
        actions = ActionRouter(emptyMap(), { false }, { }, clock),
        events = { },
        clock = clock,
        images = ImageResolver(repository, offline, JavaCrypto),
        firstFrameBudgetMillis = firstFrameBudgetMillis,
        placeholder = placeholder,
      )

      init {
        runBlocking {
          blobs.put(FONT, File(samples, "fonts/Placeholder-Bold.ttf").readBytes().toByteString())
          blobs.put(PICTURE, png())
        }
      }
    }
  } asContextForEach {
    test("a templates first card has to load its fonts") {
      assertNull(host.resources.typefacesNow(template()), "nothing is in memory yet, so this test means something")
    }

    test("a second card of a template draws on its first frame") {
      runComposeUiTest {
        var second by mutableStateOf(false)
        val tag = plan("one").slotTag
        setContent {
          Column {
            LiveryTemplate(plan("one"), host, Modifier.size(320.dp, 120.dp))
            if (second) LiveryTemplate(plan("two"), host, Modifier.size(320.dp, 120.dp))
          }
        }
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag(tag).fetchSemanticsNodes().size == 1 }

        mainClock.autoAdvance = false
        second = true
        mainClock.advanceTimeByFrame()
        assertEquals(2, onAllNodesWithTag(tag).fetchSemanticsNodes().size, "the second card waited for fonts the first had loaded")
      }
    }

    test("a slot planned within the budget draws on the screens first frame") {
      runComposeUiTest {
        // Nothing prepared ahead: the slot plans, prepares and loads fonts while its first frame waits.
        mainClock.autoAdvance = false
        setContent {
          LiverySlot(1, host, Modifier.size(320.dp, 120.dp), fallback = { Box(Modifier.testTag(FALLBACK)) }) {
            delay(30)
            PlanResult.Ready(plan("one"))
          }
        }
        mainClock.advanceTimeByFrame()
        assertEquals(1, onAllNodesWithTag(plan("one").slotTag).fetchSemanticsNodes().size, "the first frame did not wait for the card")
        assertEquals(0, onAllNodesWithTag(FALLBACK).fetchSemanticsNodes().size)
      }
    }

    test("a slot that misses the budget draws its fallback first") {
      runComposeUiTest {
        val host = host(firstFrameBudgetMillis = 50)
        mainClock.autoAdvance = false
        setContent {
          LiverySlot(1, host, Modifier.size(320.dp, 120.dp), fallback = { Box(Modifier.testTag(FALLBACK)) }) {
            delay(2_000)
            PlanResult.Ready(plan("one"))
          }
        }
        mainClock.advanceTimeByFrame()
        assertEquals(1, onAllNodesWithTag(FALLBACK).fetchSemanticsNodes().size, "a slow plan held the first frame past its budget")
      }
    }

    test("after the first frame a slot never waits") {
      runComposeUiTest {
        var second by mutableStateOf(false)
        mainClock.autoAdvance = false
        setContent {
          Column {
            LiverySlot(1, host, Modifier.size(320.dp, 120.dp)) { PlanResult.Ready(plan("one")) }
            if (second) {
              LiverySlot(2, host, Modifier.size(320.dp, 120.dp), fallback = { Box(Modifier.testTag(FALLBACK)) }) {
                delay(30)
                PlanResult.Ready(plan("two"))
              }
            }
          }
        }
        repeat(3) { mainClock.advanceTimeByFrame() }
        assertTrue(host.resources.firstFrameDrawn)
        // A card arriving in a scroll: its frame does not wait, it shows its fallback until planned.
        second = true
        mainClock.advanceTimeByFrame()
        assertEquals(1, onAllNodesWithTag(FALLBACK).fetchSemanticsNodes().size, "a card after the first frame held its frame")
      }
    }

    test("a card arriving after the first frame shows the hosts placeholder") {
      runComposeUiTest {
        val host = host(placeholder = { Box(Modifier.size(320.dp, 40.dp).testTag("placeholder:${it.slotId}")) })
        var second by mutableStateOf(false)
        mainClock.autoAdvance = false
        setContent {
          Column {
            LiverySlot(1, host, Modifier.size(320.dp, 120.dp)) { PlanResult.Ready(plan("one")) }
            if (second) {
              LiverySlot(2, host, Modifier.size(320.dp, 120.dp), slotId = "feed") {
                delay(30)
                PlanResult.Ready(plan("two"))
              }
            }
          }
        }
        repeat(3) { mainClock.advanceTimeByFrame() }
        second = true
        mainClock.advanceTimeByFrame()
        assertEquals(1, onAllNodesWithTag("placeholder:feed").fetchSemanticsNodes().size, "no placeholder while the card planned")
      }
    }

    test("new data for a slot keeps its card until the new answer is ready") {
      runComposeUiTest {
        val host = host(placeholder = { Box(Modifier.size(320.dp, 40.dp).testTag("placeholder")) })
        var version by mutableStateOf(1)
        mainClock.autoAdvance = false
        setContent {
          LiverySlot(version, host, Modifier.size(320.dp, 120.dp).testTag("card"), slotId = "feed", identity = "the card") {
            if (version > 1) delay(60)
            PlanResult.Ready(plan("headline $version"))
          }
        }
        framesUntil("the first card") { onAllNodesWithTag("card").fetchSemanticsNodes().size == 1 }
        version = 2
        repeat(3) { mainClock.advanceTimeByFrame() }
        assertEquals(0, onAllNodesWithTag("placeholder").fetchSemanticsNodes().size, "no placeholder while the new answer plans")
        assertEquals(1, onAllNodesWithTag("card").fetchSemanticsNodes().size)
      }
    }

    test("another card is a fresh player and starts from the fallback") {
      runComposeUiTest {
        var starts = 0
        val player = object : LiveryPlayer {
          override val id = "counting"
          override val usesPreparedDocument = false

          @androidx.compose.runtime.Composable
          override fun Play(request: PlayerRequest) {
            androidx.compose.runtime.remember { starts++ }
          }
        }
        val counting = LiveryHost(
          repository, ActionRouter(emptyMap(), { false }, { }, clock), { }, clock, player = player,
          placeholder = { Box(Modifier.size(320.dp, 40.dp).testTag("placeholder")) },
        )
        var card by mutableStateOf("a")
        var version by mutableStateOf(1)
        mainClock.autoAdvance = false
        setContent {
          // The key carries the data; the identity says which card it is.
          LiverySlot(card to version, counting, Modifier.size(320.dp, 120.dp), slotId = "feed", identity = card) {
            if (card != "a" || version > 1) delay(60)
            PlanResult.Ready(plan("$card $version"))
          }
        }
        framesUntil("the first card") { starts == 1 }
        version = 2
        repeat(3) { mainClock.advanceTimeByFrame() }
        assertEquals(1, starts, "new data for the same card keeps its player")
        assertEquals(0, onAllNodesWithTag("placeholder").fetchSemanticsNodes().size, "and its card")
        card = "b"
        repeat(3) { mainClock.advanceTimeByFrame() }
        assertEquals(1, onAllNodesWithTag("placeholder").fetchSemanticsNodes().size, "another card starts from the fallback")
        framesUntil("the other card, with a fresh player") { starts == 2 }
      }
    }

    test("an item slot updates in place and another item starts fresh") {
      runComposeUiTest {
        var starts = 0
        val player = object : LiveryPlayer {
          override val id = "counting"
          override val usesPreparedDocument = false

          @androidx.compose.runtime.Composable
          override fun Play(request: PlayerRequest) {
            androidx.compose.runtime.remember { starts++ }
          }
        }
        val counting = LiveryHost(
          repository, ActionRouter(emptyMap(), { false }, { }, clock), { }, clock, player = player,
          placeholder = { Box(Modifier.size(320.dp, 40.dp).testTag("placeholder")) },
        )
        var item by mutableStateOf("a")
        var version by mutableStateOf(1)
        mainClock.autoAdvance = false
        setContent {
          LiverySlot(item, version, counting, Modifier.size(320.dp, 120.dp), slotId = "feed") {
            if (item != "a" || version > 1) delay(60)
            PlanResult.Ready(plan("$item $version"))
          }
        }
        framesUntil("the first card") { starts == 1 }
        version = 2
        repeat(3) { mainClock.advanceTimeByFrame() }
        assertEquals(1, starts, "new data for the same item keeps its player")
        assertEquals(0, onAllNodesWithTag("placeholder").fetchSemanticsNodes().size, "and its card")
        item = "b"
        repeat(3) { mainClock.advanceTimeByFrame() }
        assertEquals(1, onAllNodesWithTag("placeholder").fetchSemanticsNodes().size, "another item starts from the fallback")
        framesUntil("the other card, with a fresh player") { starts == 2 }
      }
    }

    test("new data planned from memory draws in the frame it arrives in") {
      runComposeUiTest {
        var shown = ""
        val player = object : LiveryPlayer {
          override val id = "capturing"
          override val usesPreparedDocument = false

          @androidx.compose.runtime.Composable
          override fun Play(request: PlayerRequest) {
            shown = (request.values["headline"] as? ee.schimke.composeai.rcplayer.runtime.RcNamedValue.Text)?.value.orEmpty()
          }
        }
        val capturing = LiveryHost(repository, ActionRouter(emptyMap(), { false }, { }, clock), { }, clock, player = player)
        var version by mutableStateOf(1)
        mainClock.autoAdvance = false
        var fromMemory by mutableStateOf(true)
        setContent {
          LiverySlot(
            "card", version, capturing, Modifier.size(320.dp, 120.dp), slotId = "feed",
            planNow = if (fromMemory) ({ PlanResult.Ready(plan("v$version")) }) else null,
          ) {
            delay(60)
            PlanResult.Ready(plan("v$version"))
          }
        }
        framesUntil("the first card") { shown == "v1" }
        version = 2
        mainClock.advanceTimeByFrame()
        assertEquals("v2", shown, "planned from memory: drawn in the frame the data arrived in")
        fromMemory = false
        mainClock.advanceTimeByFrame()
        version = 3
        mainClock.advanceTimeByFrame()
        assertEquals("v2", shown, "without planNow the new answer is a plan away")
        framesUntil("the planned answer") { shown == "v3" }
      }
    }

    test("a fallback is not brought back by the next key") {
      runComposeUiTest {
        val host = host(placeholder = { Box(Modifier.size(320.dp, 40.dp).testTag("placeholder")) })
        var version by mutableStateOf(1)
        mainClock.autoAdvance = false
        setContent {
          LiverySlot(version, host, Modifier.size(320.dp, 120.dp).testTag("card"), slotId = "feed") {
            when (version) {
              1 -> PlanResult.Ready(plan("one"))
              2 -> PlanResult.Fallback("gone")
              else -> { delay(60); PlanResult.Ready(plan("three")) }
            }
          }
        }
        framesUntil("the first card") { onAllNodesWithTag("card").fetchSemanticsNodes().size == 1 }
        version = 2
        repeat(5) { mainClock.advanceTimeByFrame() }
        assertEquals(0, onAllNodesWithTag("card").fetchSemanticsNodes().size, "fell back: no card")
        version = 3
        repeat(3) { mainClock.advanceTimeByFrame() }
        assertEquals(0, onAllNodesWithTag("card").fetchSemanticsNodes().size, "the dismissed card is not drawn again while the new answer plans")
      }
    }

    test("another item gets a fresh player and new data for the same item keeps it") {
      runComposeUiTest {
        var starts = 0
        val player = object : LiveryPlayer {
          override val id = "counting"
          override val usesPreparedDocument = false

          @androidx.compose.runtime.Composable
          override fun Play(request: PlayerRequest) {
            androidx.compose.runtime.remember { starts++ }
          }
        }
        val counting = LiveryHost(repository, ActionRouter(emptyMap(), { false }, { }, clock), { }, clock, player = player)
        fun itemPlan(id: String, title: String) = plan(title).copy(feedItem = ee.schimke.livery.protocol.FeedItem(id, ee.schimke.livery.protocol.TemplateRef(designId = "banner-classic")))
        var current by mutableStateOf(itemPlan("a", "one"))
        mainClock.autoAdvance = false
        setContent { LiveryTemplate(current, counting, Modifier.size(320.dp, 120.dp)) }
        framesUntil("the first card") { starts == 1 }
        current = itemPlan("a", "two")
        repeat(3) { mainClock.advanceTimeByFrame() }
        assertEquals(1, starts, "new data for the same item keeps its player")
        current = itemPlan("b", "three")
        repeat(3) { mainClock.advanceTimeByFrame() }
        assertEquals(2, starts, "another item starts a fresh one")
      }
    }

    test("a splash screen startup means nothing waits") {
      runComposeUiTest {
        // The app holds its splash screen on a startup: the frame behind it need not wait as well.
        runBlocking { host.resources.startup(this) {}.await() }
        mainClock.autoAdvance = false
        setContent {
          LiverySlot(1, host, Modifier.size(320.dp, 120.dp), fallback = { Box(Modifier.testTag(FALLBACK)) }) {
            delay(30)
            PlanResult.Ready(plan("one"))
          }
        }
        mainClock.advanceTimeByFrame()
        assertEquals(1, onAllNodesWithTag(FALLBACK).fetchSemanticsNodes().size, "a frame behind a splash screen waited")
      }
    }

    test("a host with no budget never waits") {
      runComposeUiTest {
        val host = host(firstFrameBudgetMillis = 0)
        mainClock.autoAdvance = false
        setContent {
          LiverySlot(1, host, Modifier.size(320.dp, 120.dp), fallback = { Box(Modifier.testTag(FALLBACK)) }) {
            delay(30)
            PlanResult.Ready(plan("one"))
          }
        }
        mainClock.advanceTimeByFrame()
        assertEquals(1, onAllNodesWithTag(FALLBACK).fetchSemanticsNodes().size, "a host with no budget waited")
      }
    }

    test("a preloaded card draws on its first frame") {
      runComposeUiTest {
        runBlocking { host.resources.preload(plan("one")) }
        // What makes the first frame complete: composition reads all of it without suspending. (The
        // test clock runs an effect that finishes without suspending before its first frame, so the
        // assertion below alone could not tell.)
        assertNotNull(host.resources.typefacesNow(template()), "a preload leaves the typefaces readable during composition")
        mainClock.autoAdvance = false
        setContent { LiveryTemplate(plan("one"), host, Modifier.size(320.dp, 120.dp)) }
        mainClock.advanceTimeByFrame()
        assertEquals(1, onAllNodesWithTag(plan("one").slotTag).fetchSemanticsNodes().size)
      }
    }

    test("another template with the same face needs no load") {
      host.resources.typefaces(template("banner"))
      assertNotNull(host.resources.typefacesNow(template("another-banner")), "the face is in memory under its own hash")
      Unit
    }

    test("a template whose fonts changed does not draw with the old ones") {
      host.resources.typefaces(template())
      val refreshed = template().copy(assets = listOf(AssetEntry(OTHER_FONT, 0, "font/ttf", AssetKind.Font, font = FontFace("Placeholder Sans", 700), license = "OFL-1.1")))
      assertNull(host.resources.typefacesNow(refreshed), "the same document with another face must load that face")
      Unit
    }

    test("every card of a template shares one decoded document") {
      assertSame(host.resources.prepared(template()), host.resources.prepared(template()))
    }

    test("an image one slot loaded is in memory for the next") {
      val bitmap = RcBitmapData(1, 2, 2, 0, RcBitmapData.ENCODING_URL, "asset:$PICTURE".encodeToByteArray())
      val first = host.resources.imageLoader { Bindings.EMPTY }
      assertNull(first.cached(bitmap))
      assertNotNull(first.load(bitmap))
      assertNotNull(host.resources.imageLoader { Bindings.EMPTY }.cached(bitmap), "another slot draws it on its first frame")
      Unit
    }

    test("a picture is kept apart for each size it is declared at") {
      fun declared(size: Int) = RcBitmapData(1, size, size, 0, RcBitmapData.ENCODING_URL, "asset:$PICTURE".encodeToByteArray())
      val loader = host.resources.imageLoader { Bindings.EMPTY }
      loader.load(declared(2))
      assertNull(loader.cached(declared(3)), "a small copy must not be drawn where a larger one is needed")
      Unit
    }

    test("an app image is asked for every time") {
      var version = 0
      val resolver = ImageResolver(repository, offline, JavaCrypto, app = { _, _, _ -> version++; png() })
      val resources = LiveryResources(repository, resolver)
      val bitmap = RcBitmapData(1, 2, 2, 0, RcBitmapData.ENCODING_URL, "app:avatar".encodeToByteArray())
      assertNotNull(resources.imageLoader { Bindings.EMPTY }.load(bitmap))
      assertNull(resources.imageLoader { Bindings.EMPTY }.cached(bitmap), "the app may have changed the picture")
      assertNotNull(resources.imageLoader { Bindings.EMPTY }.load(bitmap))
      assertEquals(2, version)
    }

    test("the same font bytes declared as another face are another font") {
      host.resources.typefaces(template())
      val italic = template().copy(assets = listOf(AssetEntry(FONT, 0, "font/ttf", AssetKind.Font, font = FontFace("Placeholder Sans", 700, italic = true), license = "OFL-1.1")))
      assertNull(host.resources.typefacesNow(italic), "a Font is built for its declared weight and style")
      Unit
    }

    test("a template with more faces than the cache keeps gets them all") {
      runBlocking {
        runBlocking { blobs.put(OTHER_FONT, File(samples, "fonts/Placeholder-Bold.ttf").readBytes().toByteString()) }
        val small = LiveryResources(repository, maxFonts = 1)
        val twoFaces = template().copy(assets = listOf(
          AssetEntry(FONT, 0, "font/ttf", AssetKind.Font, font = FontFace("Placeholder Sans", 700), license = "OFL-1.1"),
          AssetEntry(OTHER_FONT, 0, "font/ttf", AssetKind.Font, font = FontFace("Placeholder Serif", 400), license = "OFL-1.1"),
        ))
        val loader = small.typefaces(twoFaces)
        assertNotNull(loader.typeface("Placeholder Sans", null), "the first face survived the second's load")
        assertNotNull(loader.typeface("Placeholder Serif", null))
        assertTrue("Placeholder Sans" in loader.families && "Placeholder Serif" in loader.families)
        Unit
      }
    }

    test("a slots last answer is only reused at the same revision") {
      val ready = PlanResult.Ready(plan("one"))
      host.resources.keepPlan("feed", "item-1", 3, ready)
      assertSame(ready, host.resources.lastPlan("feed", "item-1", 3))
      assertNull(host.resources.lastPlan("feed", "item-1", 4), "a refreshed catalog may answer differently")
      assertNull(host.resources.lastPlan("sidebar", "item-1", 3), "another slot with an equal key has its own answer")
    }

    test("a prepared slot has its answer and its fonts before it composes") {
      host.resources.prepareSlot("feed", "item-1") { PlanResult.Ready(plan("one")) }
      assertNotNull(host.resources.lastPlan("feed", "item-1", repository.revision.value))
      assertNotNull(host.resources.typefacesNow(template()))
      Unit
    }
  }
}

private const val FALLBACK = "fallback"

private const val FONT = "f0f0f0f0f0f0f0f0f0f0f0f0f0f0f0f0f0f0f0f0f0f0f0f0f0f0f0f0f0f0f0f0"

private const val OTHER_FONT = "b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2b2"

private const val PICTURE = "a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1"

private val samples by lazy { File(requireNotNull(System.getProperty("livery.samples")) { "run through Gradle: gradle/sample-catalogs.gradle.kts" }) }

private val clock = Clock { 1_000L }

private val offline = object : RedirectingFetcher {
    override suspend fun get(url: String, etag: String?) = FetchResult.Failed(503, "offline")
    override suspend fun get(url: String, etag: String?, maxBytes: Long, allowRedirect: (String) -> Boolean) = FetchResult.Failed(503, "offline")
  }

private val contract = Contract("promo/banner", 1)

private fun template(sha256: String = "banner") = LoadedTemplate(
    entry = TemplateEntry(sha256, 0, "banner-classic", contract.ref, Target(Surfaces.IN_APP, 7)),
    design = null,
    bytes = File(samples, "designs/banner-classic/in-app.rc").readBytes().toByteString(),
    origin = LoadedTemplate.Origin.Bundled,
    contract = contract,
    assets = listOf(AssetEntry(FONT, 0, "font/ttf", AssetKind.Font, font = FontFace("Placeholder Sans", 700), license = "OFL-1.1")),
  )

private fun plan(title: String, template: LoadedTemplate = template()) =
    RenderPlan(template, contract, Bindings(mapOf("headline" to NamedValue.Str(title))))

private fun png(): ByteString = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB), "png", it) }.toByteArray().toByteString()

/**
   * Advances the test clock a frame at a time until [done]. Planning before the first frame, and a
   * template's preparation and fonts, run on [kotlinx.coroutines.Dispatchers.Default] in real time,
   * which no number of virtual frames is sure to cover on a busy machine; this waits for them, up
   * to a real-time deadline, instead of counting frames.
   */
  private fun androidx.compose.ui.test.ComposeUiTest.framesUntil(what: String, done: () -> Boolean) {
    val deadline = kotlin.time.TimeSource.Monotonic.markNow() + kotlin.time.Duration.parse("10s")
    while (!done()) {
      assertTrue(deadline.hasNotPassedNow(), "timed out waiting for $what")
      mainClock.advanceTimeByFrame()
      Thread.sleep(2)
    }
  }
