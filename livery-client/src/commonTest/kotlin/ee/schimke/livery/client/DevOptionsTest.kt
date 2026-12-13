package ee.schimke.livery.client

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** `LiveryDevOptions.backgroundDelay`: background work that reads bytes waits; what is in memory does not. */
class DevOptionsTest {
  private val m = Fx.manifest()
  private fun repo() = TemplateRepository(
    StaticSource("https://cdn.example/c"), { _, _ -> FetchResult.Failed(503, "down") }, FakeCrypto, TrustPolicy.AllowUnsigned,
    MemoryBlobStore(), MemoryKeyValueStore(), { 1_000 }, listOf(Fx.inApp),
    TemplateRepository.Bundled(m) { sha -> listOf("default-v7", "retro-v7").map(Fx::blob).firstOrNull { FakeCrypto.sha(it) == sha } },
  )
  private val query = TemplateQuery("live/status-tile@1", Fx.inApp.copy(maxRcApiLevel = 7))
  private val data = JsonObject(mapOf("name" to JsonPrimitive("Hall")))

  @AfterTest fun reset() { LiveryDevOptions.backgroundDelay = Duration.ZERO }

  @Test fun nothingIsDelayedByDefault() = runTest {
    repo().resolve(query)
    assertEquals(0, currentTime)
  }

  @Test fun readingATemplatesBytesWaitsTheDelayButMemoryDoesNot() = runTest {
    LiveryDevOptions.backgroundDelay = 500.milliseconds
    val r = repo()
    val planner = SlotPlanner(r, {}, { 1_000 })
    planner.forAppData(query, data)
    assertEquals(500, currentTime, "the first plan reads the template's bytes once")
    planner.forAppData(query, data)
    assertEquals(500, currentTime, "a second plan has them in memory")
    // Planning from memory never suspends, so it is never delayed.
    assertNotNull(planner.forAppDataNow(query, data))
  }

  @Test fun eachFetchWaitsTheDelay() = runTest {
    LiveryDevOptions.backgroundDelay = 250.milliseconds
    val r = repo()
    r.refresh()
    assertEquals(250, currentTime, "the manifest fetch (which fails here) waited once")
  }
}
