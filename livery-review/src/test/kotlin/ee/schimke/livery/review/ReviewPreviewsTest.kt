package ee.schimke.livery.review

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testScope
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.livery.publisher.compareTrees
import ee.schimke.livery.publisher.CompatibilityCheck
import ee.schimke.livery.render.CatalogPreviews
import ee.schimke.livery.render.check.Finding
import ee.schimke.livery.render.check.PlayedTemplate
import ee.schimke.livery.render.check.Severity
import ee.schimke.livery.render.check.TemplateCheck
import ee.schimke.livery.render.check.TemplateChecks
import ee.schimke.livery.render.check.TextFit
import java.io.File
import java.nio.file.Files
import kotlinx.serialization.json.Json
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

val ReviewPreviewsTest by testSuite(testConfig = TestConfig.testScope(isEnabled = true, timeout = 10.minutes)) {
  test("theme change renders both palettes") {
    val tree = temp("theme").also { sample.copyRecursively(it) }
    val file = File(tree, "themes/dusk.json")
    file.writeText(file.readText().replace("4291869951", "4278190080"))
    val out = temp("swatches")
    val comparison = CompatibilityCheck.compareTrees(tree, sample)
    val markdown = themeSwatches(comparison, out, "images/")
    assertTrue("images/theme-0-0.png" in markdown)
    val image = javax.imageio.ImageIO.read(File(out, "theme-0-0.png"))
    assertTrue((0 until image.height).any { image.getRGB(300, it) != image.getRGB(496, it) })
  }

  test("a changed design is drawn before and after with each example") {
    val tree = temp("tree").also { sample.copyRecursively(it) }
    // tile-default's in-app document is replaced by another build of it (the sample's other
    // templates are placeholders, which aren't drawn).
    object {}.javaClass.getResourceAsStream("/demo-tile.rc")!!.use { File(tree, "designs/tile-default/in-app.rc").writeBytes(it.readBytes()) }
    val out = keep?.resolve("changed") ?: temp("previews")
    val c = CompatibilityCheck.compareTrees(tree, sample, "main")
    val previews = ReviewPreviews(out, imageBase = "https://example.test/").render(c)

    val tile = previews.single()
    assertEquals("tile-default", tile.design)
    assertNull(tile.failure)
    assertEquals(listOf("on", "off", "unavailable"), tile.shots.map { it.example })
    for (shot in tile.shots) {
      val after = shot.after!!.removePrefix("https://example.test/")
      val before = shot.before!!.removePrefix("https://example.test/")
      assertTrue(after.startsWith("tile-default.${shot.example}.") && after.endsWith(".after.png"), after)
      assertEquals(after.removeSuffix(".after.png") + ".before.png", before)
      val (a, b) = listOf(after, before).map { File(out, it).readBytes() }
      assertTrue(a.isNotEmpty() && b.isNotEmpty())
      assertEquals(a.contentEquals(b), shot.unchanged)
    }

    val md = CompatibilityCheck.markdown(c.report, previews)
    assertTrue("**Previews**" in md, md)
    assertTrue(("| before |" in md && "| after |" in md) || "| unchanged |" in md, md)
    assertTrue("<img src=\"https://example.test/tile-default.on." in md, md)
  }

  test("a design that names its examples is drawn with those") {
    // Only the design's list changes: its documents are the sample's, and it is drawn all the same.
    val base = temp("base").also { sample.copyRecursively(it) }
    object {}.javaClass.getResourceAsStream("/demo-tile.rc")!!.use { File(base, "designs/tile-default/in-app.rc").writeBytes(it.readBytes()) }
    val tree = temp("tree").also { base.copyRecursively(it) }
    val design = File(tree, "designs/tile-default/design.json")
    design.writeText(design.readText().trimEnd().removeSuffix("}").trimEnd() + ",\n  \"examples\": [\"off\", \"missing\"]\n}\n")
    val c = CompatibilityCheck.compareTrees(tree, base, "main")
    assertEquals(listOf("off"), ReviewPreviews(temp("previews")).render(c).single().shots.map { it.example })
  }

  test("the long example is always chosen") {
    val examples = linkedMapOf("default" to 0, "a" to 1, "b" to 2, "c" to 3, "long" to 4)
    assertEquals(listOf("default", "a", "b", "c", "long"), ReviewPreviews.chooseExamples(examples, emptyList(), 4).map { it.key })
    assertEquals(listOf("c", "long"), ReviewPreviews.chooseExamples(examples, listOf("c", "nope"), 4).map { it.key })
    assertEquals(listOf("long", "a"), ReviewPreviews.chooseExamples(examples, listOf("long", "a"), 4).map { it.key })
    assertEquals(listOf("default", "a"), ReviewPreviews.chooseExamples(linkedMapOf("default" to 0, "a" to 1), emptyList(), 4).map { it.key })
    // A translation is drawn when a design names it, or, when asked for, after what it translates.
    val translated = linkedMapOf("default" to 0, "long" to 1, "long@ar" to 2, "default@ja" to 3, "default@fr" to 4)
    assertEquals(listOf("default", "long"), ReviewPreviews.chooseExamples(translated, emptyList(), 4).map { it.key })
    assertEquals(listOf("long@ar", "long"), ReviewPreviews.chooseExamples(translated, listOf("long@ar"), 4).map { it.key })
    assertEquals(listOf("default", "default@ja", "default@fr", "long", "long@ar"), ReviewPreviews.chooseExamples(translated, emptyList(), 4, locales = true).map { it.key })
  }

  test("a new catalog is drawn after only") {
    val out = keep?.resolve("added") ?: temp("previews")
    val c = CompatibilityCheck.compareTrees(sample, temp("empty"), "nothing")
    val previews = ReviewPreviews(out).render(c)
    assertEquals(c.report.templates.map { it.design }.distinct().sorted(), previews.map { it.design }.sorted())
    // tile-default, banner-classic and poll-card are real documents; the other designs' are placeholders.
    val real = setOf("tile-default", "banner-classic", "poll-card")
    for (design in real) {
      val p = previews.single { it.design == design }
      assertNull(p.failure)
      assertTrue(p.shots.isNotEmpty() && p.shots.all { it.before == null && it.after != null }, p.toString())
    }
    // The placeholders are said, not drawn.
    assertTrue(previews.filter { it.design !in real }.all { it.failure == "no template is a Remote Compose document" }, previews.toString())
  }

  test("names never collide") {
    val c = CompatibilityCheck.compareTrees(sample, temp("empty"), "nothing")
    val files = ReviewPreviews(temp("previews")).render(c).flatMap { p -> p.shots.mapNotNull { it.after } }
    assertEquals(files.size, files.toSet().size)
  }

  test("a removed size is drawn from the old tree") {
    // Only the old tree has a template covering the size asked for: its before is still drawn.
    val tree = temp("tree").also { sample.copyRecursively(it) }
    val old = temp("old").also { sample.copyRecursively(it) }
    File(old, "designs/tile-default/in-app.json").let { f ->
      f.writeText(f.readText().replace("\"profiles\": [\"androidx\"]", "\"profiles\": [\"androidx\"], \"size\": { \"minWidthDp\": 500 }"))
    }
    File(tree, "designs/tile-default/in-app.json").let { f ->
      f.writeText(f.readText().replace("\"profiles\": [\"androidx\"]", "\"profiles\": [\"androidx\"], \"size\": { \"maxWidthDp\": 499 }"))
    }
    val c = CompatibilityCheck.compareTrees(tree, old, "main")
    val tile = ReviewPreviews(temp("previews"), size = 600 to 200).render(c).single { it.design == "tile-default" }
    assertNull(tile.failure, tile.toString())
    assertTrue(tile.shots.all { it.before != null && it.after == null }, tile.toString())
  }

  test("a template with only a maximum is drawn within it") {
    val tree = temp("tree").also { sample.copyRecursively(it) }
    File(tree, "designs/tile-default/in-app.json").let { f ->
      f.writeText(f.readText().replace("\"profiles\": [\"androidx\"]", "\"profiles\": [\"androidx\"], \"size\": { \"maxWidthDp\": 180, \"maxHeightDp\": 90 }"))
    }
    val c = CompatibilityCheck.compareTrees(tree, sample, "main")
    val tile = ReviewPreviews(temp("previews")).render(c).single { it.design == "tile-default" }
    // Within the maximum: the authored width cut to it, the authored height (already inside it) kept.
    assertTrue(tile.widthDp <= 180 && tile.heightDp <= 90, tile.toString())
    val t = c.after!!.manifest.templates.single { it.designId == "tile-default" && it.target.size.maxWidthDp == 180 }
    assertEquals(CatalogPreviews.drawSize(c.after!!.files.getValue("blobs/${t.sha256}.rc").toByteArray(), t.target), tile.widthDp to tile.heightDp)
  }

  test("a template with only a minimum width is drawn as tall as it was made") {
    // A target that says nothing about height: drawn at the document's own size, not cut at a default.
    val tree = temp("tree").also { sample.copyRecursively(it) }
    File(tree, "designs/tile-default/in-app.json").let { f ->
      f.writeText(f.readText().replace("\"profiles\": [\"androidx\"]", "\"profiles\": [\"androidx\"], \"size\": { \"minWidthDp\": 120 }"))
    }
    val c = CompatibilityCheck.compareTrees(tree, sample, "main")
    val tile = ReviewPreviews(temp("previews")).render(c).single { it.design == "tile-default" }
    val t = c.after!!.manifest.templates.single { it.designId == "tile-default" && it.target.size.minWidthDp == 120 }
    val authored = CatalogPreviews.drawSize(c.after!!.files.getValue("blobs/${t.sha256}.rc").toByteArray(), t.target)
    assertEquals(authored, tile.widthDp to tile.heightDp)
  }

  test("a target no preview can draw is reported not thrown") {
    // A minimum above the largest preview size: that design says why it wasn't drawn, the rest go on.
    val tree = temp("tree").also { sample.copyRecursively(it) }
    File(tree, "designs/tile-default/in-app.json").let { f ->
      f.writeText(f.readText().replace("\"profiles\": [\"androidx\"]", "\"profiles\": [\"androidx\"], \"size\": { \"minHeightDp\": 5000 }"))
    }
    val tile = ReviewPreviews(temp("previews")).render(CompatibilityCheck.compareTrees(tree, sample, "main")).single { it.design == "tile-default" }
    assertEquals("size out of range", tile.failure, tile.toString())
  }

  test("each side binds with its own contract") {
    // The template is unchanged, a contract default isn't: the before is drawn with the old one.
    val tree = temp("tree").also { sample.copyRecursively(it) }
    File(tree, "designs/tile-default/launcher.rc").writeText("changed placeholder")
    File(tree, "contracts/status-tile.json").let { f ->
      f.writeText(f.readText().replace("\"available\": { \"type\": \"bool\", \"default\": true }", "\"available\": { \"type\": \"bool\", \"default\": false }"))
    }
    val c = CompatibilityCheck.compareTrees(tree, sample, "main")
    val tile = ReviewPreviews(temp("previews")).render(c).single { it.design == "tile-default" }
    assertNull(tile.failure, tile.toString())
    assertTrue(tile.shots.all { it.before!!.endsWith(".before.png") }, "drawn on its own, not reused: $tile")
  }

  test("the same template and contract draw once") {
    val tree = temp("tree").also { sample.copyRecursively(it) }
    File(tree, "designs/tile-default/launcher.rc").writeText("changed placeholder")
    val tile = ReviewPreviews(temp("previews")).render(CompatibilityCheck.compareTrees(tree, sample, "main")).single { it.design == "tile-default" }
    assertTrue(tile.shots.all { it.before == it.after && it.unchanged }, tile.toString())
  }

  test("a template that drops a font is drawn on both sides") {
    // The document and contract are the same; the old template also had a bundled font.
    val tree = temp("tree").also { sample.copyRecursively(it) }
    File(tree, "designs/tile-default/launcher.rc").writeText("changed placeholder")
    val old = temp("old").also { sample.copyRecursively(it) }
    File(old, "designs/tile-default/in-app.json").let { f ->
      f.writeText(f.readText().replace("\"emits\": [", "\"fonts\": [\"Placeholder Sans\"], \"emits\": ["))
    }
    val c = CompatibilityCheck.compareTrees(tree, old, "main")
    val tile = ReviewPreviews(temp("previews")).render(c).single { it.design == "tile-default" }
    assertNull(tile.failure, tile.toString())
    assertTrue(tile.shots.all { it.before!!.endsWith(".before.png") }, "not reused: $tile")
  }

  test("a contract change alone is drawn") {
    // No template changed; a default did, so tile-default draws differently.
    val tree = temp("tree").also { sample.copyRecursively(it) }
    File(tree, "contracts/status-tile.json").let { f ->
      f.writeText(f.readText().replace("\"available\": { \"type\": \"bool\", \"default\": true }", "\"available\": { \"type\": \"bool\", \"default\": false }"))
    }
    val c = CompatibilityCheck.compareTrees(tree, sample, "main")
    assertTrue(c.report.templates.all { it.status == "unchanged" }, c.report.templates.toString())
    val tile = ReviewPreviews(temp("previews")).render(c).single { it.design == "tile-default" }
    assertTrue(tile.shots.all { it.before!!.endsWith(".before.png") }, tile.toString())
  }

  test("older apps are drawn once under the newest") {
    val c = CompatibilityCheck.compareTrees(withRicherTile(), sample, "main")
    val out = keep?.resolve("older") ?: temp("previews")
    val tile = ReviewPreviews(out).render(c).single { it.design == "tile-default" }
    assertNull(tile.failure, tile.toString())
    // The newest: every example, before (what those apps got until now) and after.
    assertEquals(listOf("on", "off", "unavailable"), tile.shots.map { it.example })
    assertTrue(tile.shots.all { it.before != null && it.after != null }, tile.toString())
    assertEquals("experimental", tile.needs)
    // The older draws what everyone had until now: the before says so, with no picture of its own.
    val older = tile.older.single()
    assertEquals("without experimental", older.needs)
    assertTrue(older.unchanged && older.asBefore && older.after == null, older.toString())
    val drawn = tile.shots.flatMap { listOf(it.before, it.after) }.toSet()
    assertEquals(drawn, out.list()!!.filter { it.startsWith("tile-default.") }.toSet<String?>())
    val md = CompatibilityCheck.markdown(c.report, listOf(tile))
    assertTrue("| before<br>still in older apps (without experimental) | <img" in md, md)
    assertTrue("| after<br>newest apps (experimental) | <img" in md, md)
    assertTrue("| unchanged" !in md, md)
  }

  test("an older template the change touches is drawn before and after") {
    val base = withRicherTile()
    val tree = withRicherTile { File(it, "in-app-rich.rc").copyTo(File(it, "in-app.rc"), overwrite = true) }
    val tile = ReviewPreviews(temp("previews")).render(CompatibilityCheck.compareTrees(tree, base, "main")).single { it.design == "tile-default" }
    assertTrue(tile.shots.all { it.unchanged }, tile.toString())
    val older = tile.older.single()
    assertTrue(!older.unchanged && older.before != null && older.after != null && older.before != older.after, older.toString())
    // One example wide, under the newest's every one.
    val md = CompatibilityCheck.markdown(CompatibilityCheck.compareTrees(tree, base, "main").report, listOf(tile))
    assertTrue(md.lines().any { it.startsWith("| after<br>older apps (without experimental) | <img") && it.endsWith(" |  |  |") }, md)
  }

  test("an older template changed from the same before has only an after") {
    // Both kinds of app had the sample's template: one before is enough for the two.
    val tree = withRicherTile { File(it, "in-app-rich.rc").copyTo(File(it, "in-app.rc"), overwrite = true) }
    val c = CompatibilityCheck.compareTrees(tree, sample, "main")
    val tile = ReviewPreviews(temp("previews")).render(c).single { it.design == "tile-default" }
    val older = tile.older.single()
    assertTrue(older.asBefore && older.before == null && older.after != null && !older.unchanged, older.toString())
    val md = CompatibilityCheck.markdown(c.report, listOf(tile))
    assertTrue("| after<br>older apps (without experimental) | <img" in md && "still in older apps" !in md, md)
  }

  test("an older app moved to another template is compared with the one it had") {
    // The richer template starts to read an input of a newer minor: an app of the older minor that
    // played it now gets the plain one, which didn't change itself.
    val byLevel = { d: File ->
      File(d, "in-app.json").let { it.writeText(it.readText().replace("\"rcApiLevel\": 7", "\"rcApiLevel\": 6")) }
      File(d, "in-app-rich.json").let { it.writeText(it.readText().replace(", \"experimental\"", "")) }
    }
    val base = withRicherTile(byLevel)
    val tree = withRicherTile { d ->
      byLevel(d)
      File(d.parentFile.parentFile, "contracts/status-tile.json").let { f ->
        f.writeText(f.readText().replace("\"major\": 1,", "\"major\": 1, \"minor\": 1,").replaceFirst("\"available\": {", "\"extra\": { \"type\": \"string\", \"since\": 1 }, \"available\": {"))
      }
      File(d, "in-app-rich.json").let { it.writeText(it.readText().replaceFirst("\"reads\": [", "\"reads\": [\"extra\", ")) }
    }
    val c = CompatibilityCheck.compareTrees(tree, base, "main")
    val tile = ReviewPreviews(temp("previews")).render(c).single { it.design == "tile-default" }
    assertNull(tile.failure, tile.toString())
    val older = tile.older.single()
    assertTrue(!older.unchanged && older.after != null && (older.before != null || older.asBefore), older.toString())
    assertEquals("minor 1, level 7" to "minor 0, level 7", tile.needs to older.needs)
  }

  test("an app moved up to the newest template shows what it had") {
    // The richer template stops asking for a profile, its document the same: the apps without it had the plain one.
    val base = withRicherTile { d -> File(d, "in-app.json").let { it.writeText(it.readText().replace("\"rcApiLevel\": 7", "\"rcApiLevel\": 6")) } }
    val tree = temp("relaxed").also { base.copyRecursively(it) }
    File(tree, "designs/tile-default/in-app-rich.json").let { it.writeText(it.readText().replace(", \"experimental\"", "")) }
    val c = CompatibilityCheck.compareTrees(tree, base, "main")
    val out = temp("previews")
    val tile = ReviewPreviews(out).render(c).single { it.design == "tile-default" }
    assertTrue(tile.shots.all { it.unchanged }, tile.toString())
    val moved = tile.older.single { it.before != null }
    assertEquals("without experimental", moved.needs)
    assertTrue(moved.after == null && File(out, moved.before!!).length() > 0, moved.toString())
    val md = CompatibilityCheck.markdown(c.report, listOf(tile))
    assertTrue("| before, now as the newest<br>older apps (without experimental) | <img" in md, md)
    // And the apps of the lower level keep the plain one.
    assertTrue(tile.older.single { it.before == null }.unchanged, tile.toString())
  }

  test("an app with some of the profiles is an app too") {
    // Three templates, each for a profile of its own and a tighter size than the last. The second
    // comes to need a newer minor: only an older app with the first two profiles moves, to the first.
    fun tree(second: String) = withRicherTile { d ->
      val sidecar = File(d, "in-app.json").readText()
      fun write(name: String, profile: String, from: Int, reads: String = "") = File(d, "$name.json").writeText(
        sidecar.replace("\"profiles\": [\"androidx\"]", "\"profiles\": [\"$profile\"], \"size\": { \"minWidthDp\": $from }").replaceFirst("\"reads\": [", "\"reads\": [$reads"),
      )
      File(d.parentFile.parentFile, "contracts/status-tile.json").let { f ->
        f.writeText(f.readText().replace("\"major\": 1,", "\"major\": 1, \"minor\": 1,").replaceFirst("\"available\": {", "\"extra\": { \"type\": \"string\", \"since\": 1 }, \"available\": {"))
      }
      write("in-app", "a", 1)
      write("in-app-rich", "b", 2, second)
      File(d, "in-app.rc").copyTo(File(d, "in-app-third.rc"))
      write("in-app-third", "c", 3)
    }
    val c = CompatibilityCheck.compareTrees(tree("\"extra\", "), tree(""), "main")
    val tile = ReviewPreviews(temp("previews")).render(c).single { it.design == "tile-default" }
    assertNull(tile.failure, tile.toString())
    val moved = tile.older.single { !it.unchanged }
    assertEquals("minor 0, a, b", moved.needs, tile.toString())
  }

  test("a template no app is given is no older version") {
    // The same target twice over, one with a tighter size: every app that plays the other is given it.
    val tree = withRicherTile { d -> File(d, "in-app-rich.json").let { it.writeText(it.readText().replace(", \"experimental\"", "")) } }
    val tile = ReviewPreviews(temp("previews")).render(CompatibilityCheck.compareTrees(tree, sample, "main")).single { it.design == "tile-default" }
    assertTrue(tile.older.isEmpty() && tile.needs == null, tile.toString())
  }

  test("a design only its contract touched is named not shown") {
    val tree = temp("tree").also { sample.copyRecursively(it) }
    File(tree, "contracts/status-tile.json").let { f ->
      f.writeText(f.readText().replaceFirst("\"available\": {", "\"extra\": { \"type\": \"bool\", \"default\": false }, \"available\": {"))
    }
    val c = CompatibilityCheck.compareTrees(tree, sample, "main")
    val previews = ReviewPreviews(temp("previews")).render(c)
    assertTrue(previews.single { it.design == "tile-default" }.drawsTheSame, previews.toString())
    val md = CompatibilityCheck.markdown(c.report, previews)
    assertTrue("_Drawn and the same as before: " in md && "`tile-default`" in md && "<img" !in md, md)
  }

  test("kept preview data is drawn too") {
    val tree = temp("tree").also { sample.copyRecursively(it) }
    File(tree, "designs/tile-default/launcher.rc").writeText("changed placeholder")
    File(tree, "contracts/examples/status-tile").mkdirs()
    File(tree, "contracts/examples/status-tile/dim-1a2b3c4d.json").writeText("""{ "name": "Hall", "state": "Dim", "is_on": true, "level": 0.05 }""")
    val tile = ReviewPreviews(temp("previews")).render(CompatibilityCheck.compareTrees(tree, sample, "main")).single { it.design == "tile-default" }
    assertEquals(listOf("on", "off", "unavailable"), tile.shots.take(3).map { it.example })
    assertTrue(tile.shots.single { it.example.startsWith("dim (kept ") }.after != null, tile.toString())
    assertNull(tile.failure)
  }

  /** Checks run on what each changed design draws, with each example: here, all of it is new. */
  test("checks report what a changed design draws") {
    val reviewer = ReviewPreviews(temp("previews"), checks = listOf(EveryText))
    reviewer.render(CompatibilityCheck.compareTrees(sample, temp("empty"), "nothing"))
    val poll = reviewer.findings.filter { it.design == "poll-card" && it.example == "open" }.map { it.finding.message }
    assertTrue("\"TypeScript\"" in poll, reviewer.findings.toString())
    assertTrue(reviewer.findings.none { it.before }, "a new catalog had nothing before: ${reviewer.findings}")

    val md = ReviewReport(listOf(EveryText), reviewer.findings).markdown()
    assertTrue(md.contains("**Checks** (`every-text`): ") && md.contains("Report only"), md)
    assertTrue(reviewer.findings.all { it.status == FindingStatus.Unbaselined }, "an empty base is no baseline")
    val matrix = ReviewReport(listOf(EveryText), reviewer.findings).matrix()
    assertTrue(matrix.lines().any { it.startsWith("| warning (no baseline) | `poll-card/") && "every-text: \"TypeScript\"" in it }, matrix)
  }

  /** A design that drew the same before the change is marked, so a reviewer sees what is new. */
  test("a finding the design had before is marked") {
    val tree = temp("tree").also { sample.copyRecursively(it) }
    File(tree, "contracts/status-tile.json").let { f ->
      f.writeText(f.readText().replace("\"available\": { \"type\": \"bool\", \"default\": true }", "\"available\": { \"type\": \"bool\", \"default\": false }"))
    }
    val reviewer = ReviewPreviews(temp("previews"), checks = listOf(EveryText))
    reviewer.render(CompatibilityCheck.compareTrees(tree, sample, "main"))
    val kitchen = reviewer.findings.filter { it.design == "tile-default" && it.finding.message == "\"Kitchen\"" }
    assertTrue(kitchen.isNotEmpty() && kitchen.all { it.before }, reviewer.findings.toString())
    assertTrue("(before too)" in ReviewReport(listOf(EveryText), reviewer.findings).matrix())
  }

  /**
   * A target given a maximum height draws the same picture, but is checked at its drawn height
   * rather than with room to grow: what that finds is new, not there before.
   */
  test("a target change is checked on each side") {
    val tree = temp("tree").also { sample.copyRecursively(it) }
    File(tree, "designs/tile-default/in-app.json").let { f ->
      f.writeText(f.readText().replace("\"profiles\": [\"androidx\"] }", "\"profiles\": [\"androidx\"], \"size\": { \"maxHeightDp\": 1000 } }"))
    }
    val reviewer = ReviewPreviews(temp("previews"), checks = listOf(CheckedHeight))
    reviewer.render(CompatibilityCheck.compareTrees(tree, sample, "main"))
    val tile = reviewer.findings.filter { it.design == "tile-default" }
    assertTrue(tile.isNotEmpty() && tile.none { it.before }, reviewer.findings.toString())
  }

  /** The sample catalog's real designs fit, with every example, given the room a slot gives them. */
  test("the samples text fits") {
    val reviewer = ReviewPreviews(temp("previews"), checks = listOf(TextFit))
    reviewer.render(CompatibilityCheck.compareTrees(sample, temp("empty"), "nothing"))
    assertEquals(emptyList(), reviewer.findings)
  }

  /** A Wear widget that breaks only in some watches' containers is found there, though its own picture is fine. */
  test("a wear widget is checked in every container") {
    val clipped = wearReview(wearWith("rows-clipped"))
    assertEquals(emptyList(), clipped.unchecked)
    val label = clipped.errors().filter { it.example == "default" && it.case.fontScale == 1f }
    assertEquals(setOf("text-fit"), clipped.errors().map { it.finding.check }.toSet())
    assertEquals(listOf("galaxy"), label.map { it.where })
    assertTrue(label.none { it.before }, label.toString())

    val edge = wearReview(wearWith("rows-edge"))
    assertEquals(setOf("curved-edge"), edge.errors().map { it.finding.check }.toSet())
    val md = ReviewReport(TemplateChecks.all, edge.findings, edge.unchecked).markdown()
    assertTrue("| `rows` | default | new error | curved-edge: an image reaches the curved edge at the bottom left (galaxy)" in md, md)
  }

  /** A title cut to "…" is a warning, and one the design had before is marked. */
  test("the sound wear widget only warns") {
    val fixed = wearReview(wear, before = wearWith("rows-clipped"))
    assertEquals(emptyList(), fixed.errors().filter { it.status != FindingStatus.Resolved })
    val titles = fixed.findings.filter { it.example == "long" && it.status != FindingStatus.Resolved }
    assertTrue(titles.all { it.finding.severity == Severity.Warning } && titles.any { it.before }, titles.toString())
  }

  /** The same break on both sides isn't this change's doing. */
  test("an error a container had before is marked") {
    val broken = wearWith("rows-edge")
    val touched = temp("touched").also { broken.copyRecursively(it) }
    File(touched, "contracts/rows.json").let { it.writeText(it.readText().replace("Second", "Next")) }
    val errors = wearReview(touched, before = broken).errors().filter { it.design == "rows" }
    assertTrue(errors.isNotEmpty() && errors.all { it.before }, errors.toString())
  }

  /** A case that can't be drawn is said, not taken for one with nothing wrong. */
  test("a case that cannot be checked is reported") {
    val failing = object : TemplateCheck {
      override val id = "failing"
      override val summary = "fails in one container, for the test"
      override fun check(played: PlayedTemplate): List<Finding> = if (played.widthDp == 168) error("no luck") else emptyList()
    }
    val reviewer = ReviewPreviews(temp("previews"), checks = listOf(failing))
    reviewer.render(CompatibilityCheck.compareTrees(wear, temp("empty"), "nothing"))
    val rows = reviewer.unchecked.filter { it.design == "rows" && it.example == "default" }
    assertEquals(listOf("rectangle", "rectangle at 130% text"), rows.map { it.where })
    val md = ReviewReport(listOf(failing), reviewer.findings, reviewer.unchecked).markdown()
    assertTrue("- `rows` default, after the change (rectangle, rectangle at 130% text): IllegalStateException: no luck" in md, md)
  }

  /** A case only the change breaks is an error of its own; one the base couldn't draw either isn't. */
  test("a case that stops drawing is a new error") {
    fun review(after: File, before: File, fails: (PlayedTemplate) -> Boolean) = ReviewPreviews(temp("previews"), checks = listOf(Throwing(fails)))
      .also { it.render(CompatibilityCheck.compareTrees(after, before, "main")) }.unchecked.filter { it.design == "rows" && it.case.frame == "galaxy" }
    val clipped = { p: PlayedTemplate -> TextFit.check(p).any { it.severity == Severity.Error } }
    val broken = justRows("rows-clipped")
    val sound = justRows()
    val new = review(broken, sound, clipped).filter { it.side == "after" }
    assertTrue(new.isNotEmpty() && new.all { it.status == FindingStatus.New }, new.toString())
    assertTrue(new.all { it.images?.before != null }, "how the base drew it is kept: $new")
    assertTrue(ReviewReport(listOf(TextFit), emptyList(), new, failOnNewErrors = true).newErrors > 0)

    val mended = review(sound, broken, clipped)
    assertTrue(mended.isNotEmpty() && mended.all { it.side == "before" && it.status == FindingStatus.Resolved }, mended.toString())
    val both = review(broken, sound) { true }
    assertTrue(both.isNotEmpty() && both.all { it.status == FindingStatus.Existing }, both.toString())
  }

  /** A template replaced with bytes that are no document draws nothing to compare: that is an error too. */
  test("a template that no longer decodes is a new error") {
    val sound = justRows()
    val broken = temp("undecodable").also { sound.copyRecursively(it) }
    File(broken, "designs/rows/wear-small.rc").writeText("not a document")
    fun failures(after: File, before: File) = wearReview(after, before).unchecked.filter { it.example == "every example" }
    val new = failures(broken, sound).single()
    assertEquals(FindingStatus.New to "after", new.status to new.side)
    assertTrue("wear:small" in new.case.template, new.toString())
    assertEquals(listOf(FindingStatus.Existing), failures(retouched(broken), broken).map { it.status })
    assertEquals(listOf(FindingStatus.Unbaselined), failures(broken, temp("empty")).map { it.status })
  }

  /** A mended template has a base, which couldn't be drawn: what is wrong with it now may not be new. */
  test("what a mended template has is unbaselined") {
    val broken = justRows().also { File(it, "designs/rows/wear-large.rc").writeText("not a document") }
    val mended = wearReview(justRows("rows-edge"), broken)
    assertTrue(mended.errors().isNotEmpty() && mended.errors().all { it.status == FindingStatus.Unbaselined }, mended.errors().toString())
    assertTrue(mended.unchecked.all { it.side == "before" && it.status == FindingStatus.Resolved }, mended.unchecked.toString())
  }

  /** Two templates for one kind of container, told apart only by their size range, keep their own cases and pictures. */
  test("each templates evidence is its own") {
    val tree = justRows("rows-edge")
    val design = File(tree, "designs/rows")
    val sidecar = File(design, "wear-large.json").readText()
    val split = { min: String -> sidecar.replaceFirst(Regex("\"target\"\\s*:\\s*\\{"), "\"target\": { \"size\": { $min },") }
    assertTrue("\"size\"" !in sidecar, sidecar)
    File(design, "wear-large.rc").copyTo(File(design, "wear-large-wide.rc"))
    File(design, "wear-large.json").writeText(split("\"minWidthDp\": 100"))
    File(design, "wear-large-wide.json").writeText(split("\"minWidthDp\": 140"))
    val errors = wearReview(tree, temp("empty")).errors().filter { it.case.frame == "galaxy" && it.example == "default" }
    assertEquals(2, errors.size, errors.toString())
    assertEquals(2, errors.map { it.case.id }.distinct().size)
    assertEquals(2, errors.map { it.images?.after }.distinct().size)
  }

  /** An error the change mends is said as resolved, and fails nothing. */
  test("a mended error is resolved") {
    val fixed = wearReview(justRows(), before = justRows("rows-edge"))
    assertTrue(fixed.errors().isNotEmpty() && fixed.errors().all { it.status == FindingStatus.Resolved }, fixed.errors().toString())
    val report = ReviewReport(TemplateChecks.all, fixed.findings, fixed.unchecked, failOnNewErrors = true)
    assertEquals(0, report.newErrors)
    assertTrue(" resolved" in report.markdown(), report.markdown())
    assertTrue("| error (resolved) |" in report.matrix(), report.matrix())
    assertTrue("| error (resolved) |" !in report.markdown(), "the comment only counts them")
    // The one title, cut in every row, container and template: one issue.
    assertEquals(1, report.markdown().lines().count { it.startsWith("| `rows` |") }, report.markdown())
  }

  /** Only an error the base didn't have fails, only when asked to, and its evidence is there either way. */
  test("only new errors fail the review") {
    val broken = justRows("rows-edge")
    val wear = justRows()
    val gate = arrayOf("--check", "all", "--fail-on", "new-errors")
    assertEquals(0, command(broken, wear, "--check", "all").first, "report only unless asked")
    val (code, out) = command(broken, wear, *gate)
    assertEquals(2, code)
    val found = out.findings()
    val new = found.findings.filter { it.status == FindingStatus.New && it.severity == Severity.Error }
    assertEquals(found.newErrors, new.size)
    new.forEach { f ->
      assertTrue(f.bounds != null && f.case.frame == "galaxy" && f.case.widthDp > 0, f.toString())
      val images = requireNotNull(f.images) { "no pictures of $f" }
      listOf(images.before, images.after, images.marked).forEach { assertTrue(File(out, requireNotNull(it) { "$images" }).length() > 0) }
    }
    keep?.let { out.copyRecursively(File(it, "review-findings"), overwrite = true) }

    // The same error on both sides, an ellipsis, no base, and the mend.
    assertEquals(0, command(retouched(broken), broken, *gate).first, "an error the base has")
    val (ellipsis, warned) = command(retouched(wear), wear, *gate)
    assertEquals(0, ellipsis, "an ellipsis")
    assertTrue(warned.findings().findings.any { it.severity == Severity.Warning })
    val (alone, unbased) = command(broken, temp("empty"), *gate)
    assertEquals(0, alone, "no base to call it new against")
    assertTrue(unbased.findings().findings.any { it.severity == Severity.Error && it.status == FindingStatus.Unbaselined })
    assertEquals(0, command(wear, broken, *gate).first, "a mended error")
    assertEquals(64, command(broken, wear, "--fail-on", "new-errors").first, "a policy with no checks to apply it to")
    assertEquals(64, command(broken, wear, "--check", "all", "--fail-on").first, "a policy left out")
  }

  test("no checks no findings") {
    val reviewer = ReviewPreviews(temp("previews"))
    reviewer.render(CompatibilityCheck.compareTrees(sample, temp("empty"), "nothing"))
    assertEquals(emptyList(), reviewer.findings)
    assertEquals("\n**Checks** (`text-fit`): nothing found in the changed designs.\n", ReviewReport(listOf(TextFit), emptyList()).markdown())
  }

  test("an unchanged tree draws nothing") {
    val copy = temp("copy").also { sample.copyRecursively(it) }
    assertEquals(emptyList(), ReviewPreviews(temp("previews")).render(CompatibilityCheck.compareTrees(sample, copy)))
  }

  test("a new seasonal variant diffs against its base and shows availability") {
    val tree = temp("tree").also { sample.copyRecursively(it) }
    val winterDir = File(tree, "designs/tile-winter").apply { mkdirs() }
    object {}.javaClass.getResourceAsStream("/demo-tile.rc")!!.use { File(winterDir, "in-app.rc").writeBytes(it.readBytes()) }
    File(tree, "designs/tile-default/in-app.json").copyTo(File(winterDir, "in-app.json"))
    File(winterDir, "design.json").writeText(
      """
      {
        "id": "tile-winter",
        "contract": "live/status-tile@1",
        "title": "Status tile (Winter)",
        "variant": "winter",
        "forkedFrom": "tile-default",
        "install": "Always",
        "automatic": false
      }
      """.trimIndent(),
    )
    File(tree, "seasons").mkdirs()
    File(tree, "seasons/winter.json").writeText(
      """
      {
        "id": "winter_2026",
        "start": "2026-12-01",
        "end": "2027-01-07",
        "variants": { "live/status-tile@1": "winter" }
      }
      """.trimIndent(),
    )
    val out = temp("previews")
    val c = CompatibilityCheck.compareTrees(tree, sample, "main", nowEpochMs = ee.schimke.livery.publisher.Seasons.instant("2026-12-20"))
    val previews = ReviewPreviews(out, imageBase = "https://example.test/").render(c)
    val winter = previews.single { it.design == "tile-winter" }
    assertEquals("tile-default", winter.baseDesign)
    assertEquals("partial", winter.availability?.state)
    assertTrue(winter.shots.isNotEmpty() && winter.shots.all { it.before != null && it.after != null }, winter.toString())

    val md = CompatibilityCheck.markdown(c.report, previews)
    assertTrue("variant of `tile-default`" in md, md)
    assertTrue("| base (`tile-default`) |" in md || "| unchanged |" in md, md)
    assertTrue("partial (season winter_2026: 2026-12-01..2027-01-07)" in md, md)
  }

  test("animate mode always captures looping gif for primary example") {
    val tree = temp("tree").also { sample.copyRecursively(it) }
    object {}.javaClass.getResourceAsStream("/demo-tile.rc")!!.use { File(tree, "designs/tile-default/in-app.rc").writeBytes(it.readBytes()) }
    val out = temp("previews")
    val c = CompatibilityCheck.compareTrees(tree, sample, "main")
    val previews = ReviewPreviews(
      out = out,
      imageBase = "https://example.test/",
      animate = ReviewPreviews.AnimateMode.Always,
      animateDurationMs = 400L,
      animateFps = 5,
    ).render(c)
    val tile = previews.single()
    assertTrue(tile.animated != null && tile.animated!!.endsWith(".animated.gif"), tile.toString())
    val gifFile = File(out, tile.animated!!.removePrefix("https://example.test/"))
    val header = gifFile.readBytes().copyOfRange(0, 6).decodeToString()
    assertEquals("GIF89a", header)
    val md = CompatibilityCheck.markdown(c.report, previews)
    assertTrue("**Animated** (`on`): <img src=\"https://example.test/tile-default.on." in md, md)
  }
}

