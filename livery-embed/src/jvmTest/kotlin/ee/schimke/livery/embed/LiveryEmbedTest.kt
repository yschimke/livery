@file:OptIn(ExperimentalTestApi::class)

package ee.schimke.livery.embed

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.livery.client.Clock
import ee.schimke.livery.client.Decider
import ee.schimke.livery.client.DecisionContext
import ee.schimke.livery.client.DecisionRequest
import ee.schimke.livery.client.JavaCrypto
import ee.schimke.livery.client.MemoryBlobStore
import ee.schimke.livery.client.MemoryKeyValueStore
import ee.schimke.livery.client.TemplateRepository
import ee.schimke.livery.protocol.Decision
import ee.schimke.livery.protocol.TemplateRef
import ee.schimke.livery.publisher.CatalogBuilder
import ee.schimke.livery.publisher.Layout
import ee.schimke.livery.publisher.build
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

private val Pretty by lazy { Json { prettyPrint = true; prettyPrintIndent = "  " } }

/** A card as a React Native or Flutter app drives it: JSON in, JSON out, offline from a bundled catalog. */
val LiveryEmbedTest by testSuite {
  testFixture { EmbedFixture() } closeWith { close() } asContextForEach {
    test("the components it can draw are offered with their schemas") {
      val offered = Json.parseToJsonElement(session.components()).jsonArray.map { it.jsonObject }
      val banner = offered.single { it.getValue("name").jsonPrimitive.content == "PromoBanner" }
      assertEquals("promo/banner@1", banner.getValue("contract").jsonPrimitive.content)
      assertTrue("headline" in banner.getValue("schema").jsonObject.getValue("properties").jsonObject)
      val quantity = offered.single { it.getValue("name").jsonPrimitive.content == "ShopQuantity" }
      assertEquals(listOf("quantity"), quantity.getValue("setInputs").jsonArray.map { it.jsonPrimitive.content })

      // What the React Native and Flutter packages' tests take for this answer.
      val expected = File(System.getProperty("livery.components.file"))
      if (System.getProperty("livery.components.update") == "true") expected.writeText(Pretty.encodeToString(JsonArray.serializer(), JsonArray(listOf(quantity))) + "\n")
      assertEquals(Json.parseToJsonElement(expected.readText()), JsonArray(listOf(quantity)), "update with -Plivery.components.update=true")
    }

    test("an agents component draws and says its height") {
      runComposeUiTest {
        card.update(banner("Try Premium free"))
        show()
        waitUntil(timeoutMillis = 10_000) { said("size").isNotEmpty() }
        assertEquals("banner-classic", said("shown").single().text("design"))
        val height = said("size").last().getValue("heightDp").jsonPrimitive.int
        assertTrue(height in 60..400, "a banner's height: $height")
        onNodeWithText("Start trial", useUnmergedTree = true).assertExists()
        capture("banner")
      }
    }

    test("it speaks on the thread it draws on") {
      runComposeUiTest {
        val threads = mutableSetOf<Thread>()
        val heard = LiveryEmbedCard(session) { threads += Thread.currentThread(); messages += Json.parseToJsonElement(it).jsonObject }
        heard.update(banner("Try Premium free"))
        var drawing: Thread? = null
        setContent { drawing = Thread.currentThread(); Box(Modifier.width(360.dp)) { heard.Content() } }
        waitUntil(timeoutMillis = 10_000) { said("size").isNotEmpty() && said("shown").isNotEmpty() }
        assertEquals(setOf(drawing), threads.toSet<Thread?>())
      }
    }

    test("new data moves the values of the document already playing") {
      runComposeUiTest {
        card.update(banner("Try Premium free"))
        show()
        onText("Start trial")
        val before = capture("before")
        card.update(banner("Premium, two months free"))
        waitForIdle()
        waitUntil(timeoutMillis = 5_000) { !before.contentEquals(capture("after")) }
        assertEquals(1, events.count { "\"Impression\"" in it }, "updated, not restarted: $events")
        assertEquals(1, said("shown").size, "and said once")
      }
    }

    test("a tap the agent wired is its action with the templates arguments") {
      runComposeUiTest {
        card.update(banner("Try Premium free"))
        show()
        onText("Start trial")
        onNodeWithText("Start trial", useUnmergedTree = true).performClick()
        waitUntil(timeoutMillis = 5_000) { said("action").isNotEmpty() }
        val action = said("action").single()
        assertEquals("agent", action.text("route"))
        val event = action.getValue("action").jsonObject.getValue("event").jsonObject
        assertEquals("startTrial", event.text("name"))
        assertEquals("/premium", event.getValue("context").jsonObject.text("route"), "the template's own argument")
        assertEquals("premium-30", event.getValue("context").jsonObject.text("offer"), "and the agent's context")
      }
    }

    test("an apps own slot hears every action") {
      runComposeUiTest {
        card.update("""{"contract":"promo/banner@1","props":{"headline":"Hello","cta":"Go"}}""")
        show()
        onText("Go")
        onNodeWithText("Go", useUnmergedTree = true).performClick()
        waitUntil(timeoutMillis = 5_000) { said("action").isNotEmpty() }
        val action = said("action").single()
        assertEquals(listOf("app", "navigate", "cta"), listOf("route", "kind", "action").map { action.text(it) })
      }
    }

    test("an action nobody handles is an error event not a message") {
      runComposeUiTest {
        card.update("""{"component":"PromoBanner","props":{"headline":"Hello","cta":"Go"}}""")
        show()
        onText("Go")
        onNodeWithText("Go", useUnmergedTree = true).performClick()
        waitUntil(timeoutMillis = 5_000) { events.any { "no handler for navigate" in it } }
        assertEquals(emptyList(), said("action"))
      }
    }

    test("two cards of one design both say how tall they are") {
      runComposeUiTest {
        val more = mutableListOf<String>()
        val other = LiveryEmbedCard(session) { more += it }
        card.update(banner("One"))
        other.update(banner("Two"))
        setContent { Column(Modifier.width(360.dp)) { card.Content(); other.Content() } }
        waitUntil(timeoutMillis = 10_000) { said("size").isNotEmpty() && more.any { "\"size\"" in it } }
      }
    }

    test("a card of a design already drawn is complete on its first frame") {
      runComposeUiTest {
        val next = LiveryEmbedCard(session) {}
        var scrolledIn by mutableStateOf(false)
        card.update(banner("One"))
        next.update(banner("Two"))
        setContent { Column(Modifier.width(360.dp)) { card.Content(); if (scrolledIn) Box(Modifier.testTag("next")) { next.Content() } } }
        onText("One")
        // Its design is trusted to draw at once after two frames (the crash guard).
        mainClock.advanceTimeBy(100)
        waitForIdle()
        mainClock.autoAdvance = false
        scrolledIn = true
        mainClock.advanceTimeByFrame()
        // As tall as the card, where a slot still planning is empty.
        val height = onNodeWithTag("next").getBoundsInRoot().height
        assertTrue(height > 60.dp, "its first frame: $height")
      }
    }

    test("a set writes the value back") {
      runComposeUiTest {
        card.update("""{"component":"ShopQuantity","props":{"name":"Oat milk, 1 l","price":"€2.49","quantity":2}}""")
        show()
        onText("+")
        onNodeWithText("+", useUnmergedTree = true).performClick()
        waitUntil(timeoutMillis = 5_000) { said("action").isNotEmpty() }
        val action = said("action").single()
        assertEquals("set", action.text("route"))
        assertEquals("quantity", action.text("input"))
        assertEquals(3, action.getValue("value").jsonPrimitive.int)
      }
    }

    test("data the contract refuses falls back with the reason") {
      runComposeUiTest {
        card.update("""{"component":"PromoBanner","props":{"headline":"${"x".repeat(41)}"}}""")
        show()
        waitUntil(timeoutMillis = 10_000) { said("fallback").isNotEmpty() }
        val fallback = said("fallback").single()
        assertTrue("headline" in fallback.text("reason"), fallback.toString())
        assertEquals(false, fallback.getValue("pending").jsonPrimitive.boolean)
        // And good data brings the card back.
        card.update(banner("Short enough"))
        waitUntil(timeoutMillis = 10_000) { said("shown").isNotEmpty() }
      }
    }

    test("a card whose session closes gives way to the fallback") {
      runComposeUiTest {
        card.update(banner("Still here"))
        show()
        onText("Still here")
        session.close()
        waitUntil(timeoutMillis = 5_000) { said("fallback").isNotEmpty() }
        assertEquals(false, said("fallback").single().getValue("pending").jsonPrimitive.boolean)
        waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithText("Still here", useUnmergedTree = true).assertDoesNotExist() }.isSuccess }
      }
    }

    test("a card can fill the height it is given") {
      runComposeUiTest {
        card.update(banner("Filled").replaceFirst("{", """{"fillHeight":true,"""))
        show(height = 300.dp)
        onText("Start trial")
        assertEquals(emptyList(), said("size"))
      }
    }

    test("the theme follows the color scheme") {
      runComposeUiTest {
        card.update(banner("Same").replaceFirst("{", """{"colorScheme":"light","""))
        show()
        onText("Start trial")
        val light = capture("light")
        card.update(banner("Same").replaceFirst("{", """{"colorScheme":"dark","""))
        waitUntil(timeoutMillis = 5_000) { !light.contentEquals(capture("dark")) }
      }
    }
  }

  test("a query whose own data draws nothing waits for its answer") {
    val (config, platform) = EmbedFixture.catalog()
    val answers = object : Decider {
      override suspend fun decide(placement: String, context: DecisionContext): Decision? = null
      override suspend fun decide(request: DecisionRequest) =
        Decision("chat", "d1", TemplateRef(designId = "banner-classic"), JsonObject(mapOf("headline" to JsonPrimitive("From the server"), "cta" to JsonPrimitive("Go"))))
    }
    val context = """"decisionContext":{"platform":"test","locale":"en","appVersion":1,"bucketingId":"b"}"""
    val session = LiveryEmbedSession.open(config.replaceFirst("{", "{$context,"), EmbedPlatform(platform.crypto, platform.stores, platform.clock, platform.bundled, decider = answers))
    try {
      runComposeUiTest {
        val said = mutableListOf<String>()
        val card = LiveryEmbedCard(session) { said += it }
        card.update("""{"component":"PromoBanner","props":{"template":{"query":{}}}}""")
        setContent { Box(Modifier.width(360.dp)) { card.Content() } }
        waitUntil(timeoutMillis = 10_000) { said.any { "\"shown\"" in it } }
        // A player's text reaches the tree a frame after it draws.
        waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithText("From the server", useUnmergedTree = true).assertExists() }.isSuccess }
        assertTrue(said.none { "\"pending\":false" in it }, "no final fallback on the way: $said")
      }
    } finally {
      session.close()
    }
  }

  test("the same configuration is the same session until everyone closed it") {
    val (config, platform) = EmbedFixture.catalog()
    LiveryEmbedSessions.main = Dispatchers.Default.limitedParallelism(1)
    suspend fun call(method: String, args: String) = suspendCancellableCoroutine { done ->
      LiveryEmbedSessions.call(platform, method, args) { result, error -> done.resume(result to error) }
    }
    val first = call("open", """{"config":$config}""").first!!.toInt()
    assertEquals(first.toString() to null, call("open", """{"config":$config}"""))
    call("close", """{"session":$first}""")
    assertTrue("PromoBanner" in call("components", """{"session":$first}""").first!!)
    assertTrue("PromoBanner" in call("catalogSchema", """{"session":$first,"catalogId":"https://example.com/c"}""").first!!)
    call("close", """{"session":$first}""")
    assertEquals(null to "session $first is closed", call("components", """{"session":$first}"""))
    val again = call("open", """{"config":$config}""").first!!.toInt()
    assertNotEquals(first, again)
    call("close", """{"session":$again}""")
    // What can't open says why, and isn't kept.
    val (none, error) = call("open", """{"config":{"catalog":"https://catalog.invalid/"}}""")
    assertEquals(null, none)
    assertTrue("trusted key" in error!!, error)
  }

  test("an unsigned catalog has to be asked for") {
    val (_, platform) = EmbedFixture.catalog()
    assertFailsWith<IllegalArgumentException> { LiveryEmbedSession.open("""{"catalog":"https://catalog.invalid/"}""", platform) }
  }
}

