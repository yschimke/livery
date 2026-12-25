package ee.schimke.livery.compose

import de.infix.testBalloon.framework.core.testSuite
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import ee.schimke.composeai.rcplayer.compose.RcDisplay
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
import ee.schimke.livery.protocol.Contract
import ee.schimke.livery.protocol.NamedValue
import ee.schimke.livery.protocol.PlayerCapabilities
import ee.schimke.livery.protocol.Surfaces
import ee.schimke.livery.protocol.Target
import ee.schimke.livery.protocol.TemplateEntry
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import okio.ByteString
import okio.ByteString.Companion.toByteString

/**
 * Documents a catalog should never hold, played anyway: truncated, corrupted and fuzzed bytes of
 * real templates. Each must be refused (the slot draws the app's fallback) or play; none may fail
 * the app, hang preparation, or leave a slot blank.
 */
@OptIn(ExperimentalTestApi::class)
val HostileDocumentTest by testSuite {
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

      /** [LiveryResources.prepareOrNull], as a host warms a catalog, on its own thread with a deadline. */
      fun prepare(t: LoadedTemplate, seconds: Long = 10): Outcome {
        val f = worker.submit<Outcome> {
          try {
            if (runBlocking { host.resources.prepareOrNull(t, RcDisplay(1f, 1f)) } != null) Outcome.Prepared else Outcome.Refused
          } catch (e: Throwable) {
            Outcome.Escaped(e)
          }
        }
        return try {
          f.get(seconds, TimeUnit.SECONDS)
        } catch (_: TimeoutException) {
          f.cancel(true)
          Outcome.Hung
        }
      }
    }
  } asContextForEach {
    test("the untouched document prepares") {
      assertEquals(Outcome.Prepared, prepare(template(original, "original")))
    }

    test("an empty document is refused") {
      assertEquals(Outcome.Refused, prepare(template(ByteString.EMPTY, "empty")))
    }

    test("every truncation is refused or plays and none escapes") {
      val outcomes = (1 until original.size step maxOf(1, original.size / 200)).associateWith { n ->
        prepare(template(original.substring(0, n), "cut-$n"))
      }
      val bad = outcomes.filterValues { it is Outcome.Escaped || it is Outcome.Hung }
      assertTrue(bad.isEmpty(), "truncations that escaped or hung: ${bad.entries.take(5)}")
    }

    /**
     * Random corruption of a real document: byte flips, extreme values written over a field, and
     * runs of 0xFF. Many decode as something; none may escape the client or hang preparation.
     */
    test("fuzzed documents are refused or play and none escape or hang") {
      val random = Random(20261219)
      val outcomes = (0 until 400).map { i ->
        val b = original.toByteArray()
        when (i % 4) {
          0 -> repeat(1 + random.nextInt(4)) { val at = random.nextInt(b.size); b[at] = (b[at].toInt() xor (1 shl random.nextInt(8))).toByte() }
          1 -> { val at = random.nextInt(b.size - 4); for (k in 0 until 4) b[at + k] = if (random.nextBoolean()) 0x7F else 0xFF.toByte() }
          2 -> { val at = random.nextInt(b.size - 16); for (k in 0 until 16) b[at + k] = 0xFF.toByte() }
          else -> { val at = random.nextInt(b.size); b[at] = random.nextInt(256).toByte() }
        }
        i to prepare(template(b.toByteString(), "fuzz-$i"), seconds = 10)
      }
      val escaped = outcomes.filter { it.second is Outcome.Escaped }
      val hung = outcomes.filter { it.second == Outcome.Hung }
      println("fuzz: ${outcomes.groupingBy { it.second::class.simpleName }.eachCount()}")
      escaped.take(5).forEach { (i, o) -> println("fuzz-$i escaped: ${(o as Outcome.Escaped).error}") }
      assertTrue(escaped.isEmpty() && hung.isEmpty(), "escaped: ${escaped.map { it.first }}, hung: ${hung.map { it.first }}")
    }

    /** A slot shows the fallback for a corrupt document, then the card once the catalog is fixed. */
    test("a slot recovers when the catalog is fixed") {
      runComposeUiTest {
        val broken = template(original.substring(0, original.size / 3), "broken")
        val fixed = template(original, "fixed")
        var current by mutableStateOf(broken)
        var reason: String? = null
        setContent {
          LiverySlot(key = current.entry.sha256, host = host, modifier = Modifier.width(320.dp), fallback = { r ->
            reason = r
            Box(Modifier.size(320.dp, 48.dp).testTag("native"))
          }) { PlanResult.Ready(plan(current)) }
        }
        waitUntil(timeoutMillis = 10_000) { reason != null }
        assertEquals(1, onAllNodesWithTag("native").fetchSemanticsNodes().size)
        current = fixed
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("native").fetchSemanticsNodes().isEmpty() }
        assertTrue(!host.resources.cannotPlay(fixed))
      }
    }
  }
}

@OptIn(ExperimentalTestApi::class)
/** What preparing [bytes] did: played, refused, threw past the client (a crash), or hung. */
  private sealed interface Outcome {
    data object Prepared : Outcome
    data object Refused : Outcome
    data class Escaped(val error: Throwable) : Outcome
    data object Hung : Outcome
  }

@OptIn(ExperimentalTestApi::class)
private val samples by lazy { File(requireNotNull(System.getProperty("livery.samples")) { "run through Gradle: gradle/sample-catalogs.gradle.kts" }) }

@OptIn(ExperimentalTestApi::class)
private val clock = Clock { 1_000L }

@OptIn(ExperimentalTestApi::class)
private val contract = Contract("promo/banner", 1)

@OptIn(ExperimentalTestApi::class)
private val original by lazy { File(samples, "designs/banner-classic/in-app.rc").readBytes().toByteString() }

@OptIn(ExperimentalTestApi::class)
private fun template(bytes: ByteString, id: String) = LoadedTemplate(
    entry = TemplateEntry(id, bytes.size.toLong(), "banner-classic", contract.ref, Target(Surfaces.IN_APP, 7)),
    design = null,
    bytes = bytes,
    origin = LoadedTemplate.Origin.Bundled,
    contract = contract,
  )

@OptIn(ExperimentalTestApi::class)
private val plan = { t: LoadedTemplate -> RenderPlan(t, contract, Bindings(mapOf("headline" to NamedValue.Str("Hello")))) }

@OptIn(ExperimentalTestApi::class)
private val worker = Executors.newCachedThreadPool { r -> Thread(null, r, "hostile", 8L * 1024 * 1024).apply { isDaemon = true } }