/** A check of the test's own: every text it is given, as a warning. */
private object EveryText : TemplateCheck {
  override val id = "every-text"
  override val summary = "every text, for the test"
  override fun check(played: PlayedTemplate) = played.texts.map { Finding(id, Severity.Warning, "\"${it.text!!.text}\"", it) }
}

/** The height a design is checked at, for the test. */
private object CheckedHeight : TemplateCheck {
  override val id = "checked-height"
  override val summary = "the height checked at, for the test"
  override fun check(played: PlayedTemplate) = listOf(Finding(id, Severity.Warning, "${played.heightDp} dp", null))
}

/** A check that throws on what [fails] picks, as a document a player can't draw would. */
private class Throwing(val fails: (PlayedTemplate) -> Boolean) : TemplateCheck {
  override val id = "throwing"
  override val summary = "fails, for the test"
  override fun check(played: PlayedTemplate): List<Finding> = if (fails(played)) error("no luck") else emptyList()
}

private val sample by lazy { File(requireNotNull(System.getProperty("livery.samples")) { "run through Gradle: gradle/sample-catalogs.gradle.kts" }).canonicalFile }

private fun temp(name: String) = Files.createTempDirectory(name).toFile()

private val keep by lazy { System.getProperty("livery.render.out")?.let(::File) }