private class EmbedFixture {
  val session = runBlocking { catalog().let { (config, platform) -> LiveryEmbedSession.open(config, platform) } }
  val messages = mutableListOf<JsonObject>()
  val events = mutableListOf<String>()
  val card = LiveryEmbedCard(session) { messages += Json.parseToJsonElement(it).jsonObject }

  init { session.onEvent = { events += it } }

  fun said(type: String) = messages.filter { it.text("type") == type }

  fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content

  fun banner(headline: String) =
    """{"component":"PromoBanner","decisionId":"a2ui:chat/promo","props":{"headline":"$headline","body":"Offline downloads and no ads for 30 days.","cta":"Start trial","actions":{"cta":{"event":{"name":"startTrial","context":{"offer":"premium-30"}}}}}}"""

  fun ComposeUiTest.show(height: Dp? = null) = setContent {
    Box(Modifier.testTag("view").width(360.dp).then(height?.let { Modifier.height(it) } ?: Modifier)) { card.Content() }
  }

  fun ComposeUiTest.onText(text: String) = waitUntil(timeoutMillis = 10_000) {
    onNodeWithText(text, useUnmergedTree = true).let { runCatching { it.assertExists() }.isSuccess }
  }

  /** The view's pixels; kept under `-Plivery.render.out` to look at. */
  fun ComposeUiTest.capture(name: String): IntArray {
    val image = onNodeWithTag("view").captureToImage().toAwtImage()
    System.getProperty("livery.render.out")?.let { ImageIO.write(image, "png", File(it).apply { mkdirs() }.resolve("$name.png")) }
    return image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
  }

  fun close() = session.close()

  companion object {
    /** The sample catalog and the two-way one's contracts, bundled as an app would ship them. */
    fun catalog(): Pair<String, EmbedPlatform> {
      val samples = File(requireNotNull(System.getProperty("livery.samples")) { "run through Gradle: gradle/sample-catalogs.gradle.kts" })
      val tree = Files.createTempDirectory("livery-embed").toFile()
      samples.copyRecursively(tree, overwrite = true)
      for (dir in listOf("contracts", "designs")) File(samples.parentFile, "two-way/$dir").copyRecursively(File(tree, dir))
      val built = CatalogBuilder(now = { 0 }).build(tree, Layout.Static, serial = 0)
      tree.deleteRecursively()
      val bundled = TemplateRepository.Bundled(built.manifest) { sha -> built.files.entries.firstOrNull { sha in it.key }?.value }
      return """{"catalog":"https://catalog.invalid/","unsigned":true,"bundled":"livery"}""" to
        EmbedPlatform(JavaCrypto, { EmbedPlatform.Stores(MemoryBlobStore(), MemoryKeyValueStore()) }, Clock { 1_000L }, { bundled })
    }
  }
}
