package ee.schimke.livery.client

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.aroundEachTest
import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.test.currentTime
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** `LiveryDevOptions.backgroundDelay`: background work that reads bytes waits; what is in memory does not. */
val DevOptionsTest by testSuite(
  testConfig = TestConfig.aroundEachTest { action ->
    try {
      action()
    } finally {
      LiveryDevOptions.backgroundDelay = Duration.ZERO
    }
  },
) {
  test("nothing is delayed by default") {
    repo().resolve(query)
    assertEquals(0, testScope.currentTime)
  }

  test("reading a templates bytes waits the delay but memory does not") {
    LiveryDevOptions.backgroundDelay = 500.milliseconds
    val r = repo()
    val planner = SlotPlanner(r, {}, { 1_000 })
    planner.forAppData(query, data)
    assertEquals(500, testScope.currentTime, "the first plan reads the template's bytes once")
    planner.forAppData(query, data)
    assertEquals(500, testScope.currentTime, "a second plan has them in memory")
    // Planning from memory never suspends, so it is never delayed.
    assertNotNull(planner.forAppDataNow(query, data))
  }

  test("each fetch waits the delay") {
    LiveryDevOptions.backgroundDelay = 250.milliseconds
    val r = repo()
    r.refresh()
    assertEquals(250, testScope.currentTime, "the manifest fetch (which fails here) waited once")
  }
}

private val m = Fx.manifest()

private fun repo() = TemplateRepository(
  StaticSource("https://cdn.example/c"), { _, _ -> FetchResult.Failed(503, "down") }, FakeCrypto, TrustPolicy.AllowUnsigned,
  MemoryBlobStore(), MemoryKeyValueStore(), { 1_000 }, listOf(Fx.inApp),
  TemplateRepository.Bundled(m) { sha -> listOf("default-v7", "retro-v7").map(Fx::blob).firstOrNull { FakeCrypto.sha(it) == sha } },
)

private val query = TemplateQuery("live/status-tile@1", Fx.inApp.copy(maxRcApiLevel = 7))

private val data = JsonObject(mapOf("name" to JsonPrimitive("Hall")))
