package ee.schimke.livery.publisher

import de.infix.testBalloon.framework.core.testSuite
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** PROTOCOL.md §8.4 in the publisher: asks ship as they are, need no newer client, and are checked and reviewed. */
val AsksPublishTest by testSuite {
  test("asks ship and require no newer client") {
    val m = CatalogBuilder(now = { 0 }).build(tree("""{ "id": "cards", "placement": "home.feed", "everySeconds": 5 }"""), Layout.Static, serial = 1).manifest
    assertEquals(5, m.asks.single().everySeconds)
    assertEquals(300, m.asks.single().ttlSeconds)
    assertEquals(CatalogBuilder(now = { 0 }).build(sample, Layout.Static, serial = 1).manifest.minClient, m.minClient)
  }

  val refused = listOf(
    "a ttl of nothing" to (""""ttlSeconds": 0""" to "ttlSeconds must be at least 1"),
    "asking every second" to (""""everySeconds": 1""" to "everySeconds must be at least 2"),
    "a cap that allows nothing" to (""""answerFrequency": { "maxImpressions": 0, "perSeconds": 60 }""" to "answerFrequency must allow"),
    "an unknown experiment" to (""""arm": { "experiment": "nope", "arm": "on" }""" to "unknown experiment nope"),
  )
  for ((name, case) in refused) test("$name is refused") {
    val (json, problem) = case
    val problems = assertFailsWith<CatalogProblems> { CatalogBuilder().build(tree("""{ "id": "cards", "placement": "home.feed", $json }"""), Layout.Static) }.problems
    assertTrue(problems.any { "ask cards: $problem" in it }, problems.toString())
  }

  test("a review says what a new ask does") {
    val report = CompatibilityCheck.compare(tree("""{ "id": "cards", "placement": "home.feed", "ttlSeconds": 60, "everySeconds": 5 }"""), sample, "main")
    val ask = report.placements.single { it.id == "cards" }
    assertEquals("added", ask.status)
    assertTrue("an answer holds for 60s, asked again every 5s while a card is on screen" in ask.changes, ask.changes.toString())
  }
}

private val sample by lazy { File(requireNotNull(System.getProperty("livery.samples")) { "run through Gradle: gradle/sample-catalogs.gradle.kts" }).canonicalFile }

private fun tree(ask: String): File = Files.createTempDirectory("asks").toFile().also { src ->
  sample.copyRecursively(src)
  File(src, "asks").mkdirs()
  File(src, "asks/cards.json").writeText(ask)
}
