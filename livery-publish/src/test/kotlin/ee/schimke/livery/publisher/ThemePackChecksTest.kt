package ee.schimke.livery.publisher

import de.infix.testBalloon.framework.core.testSuite
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** A theme pack recolours designs: it names theme roles, in light or dark, and nothing else. */
val ThemePackChecksTest by testSuite {
  test("refuses dangling font hashes") {
    val source = tree("bad" to """{"id":"bad","title":"Bad","values":{},"assets":["missing"]}""")
    val failure = assertFailsWith<CatalogProblems> { CatalogBuilder().build(source, Layout.Static) }
    kotlin.test.assertTrue("theme pack bad: unknown font asset missing" in failure.problems)
  }

  test("the samples packs pass") {
    CatalogBuilder(now = { 0 }).build(tree(), Layout.Static, serial = 1)
  }

  test("refuses a pack that sets data or an unknown mode") {
    val problems = assertFailsWith<CatalogProblems> {
      CatalogBuilder().build(
        tree(
          "loud" to """{ "id": "loud", "title": "Loud", "mode": "dim", "values": {
            "theme.primary": { "type": "color", "argb": 4291869951 },
            "title": { "type": "string", "value": "Overridden" },
            "theme.": { "type": "color", "argb": 0 } } }""",
          "dusk-copy" to """{ "id": "dusk", "title": "Dusk again", "values": {} }""",
        ),
        Layout.Static,
      )
    }.problems
    assertEquals(
      listOf(
        "duplicate theme pack dusk",
        "theme pack loud: mode 'dim' is not light or dark",
        "theme pack loud: 'title' is not a theme role (theme.<role>)",
        "theme pack loud: 'theme.' is not a theme role (theme.<role>)",
      ),
      problems,
    )
  }
}

private val sample by lazy { File(requireNotNull(System.getProperty("livery.samples")) { "run through Gradle: gradle/sample-catalogs.gradle.kts" }).canonicalFile }

private fun tree(vararg packs: Pair<String, String>): File = Files.createTempDirectory("themes").toFile().also { dir ->
  sample.copyRecursively(dir)
  packs.forEach { (name, json) -> File(dir, "themes/$name.json").writeText(json) }
}
