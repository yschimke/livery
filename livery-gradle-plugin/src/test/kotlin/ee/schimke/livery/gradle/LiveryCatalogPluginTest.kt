package ee.schimke.livery.gradle

import de.infix.testBalloon.framework.core.testSuite
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome

val LiveryCatalogPluginTest by testSuite {
  test("builds the catalog reproducibly") {
    val dir = project(inspect = false)
    val first = runLiveryCatalogPlugin(dir, "buildLiveryCatalog")
    assertEquals(TaskOutcome.SUCCESS, first.task(":buildLiveryCatalog")?.outcome)
    val out = File(dir, "build/generated/livery/assets/catalogs/sample")
    val manifest = File(out, "manifest.json").readText()
    assertTrue("\"serial\": 0" in manifest, manifest.take(300))
    assertTrue(File(out, "blobs").listFiles()!!.isNotEmpty())
    val bytes = File(out, "manifest.json").readBytes()

    File(dir, "build").deleteRecursively()
    runLiveryCatalogPlugin(dir, "buildLiveryCatalog", "--rerun-tasks")
    assertEquals(bytes.toList(), File(out, "manifest.json").readBytes().toList(), "same sources, same manifest")
    assertEquals(TaskOutcome.UP_TO_DATE, runLiveryCatalogPlugin(dir, "buildLiveryCatalog").task(":buildLiveryCatalog")?.outcome)
  }

  test("a catalog with problems fails the build") {
    // The sample's other .rc files are placeholders: inspecting them fails, as it should.
    val result = runLiveryCatalogPlugin(project(inspect = true), "buildLiveryCatalog", fail = true)
    assertTrue("not a Remote Compose document" in result.output, result.output.takeLast(2000))
  }

  /** One module, two catalogs: each built from its own tree into its own assets, and run by buildLiveryCatalog. */
  test("each named catalog is built on its own") {
    val dir = Files.createTempDirectory("app").toFile()
    val samples = File(requireNotNull(System.getProperty("livery.samples")) { "run through Gradle: gradle/sample-catalogs.gradle.kts" })
    for (name in listOf("north", "south-east")) samples.copyRecursively(File(dir, "catalogs/$name"))
    File(dir, "settings.gradle.kts").writeText("rootProject.name = \"app\"\n")
    File(dir, "build.gradle.kts").writeText(
      """
      plugins { id("ee.schimke.composeai.livery.catalog") }
      livery {
        source.set(layout.projectDirectory.dir("catalogs"))
        inspect.set(false)
        catalogs { register("north"); register("south-east") }
      }
      """.trimIndent()
    )
    val result = runLiveryCatalogPlugin(dir, "buildLiveryCatalog")
    assertEquals(TaskOutcome.SUCCESS, result.task(":buildLiveryCatalogNorth")?.outcome)
    assertEquals(TaskOutcome.SUCCESS, result.task(":buildLiveryCatalogSouthEast")?.outcome)
    assertEquals(TaskOutcome.SKIPPED, result.task(":buildLiveryCatalog")?.outcome, "there is no one tree to build")
    assertTrue(File(dir, "build/generated/livery/catalogs/north/livery/north/manifest.json").isFile)
    assertTrue(File(dir, "build/generated/livery/catalogs/south-east/livery/south-east/manifest.json").isFile)
  }

  test("build livery catalog works without setting default animations") {
    val dir = Files.createTempDirectory("app").toFile().apply {
      File(requireNotNull(System.getProperty("livery.samples"))).copyRecursively(File(this, "livery"))
      File(this, "settings.gradle.kts").writeText("rootProject.name = \"app\"\n")
      File(this, "build.gradle.kts").writeText(
        """
        plugins { id("ee.schimke.composeai.livery.catalog") apply false }
        tasks.register<ee.schimke.livery.gradle.BuildLiveryCatalog>("customBuild") {
          source.set(layout.projectDirectory.dir("livery"))
          assetsPath.set("catalogs/sample")
          inspect.set(false)
          outputDir.set(layout.buildDirectory.dir("out"))
        }
        """.trimIndent()
      )
    }
    val result = runLiveryCatalogPlugin(dir, "customBuild")
    assertEquals(TaskOutcome.SUCCESS, result.task(":customBuild")?.outcome)
  }
}

private fun project(inspect: Boolean): File = Files.createTempDirectory("app").toFile().apply {
  File(requireNotNull(System.getProperty("livery.samples")) { "run through Gradle: gradle/sample-catalogs.gradle.kts" }).copyRecursively(File(this, "livery"))
  File(this, "settings.gradle.kts").writeText("rootProject.name = \"app\"\n")
  File(this, "build.gradle.kts").writeText(
    """
      plugins { id("ee.schimke.composeai.livery.catalog") }
      livery {
        assetsPath.set("catalogs/sample")
        inspect.set($inspect)
      }
      """.trimIndent()
  )
}

private fun runLiveryCatalogPlugin(dir: File, vararg args: String, fail: Boolean = false) =
  GradleRunner.create().withProjectDir(dir).withPluginClasspath().withArguments(*args, "--stacktrace")
    .let { if (fail) it.buildAndFail() else it.build() }
