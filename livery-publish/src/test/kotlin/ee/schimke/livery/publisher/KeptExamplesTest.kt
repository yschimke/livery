package ee.schimke.livery.publisher

import de.infix.testBalloon.framework.core.testSuite
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

val KeptExamplesTest by testSuite {
  test("changed preview data must be kept") {
    val tree = copy()
    tree.edit("contracts/status-tile.json") { it.replace("\"level\": 0.8", "\"level\": 0.35") }
    val r = CompatibilityCheck.compare(tree, sample, "main")
    assertFalse(r.ok)
    assertTrue(r.problems.single().startsWith("contract live/status-tile@1: example 'on' changed or was removed, and its old data isn't kept"), r.problems.toString())

    val written = KeptExamples.keep(tree, sample)
    assertEquals(1, written.size)
    assertTrue(written.single().relativeTo(tree).path.matches(Regex("contracts/examples/status-tile/on-[0-9a-f]{8}\\.json")), written.toString())
    assertTrue(CompatibilityCheck.compare(tree, sample, "main").ok, "kept now")
    assertEquals(emptyList(), KeptExamples.keep(tree, sample), "nothing more to keep")

    val kept = KeptExamples.load(tree).getValue("live/status-tile@1")
    val (label, data) = kept.entries.single()
    assertTrue(label.startsWith("on (kept "), label)
    assertEquals("0.8", data["level"].toString())
    // The catalog build ignores the kept examples: they're for checking.
    CatalogBuilder(now = { 0 }).build(tree, Layout.Static, serial = 0)
  }

  test("the same data under a new name needs nothing kept") {
    val tree = copy()
    tree.edit("contracts/status-tile.json") { it.replace("\"on\": {", "\"lit\": {") }
    assertEquals(emptyList(), KeptExamples.missing(tree, sample))
  }

  test("the same data in another key order is the same") {
    val tree = copy()
    tree.edit("contracts/status-tile.json") { it.replace(onBefore, "{ \"level\": 0.8, \"is_on\": true, \"state\": \"On · 80%\", \"name\": \"Kitchen\" }") }
    assertEquals(emptyList(), KeptExamples.missing(tree, sample))
  }

  test("kept data cant be deleted later") {
    val base = copy()
    base.edit("contracts/status-tile.json") { it.replace("\"level\": 0.8", "\"level\": 0.35") }
    KeptExamples.keep(base, sample)
    val tree = Files.createTempDirectory("next").toFile().also { base.copyRecursively(it) }
    File(tree, "contracts/examples").deleteRecursively()
    val r = CompatibilityCheck.compare(tree, base, "main")
    assertTrue(r.problems.single().startsWith("contract live/status-tile@1: example 'on' changed or was removed"), r.problems.toString())
    assertEquals(1, KeptExamples.keep(tree, base).size)
    assertTrue(CompatibilityCheck.compare(tree, base, "main").ok)
  }

  test("a removed contract takes its examples with it") {
    val tree = copy()
    File(tree, "contracts/feed-article.json").delete()
    File(tree, "designs/article-card").deleteRecursively()
    assertEquals(emptyList(), KeptExamples.missing(tree, sample))
  }

  test("a kept example that no longer binds fails") {
    val tree = copy()
    File(tree, "contracts/examples/status-tile").mkdirs()
    File(tree, "contracts/examples/status-tile/old-00000000.json").writeText("""{ "name": "Kitchen", "state": 3 }""")
    val r = CompatibilityCheck.compare(tree, sample, "main")
    assertTrue(r.problems.any { it.startsWith("contract live/status-tile@1: kept example 'old (kept ") && "no longer binds" in it }, r.problems.toString())
  }
}

private val sample by lazy { File(requireNotNull(System.getProperty("livery.samples")) { "run through Gradle: gradle/sample-catalogs.gradle.kts" }).canonicalFile }

private fun copy(): File = Files.createTempDirectory("kept").toFile().also { sample.copyRecursively(it) }

private fun File.edit(path: String, f: (String) -> String) = File(this, path).let { it.writeText(f(it.readText())) }

private val onBefore = "{ \"name\": \"Kitchen\", \"state\": \"On · 80%\", \"is_on\": true, \"level\": 0.8 }"