/** The samples, tile-default with a second in-app template that only apps with the experimental profile are given. */
private fun withRicherTile(edit: (File) -> Unit = {}): File = temp("richer").also { tree ->
  sample.copyRecursively(tree)
  val design = File(tree, "designs/tile-default")
  object {}.javaClass.getResourceAsStream("/demo-tile.rc")!!.use { File(design, "in-app-rich.rc").writeBytes(it.readBytes()) }
  File(design, "in-app-rich.json").writeText(
    File(design, "in-app.json").readText().replace("\"profiles\": [\"androidx\"]", "\"profiles\": [\"androidx\", \"experimental\"], \"size\": { \"minWidthDp\": 1 }"),
  )
  edit(design)
}

private val wear = File(sample.parentFile, "wear")

/** The wear samples with `rows`' Large template replaced by [design]'s: a change that breaks it. */
private fun wearWith(design: String): File = temp("wear").also { tree ->
  wear.copyRecursively(tree)
  File(wear, "designs/$design/wear-large.rc").copyTo(File(tree, "designs/rows/wear-large.rc"), overwrite = true)
}

/** The wear samples cut to the `rows` design, its Large template [design]'s: one design to draw, for a test that draws it often. */
private fun justRows(design: String = "rows"): File = wearWith(design).also { tree ->
  File(tree, "designs").listFiles()!!.filter { it.name != "rows" }.forEach { it.deleteRecursively() }
}

/** [tree] with its design naming one example: a change that draws the same, and breaks nothing. */
private fun retouched(tree: File): File = temp("retouched").also { copy ->
  tree.copyRecursively(copy)
  File(copy, "designs/rows/design.json").let { f -> f.writeText(f.readText().replaceFirst("{", "{ \"examples\": [\"default\"],")) }
}

private fun wearReview(after: File, before: File = wear) = ReviewPreviews(temp("previews"), checks = TemplateChecks.all)
  .also { it.render(CompatibilityCheck.compareTrees(after, before, "main")) }

private fun ReviewPreviews.errors() = findings.filter { it.finding.severity == Severity.Error }

/** `livery review` on the wear samples: its exit code and what it leaves beside its pictures. */
private fun command(after: File, before: File, vararg more: String): Pair<Int, File> {
  val out = temp("previews")
  val said = System.out
  try {
    System.setOut(java.io.PrintStream(java.io.ByteArrayOutputStream()))
    return ReviewCommand().run(listOf(after.path, "--against", before.path, "--previews", out.path, *more), emptyMap()) to out
  } finally {
    System.setOut(said)
  }
}

private fun File.findings() = Json.decodeFromString(ReviewFindings.serializer(), resolve(ReviewReport.FINDINGS).readText())
