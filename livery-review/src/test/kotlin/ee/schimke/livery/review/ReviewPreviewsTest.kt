package ee.schimke.livery.review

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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReviewPreviewsTest {
  private val sample = File(requireNotNull(System.getProperty("livery.samples")) { "run through Gradle: gradle/sample-catalogs.gradle.kts" }).canonicalFile
  private fun temp(name: String) = Files.createTempDirectory(name).toFile()
  private val keep = System.getProperty("livery.render.out")?.let(::File)

  @Test fun themeChangeRendersBothPalettes() {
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

  @Test fun aChangedDesignIsDrawnBeforeAndAfterWithEachExample() {
    val tree = temp("tree").also { sample.copyRecursively(it) }
    // tile-default's in-app document is replaced by another build of it (the sample's other
    // templates are placeholders, which aren't drawn).
    javaClass.getResourceAsStream("/demo-tile.rc")!!.use { File(tree, "designs/tile-default/in-app.rc").writeBytes(it.readBytes()) }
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

  @Test fun aDesignThatNamesItsExamplesIsDrawnWithThose() {
    // Only the design's list changes: its documents are the sample's, and it is drawn all the same.
    val base = temp("base").also { sample.copyRecursively(it) }
    javaClass.getResourceAsStream("/demo-tile.rc")!!.use { File(base, "designs/tile-default/in-app.rc").writeBytes(it.readBytes()) }
    val tree = temp("tree").also { base.copyRecursively(it) }
    val design = File(tree, "designs/tile-default/design.json")
    design.writeText(design.readText().trimEnd().removeSuffix("}").trimEnd() + ",\n  \"examples\": [\"off\", \"missing\"]\n}\n")
    val c = CompatibilityCheck.compareTrees(tree, base, "main")
    assertEquals(listOf("off"), ReviewPreviews(temp("previews")).render(c).single().shots.map { it.example })
  }

  @Test fun theLongExampleIsAlwaysChosen() {
    val examples = linkedMapOf("default" to 0, "a" to 1, "b" to 2, "c" to 3, "long" to 4)
    assertEquals(listOf("default", "a", "b", "c", "long"), ReviewPreviews.chooseExamples(examples, emptyList(), 4).map { it.key })
    assertEquals(listOf("c", "long"), ReviewPreviews.chooseExamples(examples, listOf("c", "nope"), 4).map { it.key })
    assertEquals(listOf("long", "a"), ReviewPreviews.chooseExamples(examples, listOf("long", "a"), 4).map { it.key })
    assertEquals(listOf("default", "a"), ReviewPreviews.chooseExamples(linkedMapOf("default" to 0, "a" to 1), emptyList(), 4).map { it.key })
  }

  @Test fun aNewCatalogIsDrawnAfterOnly() {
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

  @Test fun namesNeverCollide() {
    val c = CompatibilityCheck.compareTrees(sample, temp("empty"), "nothing")
    val files = ReviewPreviews(temp("previews")).render(c).flatMap { p -> p.shots.mapNotNull { it.after } }
    assertEquals(files.size, files.toSet().size)
  }

  @Test fun aRemovedSizeIsDrawnFromTheOldTree() {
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

  @Test fun aTemplateWithOnlyAMaximumIsDrawnWithinIt() {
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

  @Test fun aTemplateWithOnlyAMinimumWidthIsDrawnAsTallAsItWasMade() {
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

  @Test fun aTargetNoPreviewCanDrawIsReportedNotThrown() {
    // A minimum above the largest preview size: that design says why it wasn't drawn, the rest go on.
    val tree = temp("tree").also { sample.copyRecursively(it) }
    File(tree, "designs/tile-default/in-app.json").let { f ->
      f.writeText(f.readText().replace("\"profiles\": [\"androidx\"]", "\"profiles\": [\"androidx\"], \"size\": { \"minHeightDp\": 5000 }"))
    }
    val tile = ReviewPreviews(temp("previews")).render(CompatibilityCheck.compareTrees(tree, sample, "main")).single { it.design == "tile-default" }
    assertEquals("size out of range", tile.failure, tile.toString())
  }

  @Test fun eachSideBindsWithItsOwnContract() {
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

  @Test fun theSameTemplateAndContractDrawOnce() {
    val tree = temp("tree").also { sample.copyRecursively(it) }
    File(tree, "designs/tile-default/launcher.rc").writeText("changed placeholder")
    val tile = ReviewPreviews(temp("previews")).render(CompatibilityCheck.compareTrees(tree, sample, "main")).single { it.design == "tile-default" }
    assertTrue(tile.shots.all { it.before == it.after && it.unchanged }, tile.toString())
  }

  @Test fun aTemplateThatDropsAFontIsDrawnOnBothSides() {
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

  @Test fun aContractChangeAloneIsDrawn() {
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

  @Test fun keptPreviewDataIsDrawnToo() {
    val tree = temp("tree").also { sample.copyRecursively(it) }
    File(tree, "designs/tile-default/launcher.rc").writeText("changed placeholder")
    File(tree, "contracts/examples/status-tile").mkdirs()
    File(tree, "contracts/examples/status-tile/dim-1a2b3c4d.json").writeText("""{ "name": "Hall", "state": "Dim", "is_on": true, "level": 0.05 }""")
    val tile = ReviewPreviews(temp("previews")).render(CompatibilityCheck.compareTrees(tree, sample, "main")).single { it.design == "tile-default" }
    assertEquals(listOf("on", "off", "unavailable"), tile.shots.take(3).map { it.example })
    assertTrue(tile.shots.single { it.example.startsWith("dim (kept ") }.after != null, tile.toString())
    assertNull(tile.failure)
  }

  /** A check of the test's own: every text it is given, as a warning. */
  private object EveryText : TemplateCheck {
    override val id = "every-text"
    override val summary = "every text, for the test"
    override fun check(played: PlayedTemplate) = played.texts.map { Finding(id, Severity.Warning, "\"${it.text!!.text}\"", it) }
  }

  /** Checks run on what each changed design draws, with each example: here, all of it is new. */
  @Test fun checksReportWhatAChangedDesignDraws() {
    val reviewer = ReviewPreviews(temp("previews"), checks = listOf(EveryText))
    reviewer.render(CompatibilityCheck.compareTrees(sample, temp("empty"), "nothing"))
    val poll = reviewer.findings.filter { it.design == "poll-card" && it.example == "open" }.map { it.finding.message }
    assertTrue("\"TypeScript\"" in poll, reviewer.findings.toString())
    assertTrue(reviewer.findings.none { it.before }, "a new catalog had nothing before: ${reviewer.findings}")

    val md = ReviewFinding.markdown(listOf(EveryText), reviewer.findings)
    assertTrue(md.contains("**Checks** (`every-text`): ") && md.contains("Report only"), md)
    assertTrue(md.contains("| `poll-card` | open | warning | every-text: \"TypeScript\" |"), md)
  }

  /** A design that drew the same before the change is marked, so a reviewer sees what is new. */
  @Test fun aFindingTheDesignHadBeforeIsMarked() {
    val tree = temp("tree").also { sample.copyRecursively(it) }
    File(tree, "contracts/status-tile.json").let { f ->
      f.writeText(f.readText().replace("\"available\": { \"type\": \"bool\", \"default\": true }", "\"available\": { \"type\": \"bool\", \"default\": false }"))
    }
    val reviewer = ReviewPreviews(temp("previews"), checks = listOf(EveryText))
    reviewer.render(CompatibilityCheck.compareTrees(tree, sample, "main"))
    val kitchen = reviewer.findings.filter { it.design == "tile-default" && it.finding.message == "\"Kitchen\"" }
    assertTrue(kitchen.isNotEmpty() && kitchen.all { it.before }, reviewer.findings.toString())
    assertTrue("(before too)" in ReviewFinding.markdown(listOf(EveryText), reviewer.findings))
  }

  /** The height a design is checked at, for the test. */
  private object CheckedHeight : TemplateCheck {
    override val id = "checked-height"
    override val summary = "the height checked at, for the test"
    override fun check(played: PlayedTemplate) = listOf(Finding(id, Severity.Warning, "${played.heightDp} dp", null))
  }

  /**
   * A target given a maximum height draws the same picture, but is checked at its drawn height
   * rather than with room to grow: what that finds is new, not there before.
   */
  @Test fun aTargetChangeIsCheckedOnEachSide() {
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
  @Test fun theSamplesTextFits() {
    val reviewer = ReviewPreviews(temp("previews"), checks = listOf(TextFit))
    reviewer.render(CompatibilityCheck.compareTrees(sample, temp("empty"), "nothing"))
    assertEquals(emptyList(), reviewer.findings)
  }

  private val wear = File(sample.parentFile, "wear")

  /** The wear samples with `rows`' Large template replaced by [design]'s: a change that breaks it. */
  private fun wearWith(design: String): File = temp("wear").also { tree ->
    wear.copyRecursively(tree)
    File(wear, "designs/$design/wear-large.rc").copyTo(File(tree, "designs/rows/wear-large.rc"), overwrite = true)
  }

  private fun wearReview(after: File, before: File = wear) = ReviewPreviews(temp("previews"), checks = TemplateChecks.all)
    .also { it.render(CompatibilityCheck.compareTrees(after, before, "main")) }

  private fun ReviewPreviews.errors() = findings.filter { it.finding.severity == Severity.Error }

  /** A Wear widget that breaks only in some watches' containers is found there, though its own picture is fine. */
  @Test fun aWearWidgetIsCheckedInEveryContainer() {
    val clipped = wearReview(wearWith("rows-clipped"))
    assertEquals(emptyList(), clipped.unchecked)
    val label = clipped.errors().filter { it.example == "default" && it.case?.fontScale == 1f }
    assertEquals(setOf("text-fit"), clipped.errors().map { it.finding.check }.toSet())
    assertEquals(listOf("galaxy"), label.map { it.where })
    assertTrue(label.none { it.before }, label.toString())

    val edge = wearReview(wearWith("rows-edge"))
    assertEquals(setOf("curved-edge"), edge.errors().map { it.finding.check }.toSet())
    val md = ReviewFinding.markdown(TemplateChecks.all, edge.findings, edge.unchecked)
    assertTrue("| `rows` | default | error | curved-edge: an image reaches the curved edge at the bottom left (galaxy) |" in md, md)
  }

  /** A title cut to "…" is a warning, and one the design had before is marked. */
  @Test fun theSoundWearWidgetOnlyWarns() {
    val fixed = wearReview(wear, before = wearWith("rows-clipped"))
    assertEquals(emptyList(), fixed.errors())
    val titles = fixed.findings.filter { it.example == "long" }
    assertTrue(titles.isNotEmpty() && titles.all { it.finding.severity == Severity.Warning && it.before }, titles.toString())
  }

  /** The same break on both sides isn't this change's doing. */
  @Test fun anErrorAContainerHadBeforeIsMarked() {
    val broken = wearWith("rows-edge")
    val touched = temp("touched").also { broken.copyRecursively(it) }
    File(touched, "contracts/rows.json").let { it.writeText(it.readText().replace("Second", "Next")) }
    val errors = wearReview(touched, before = broken).errors().filter { it.design == "rows" }
    assertTrue(errors.isNotEmpty() && errors.all { it.before }, errors.toString())
  }

  /** A case that can't be drawn is said, not taken for one with nothing wrong. */
  @Test fun aCaseThatCannotBeCheckedIsReported() {
    val failing = object : TemplateCheck {
      override val id = "failing"
      override val summary = "fails in one container, for the test"
      override fun check(played: PlayedTemplate): List<Finding> = if (played.widthDp == 168) error("no luck") else emptyList()
    }
    val reviewer = ReviewPreviews(temp("previews"), checks = listOf(failing))
    reviewer.render(CompatibilityCheck.compareTrees(wear, temp("empty"), "nothing"))
    val rows = reviewer.unchecked.filter { it.design == "rows" && it.example == "default" }
    assertEquals(listOf("rectangle", "rectangle at 130% text"), rows.map { it.where })
    val md = ReviewFinding.markdown(listOf(failing), reviewer.findings, reviewer.unchecked)
    assertTrue("- `rows` default, after the change (rectangle, rectangle at 130% text): IllegalStateException: no luck" in md, md)
  }

  @Test fun noChecksNoFindings() {
    val reviewer = ReviewPreviews(temp("previews"))
    reviewer.render(CompatibilityCheck.compareTrees(sample, temp("empty"), "nothing"))
    assertEquals(emptyList(), reviewer.findings)
    assertEquals("\n**Checks** (`text-fit`): nothing found in the changed designs.\n", ReviewFinding.markdown(listOf(TextFit), emptyList()))
  }

  @Test fun anUnchangedTreeDrawsNothing() {
    val copy = temp("copy").also { sample.copyRecursively(it) }
    assertEquals(emptyList(), ReviewPreviews(temp("previews")).render(CompatibilityCheck.compareTrees(sample, copy)))
  }

  @Test fun aNewSeasonalVariantDiffsAgainstItsBaseAndShowsAvailability() {
    val tree = temp("tree").also { sample.copyRecursively(it) }
    val winterDir = File(tree, "designs/tile-winter").apply { mkdirs() }
    javaClass.getResourceAsStream("/demo-tile.rc")!!.use { File(winterDir, "in-app.rc").writeBytes(it.readBytes()) }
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

  @Test fun animateModeAlwaysCapturesLoopingGifForPrimaryExample() {
    val tree = temp("tree").also { sample.copyRecursively(it) }
    javaClass.getResourceAsStream("/demo-tile.rc")!!.use { File(tree, "designs/tile-default/in-app.rc").writeBytes(it.readBytes()) }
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
