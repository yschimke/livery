package ee.schimke.livery.compose

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testScope
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.livery.client.Clock
import ee.schimke.livery.client.FetchResult
import ee.schimke.livery.client.Fetcher
import ee.schimke.livery.client.JavaCrypto
import ee.schimke.livery.client.MemoryBlobStore
import ee.schimke.livery.client.MemoryKeyValueStore
import ee.schimke.livery.client.SlotPlanner
import ee.schimke.livery.client.StaticSource
import ee.schimke.livery.client.TemplateQuery
import ee.schimke.livery.client.TemplateRepository
import ee.schimke.livery.client.TrustPolicy
import ee.schimke.livery.protocol.AssetEntry
import ee.schimke.livery.protocol.AssetKind
import ee.schimke.livery.protocol.Contract
import ee.schimke.livery.protocol.FontFace
import ee.schimke.livery.protocol.Design
import ee.schimke.livery.protocol.InstallPolicy
import ee.schimke.livery.protocol.Manifest
import ee.schimke.livery.protocol.PlayerCapabilities
import ee.schimke.livery.protocol.Surfaces
import ee.schimke.livery.protocol.Target
import ee.schimke.livery.protocol.TemplateEntry
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okio.ByteString
import okio.ByteString.Companion.toByteString

/** [LiveryResources.warmCatalog]: every design a catalog's slots would draw, a design for one item included, ready before a screen shows. */
val WarmCatalogTest by testSuite(testConfig = TestConfig.testScope(isEnabled = false)) {
  testFixture {
    object {
      val repository = repositoryOf(manifest)
      val planner = SlotPlanner(repository, {}, Clock { 1_000L })
      val resources = LiveryResources(repository)
    }
  } asContextForEach {
    test("every design a slot would draw is ready an items own included") {
      val ready = resources.warmCatalog(planner, listOf(query))
      assertEquals(setOf("banner-classic", "banner-bold"), ready.map { it.entry.designId }.toSet())
      for (template in ready) assertTrue(resources.isReadyToDraw(template), "${template.entry.designId} draws on its first frame")
    }

    test("designs sharing a document but not its fonts are each readied") {
      // The launch design draws the usual document with fonts of its own: its fonts need loading too.
      val shared = manifest.copy(templates = listOf(entry("banner-classic", classic), entry("banner-bold", classic).copy(assets = listOf(font.sha256))), assets = listOf(font))
      val r = repositoryOf(shared)
      val res = LiveryResources(r)
      val ready = res.warmCatalog(SlotPlanner(r, {}, Clock { 1_000L }), listOf(query))
      assertEquals(setOf("banner-classic", "banner-bold"), ready.map { it.entry.designId }.toSet())
      for (template in ready) assertTrue(res.isReadyToDraw(template), "${template.entry.designId} draws on its first frame")
    }

    test("a splash screen waits for the catalog to be warm") {
      runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
          val tagged = repository.resolve(query.copy(tags = mapOf("item" to "launch")))!!
          assertFalse(resources.isReadyToDraw(tagged))
          val startup = resources.startup(scope, timeoutMillis = 60_000) { warmCatalog(planner, listOf(query)) }
          withTimeout(5_000) { startup.await() }
          assertTrue(resources.isReadyToDraw(tagged), "the item's own design is ready when the splash screen goes")
        } finally {
          scope.cancel()
        }
      }
    }
  }
}

private val samples by lazy { File(requireNotNull(System.getProperty("livery.samples")) { "run through Gradle: gradle/sample-catalogs.gradle.kts" }) }

private fun rc(design: String): ByteString = File(samples, "designs/$design/in-app.rc").readBytes().toByteString()

private val classic by lazy { rc("banner-classic") }

// Another sample document the desktop player decodes: only its bytes matter here.
private val bold by lazy { rc("tile-default") }

private val caps = PlayerCapabilities(Surfaces.IN_APP, maxRcApiLevel = 7, profiles = setOf("androidx"))

private val contract = Contract("promo/banner", 1)

private val target = Target(Surfaces.IN_APP, 7, listOf("androidx"))

private fun entry(design: String, bytes: ByteString) = TemplateEntry(bytes.sha256().hex(), bytes.size.toLong(), design, contract.ref, target)

/** The usual banner, and a bolder one made for one item (`item=launch`). */
private val manifest by lazy {
  Manifest(
    catalog = "warm", serial = 1, generatedAtEpochMs = 0, expiresAtEpochMs = 10_000_000,
    contracts = listOf(contract),
    designs = listOf(
      Design("banner-classic", contract.ref, "Classic", install = InstallPolicy.Always),
      Design("banner-bold", contract.ref, "Launch", variant = "launch", tags = mapOf("item" to "launch"), install = InstallPolicy.Always),
    ),
    templates = listOf(entry("banner-classic", classic), entry("banner-bold", bold)),
  )
}

/** A font the sample catalog ships, for a design whose fonts differ from another's with the same document. */
private val fontBytes by lazy { File(samples, "fonts/Placeholder-Bold.ttf").readBytes().toByteString() }

private val font = AssetEntry(fontBytes.sha256().hex(), fontBytes.size.toLong(), "font/ttf", AssetKind.Font, font = FontFace("Display", 700), license = "OFL-1.1")

private fun repositoryOf(catalog: Manifest) = TemplateRepository(
  StaticSource("https://catalog.invalid/"),
  Fetcher { _, _ -> FetchResult.Failed(503, "offline") },
  JavaCrypto,
  TrustPolicy.AllowUnsigned,
  MemoryBlobStore(),
  MemoryKeyValueStore(),
  Clock { 1_000L },
  listOf(caps),
  TemplateRepository.Bundled(catalog) { sha -> listOf(classic, bold, fontBytes).firstOrNull { it.sha256().hex() == sha } },
)

private val query = TemplateQuery(contract.ref, caps)
