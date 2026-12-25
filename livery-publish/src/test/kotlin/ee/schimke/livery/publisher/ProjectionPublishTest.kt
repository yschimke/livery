package ee.schimke.livery.publisher

import de.infix.testBalloon.framework.core.testSuite
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * PROTOCOL.md §9 in the publisher: a projection reaches the manifest from `projections/`, after its
 * CEL compiles and every example projects into data that binds. It needs no client level: a client
 * that ignores projections draws what it always drew.
 */
val ProjectionPublishTest by testSuite {
  test("the sample projection is published") {
    val m = CatalogBuilder(now = { 0 }).build(sample, Layout.Static, serial = 1).manifest
    val p = m.projections.single()
    assertEquals("blog-entry-banner", p.id)
    assertEquals("fyi.example.blog.entry", p.kind)
    assertTrue(m.minClient < AUDIENCE_LEVEL, "projections need no level")
  }

  test("a broken projection is refused") {
    val tree = Files.createTempDirectory("projection").toFile().also { sample.copyRecursively(it) }
    File(tree, "projections/blog-entry-banner.json").writeText(
      """{ "id": "bad", "kind": "k", "contract": "promo/banner@1",
        |  "inputs": { "headline": "value.title", "cta": "'Read'", "theme.primary": "'#FF000000'", "nope": "1" },
        |  "examples": { "long": { "value": { "title": "A title far longer than the forty characters a banner headline allows" } } } }""".trimMargin(),
    )
    File(tree, "projections/syntax.json").writeText(
      """{ "id": "syntax", "kind": "k", "contract": "promo/banner@1", "inputs": { "headline": "value.title +" } }""",
    )
    File(tree, "projections/no-contract.json").writeText("""{ "id": "orphan", "kind": "k", "contract": "promo/none@1" }""")
    File(tree, "projections/unbound.json").writeText(
      """{ "id": "unbound", "kind": "k", "contract": "promo/banner@1", "inputs": { "headline": "value.title", "cta": "'Read'" },
        |  "examples": { "long": { "value": { "title": "A title far longer than the forty characters a banner headline allows" } } } }""".trimMargin(),
    )
    val e = assertFailsWith<CatalogProblems> { CatalogBuilder(now = { 0 }).build(tree, Layout.Static, serial = 1) }
    val problems = e.problems.filter { it.startsWith("projection") }
    assertEquals(
      listOf(
        "projection bad: inputs.theme.primary: a theme role is the host's to fill",
        "projection bad: inputs.nope: not an input of promo/banner@1",
        "projection orphan: unknown contract promo/none@1",
        "projection syntax: inputs.headline: unexpected end of expression at 13",
        "projection unbound example 'long': headline: 69 chars, at most 40",
      ),
      problems,
    )
  }
}

private val sample by lazy { File(requireNotNull(System.getProperty("livery.samples")) { "run through Gradle: gradle/sample-catalogs.gradle.kts" }).canonicalFile }
