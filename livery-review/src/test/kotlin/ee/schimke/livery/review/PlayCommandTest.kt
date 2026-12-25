package ee.schimke.livery.review

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.livery.publisher.build
import ee.schimke.livery.publisher.load
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertTrue

val PlayCommandTest by testSuite {
  testFixture {
    object {
      val out = Files.createTempDirectory("play").toFile()
    }
  } asContextForEach {
    test("a template plays with an example") {
      val png = File(out, "on.png")
      val code = play(
        "$sample/designs/tile-default/in-app.rc", "--contract", "$sample/contracts/status-tile.json",
        "--example", "on", "--size", "360x120", "--out", png.path,
      )
      assertEquals(0, code)
      assertTrue(png.length() > 0)
    }

    test("data that doesnt bind fails") {
      val data = File(out, "bad.json").apply { writeText("""{ "name": 3 }""") }
      assertEquals(1, play("$sample/designs/tile-default/in-app.rc", "--contract", "$sample/contracts/status-tile.json", "--data", data.path, "--out", File(out, "x.png").path))
    }

    test("a kept example is named by its label") {
      val catalog = Files.createTempDirectory("catalog").toFile().also { sample.copyRecursively(it) }
      File(catalog, "contracts/examples/status-tile").mkdirs()
      File(catalog, "contracts/examples/status-tile/dim-x.json").writeText("""{ "name": "Hall", "state": "Dim", "is_on": true, "level": 0.05 }""")
      val label = ee.schimke.livery.publisher.KeptExamples.load(catalog).getValue("live/status-tile@1").keys.single()
      assertEquals(0, play("$catalog/designs/tile-default/in-app.rc", "--contract", "$catalog/contracts/status-tile.json", "--catalog", catalog.path, "--example", label, "--out", File(out, "k.png").path))
    }

    test("with a catalog it plays and a catalog that doesnt build is an error") {
      // --catalog builds the catalog for its images and fonts; one that does not build is an error (2).
      assertEquals(0, play("$sample/designs/tile-default/in-app.rc", "--contract", "$sample/contracts/status-tile.json", "--catalog", sample.path, "--example", "on", "--out", File(out, "c.png").path))
      val broken = Files.createTempDirectory("broken").toFile().also { File(it, "catalog.json").writeText("{") }
      assertEquals(2, play("$sample/designs/tile-default/in-app.rc", "--contract", "$sample/contracts/status-tile.json", "--catalog", broken.path, "--example", "on", "--out", File(out, "d.png").path))
    }

    test("a source template finds its published entry") {
      // The build rewrites the poll card (its default animations off), so its entry names the published bytes' hash;
      // the source file still finds it, for its fonts and images.
      val built = ee.schimke.livery.publisher.CatalogBuilder(now = { 0 }).build(sample, ee.schimke.livery.publisher.Layout.Static, serial = 0)
      val source = okio.ByteString.of(*File(sample, "designs/poll-card/in-app.rc").readBytes())
      val entry = kotlin.test.assertNotNull(publishedEntry(built, source))
      assertEquals("poll-card", entry.designId)
      kotlin.test.assertNotEquals(source.sha256().hex(), entry.sha256, "the poll card was published as it is in the tree")
    }

    test("a java that wont start is an error not a failure") {
      // Everything the widget player needs is there except a Java that runs: exit 2, not 1.
      val lib = Files.createTempDirectory("android-play").toFile()
      val cache = Files.createTempDirectory("cache").toFile()
      File(cache, "robolectric").mkdirs()
      val sdk = java.util.Properties().apply { object {}.javaClass.getResourceAsStream("/livery-play.properties")!!.use(::load) }.getProperty("robolectric.sdk36")
      File(cache, "robolectric/android-all-instrumented-$sdk.jar").writeText("")
      val code = play(
        "$sample/designs/tile-default/in-app.rc", "--contract", "$sample/contracts/status-tile.json", "--example", "on",
        "--surface", "launcher-widget", "--out", File(out, "w.png").path,
        env = mapOf("LIVERY_ANDROID_PLAY" to lib.path, "LIVERY_CACHE" to cache.path, "LIVERY_JAVA" to "/no/such/java"),
      )
      assertEquals(2, code)
    }

    test("an unknown surface is a usage error") {
      assertEquals(64, play("$sample/designs/tile-default/in-app.rc", "--contract", "$sample/contracts/status-tile.json", "--surface", "toaster"))
    }
  }
}

private val sample by lazy { File(requireNotNull(System.getProperty("livery.samples")) { "run through Gradle: gradle/sample-catalogs.gradle.kts" }).canonicalFile }

private fun play(vararg args: String, env: Map<String, String> = emptyMap()) = PlayCommand().run(args.toList(), env)
