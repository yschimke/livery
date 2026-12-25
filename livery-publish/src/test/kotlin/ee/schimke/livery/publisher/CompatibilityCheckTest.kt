package ee.schimke.livery.publisher

import de.infix.testBalloon.framework.core.testSuite
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

val CompatibilityCheckTest by testSuite {
  test("theme only changes report colours and contrast") {
    val source = copy()
    val pack = File(source, "themes/contrast.json")
    pack.writeText("""{"id":"contrast","title":"Test","values":{
      "theme.primary":{"type":"color","argb":4294967295},
      "theme.onPrimary":{"type":"color","argb":4294967295}}}""")
    val report = CompatibilityCheck.compare(source, sample)
    assertTrue(report.ok)
    assertEquals("added", report.themes.single().status)
    assertEquals(0L, report.downloads?.updateBytes)
    assertTrue(report.downloads!!.initialBytes > 0)
    assertTrue(report.warnings.any { "1.0:1" in it })
    assertTrue("Themes changed" in CompatibilityCheck.markdown(report))
    assertTrue("#FFFFFFFF" in CompatibilityCheck.text(report))
    assertEquals("removed", CompatibilityCheck.compare(sample, source).themes.single().status)
  }

  test("download budget counts shared bytes once and only new hashes on update") {
    val tree = copy()
    val dir = File(tree, "designs/tile-default")
    val twin = File(dir, "twin.rc")
    File(dir, "in-app.rc").copyTo(twin)
    File(dir, "twin.json").writeText("""{"target":{"surface":"in-app","rcApiLevel":7,"profiles":["compose"]}}""")
    val base = CompatibilityCheck.compare(sample, sample).downloads!!
    val shared = CompatibilityCheck.compare(tree, sample).downloads!!
    assertEquals(base.initialBytes, shared.initialBytes)
    assertEquals(0L, shared.updateBytes)
    twin.writeText("a distinct sample document")
    val changed = CompatibilityCheck.compare(tree, sample).downloads!!
    assertEquals(twin.length(), changed.updateBytes)
    assertEquals(base.initialBytes + twin.length(), changed.initialBytes)
  }

  test("zero weight arm cannot activate a named design") {
    val manifest = CatalogBuilder().build(sample, Layout.Static).manifest
    val design = manifest.design("article-card")!!.copy(automatic = false)
    val off = ee.schimke.livery.protocol.Arm("off", 0, mapOf(design.contract to design.id))
    val test = ee.schimke.livery.protocol.Experiment("test", listOf(off, ee.schimke.livery.protocol.Arm("control")))
    val catalog = manifest.copy(experiments = listOf(test), placements = emptyList())
    assertEquals("inactive", CompatibilityCheck.availabilityOf(design, catalog, nowEpochMs = 0).state)
  }

  test("the same tree is compatible") {
    val r = CompatibilityCheck.compare(sample, copy())
    assertTrue(r.ok, r.problems.toString())
    assertTrue(r.templates.all { it.status == "unchanged" }, r.templates.toString())
    assertTrue(r.contracts.all { it.changes.isEmpty() }, r.contracts.toString())
  }

  test("a compatible minor and a template that uses it") {
    val new = copy()
    new.edit("contracts/status-tile.json") {
      it.replace("\"major\": 1,", "\"major\": 1, \"minor\": 1,")
        .replace("\"available\": { \"type\": \"bool\", \"default\": true },", "\"available\": { \"type\": \"bool\", \"default\": true },\n    \"subtitle\": { \"type\": \"string\", \"since\": 1 },")
    }
    new.edit("designs/tile-default/launcher.json") { it.replace("\"reads\": [\"name\",\"state\",\"is_on\",\"available\"]", "\"reads\": [\"name\",\"state\",\"is_on\",\"available\",\"subtitle\"]") }
    val r = CompatibilityCheck.compare(new, sample)
    assertTrue(r.ok, r.problems.toString())
    val tile = r.contracts.single { it.contract == "live/status-tile@1" }
    assertEquals(0, tile.fromMinor); assertEquals(1, tile.toMinor); assertFalse(tile.breaking)
    val launcher = r.templates.single { it.design == "tile-default" && it.target.startsWith("launcher-widget") }
    assertEquals(listOf("subtitle"), launcher.readsAdded)
    assertEquals(1, launcher.requiresMinor)
    assertEquals(mapOf("available" to "default", "is_on" to "default", "name" to "required", "state" to "required", "subtitle" to "document"), launcher.values)
    assertTrue(r.warnings.any { "now needs contract minor 1" in it }, r.warnings.toString())
    assertTrue(r.warnings.any { "`subtitle` is optional and its contract gives it no default" in it }, r.warnings.toString())
    assertTrue("compatible" in CompatibilityCheck.text(r))

    // The comment sums templates up per design and says each note once, with the designs it's in.
    val md = CompatibilityCheck.markdown(r)
    assertTrue("| `tile-default` | 1 changed | " in md, md)
    assertTrue("- `subtitle` is optional and its contract gives it no default: when an app leaves it out, the template draws its own built-in fallback. In 1 template: `tile-default`" in md, md)
    assertTrue("<details><summary>Every changed template (1)</summary>" in md, md)
    assertFalse("tile-default launcher-widget" in md.substringBefore("<details>"), "no per-template warnings above the fold: $md")
  }

  test("a comment names a short revision") {
    val r = CompatibilityCheck.compare(sample, copy(), against = "a489de5cf731f0b53e20591bf3375a60bfd92bb2")
    assertTrue(CompatibilityCheck.markdown(r).startsWith("### Compatible with `a489de5`: nothing breaks for existing apps"))
  }

  test("a breaking change under the same major fails") {
    val new = copy()
    new.edit("contracts/status-tile.json") { it.replace("\"maxLength\": 40", "\"maxLength\": 20") }
    val r = CompatibilityCheck.compare(new, sample)
    assertFalse(r.ok)
    assertTrue(r.problems.single().startsWith("contract live/status-tile@1 changed in a way apps built for the old one can't handle"), r.problems.toString())
    assertTrue("NOT compatible" in CompatibilityCheck.text(r))
  }

  test("a tree that doesnt build fails") {
    val new = copy()
    new.edit("designs/tile-default/launcher.json") { it.replace("\"emits\": [\"toggle\"]", "\"emits\": [\"explode\"]") }
    val r = CompatibilityCheck.compare(new, sample)
    assertFalse(r.ok)
    assertTrue(r.problems.any { "explode" in it }, r.problems.toString())
  }

  test("against a git revision") {
    val repo = Files.createTempDirectory("repo").toFile()
    fun git(vararg a: String) {
      val p = ProcessBuilder(listOf("git", "-C", repo.path, "-c", "user.name=t", "-c", "user.email=t@example.com") + a).redirectErrorStream(true).start()
      val out = p.inputStream.readBytes().decodeToString()
      check(p.waitFor(30, TimeUnit.SECONDS) && p.exitValue() == 0) { out }
    }
    git("init", "-q")
    val tree = File(repo, "catalog").also { sample.copyRecursively(it) }
    git("add", "."); git("commit", "-q", "-m", "catalog")
    tree.edit("designs/tile-default/launcher.json") { it.replace("\"reads\": [\"name\",\"state\",\"is_on\",\"available\"]", "\"reads\": [\"name\",\"state\"]") }
    val r = CompatibilityCheck.check(tree, "HEAD")
    assertTrue(r.ok, r.problems.toString())
    assertEquals("HEAD", r.against)
    assertEquals(listOf("available", "is_on"), r.templates.single { it.design == "tile-default" && it.target.startsWith("launcher-widget") }.readsRemoved)

    // A tree that didn't exist at the revision: everything is new.
    val fresh = File(repo, "other").also { sample.copyRecursively(it) }
    val r2 = CompatibilityCheck.check(fresh, "HEAD")
    assertTrue(r2.ok, r2.problems.toString())
    assertTrue(r2.templates.all { it.status == "added" })
  }

  test("targets that differ only in profiles are reported apart") {
    fun File.addProfileTwin(reads: String) {
      File(this, "designs/tile-default/in-app.rc").copyTo(File(this, "designs/tile-default/in-app-compose.rc"), overwrite = true)
      File(this, "designs/tile-default/in-app-compose.json").writeText("""{ "target": { "surface": "in-app", "rcApiLevel": 7, "profiles": ["compose"] }, "reads": [$reads] }""")
    }
    val old = copy().apply { addProfileTwin("\"name\",\"state\"") }
    val new = copy().apply { addProfileTwin("\"name\"") }
    val r = CompatibilityCheck.compare(new, old)
    val inApp = r.templates.filter { it.design == "tile-default" && it.target.startsWith("in-app") }
    assertEquals(2, inApp.size, inApp.toString())
    assertEquals(listOf("state"), inApp.single { "compose" in it.target }.readsRemoved)
    assertEquals("unchanged", inApp.single { "androidx" in it.target }.status)
  }

  test("seasonal variant tracks base design availability and keeps legacy min client") {
    val new = copy()
    val winterDir = File(new, "designs/tile-winter").apply { mkdirs() }
    File(new, "designs/tile-default/in-app.rc").copyTo(File(winterDir, "in-app.rc"))
    File(new, "designs/tile-default/in-app.json").copyTo(File(winterDir, "in-app.json"))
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
    File(new, "seasons").mkdirs()
    File(new, "seasons/winter.json").writeText(
      """
      {
        "id": "winter_2026",
        "start": "2026-12-01",
        "end": "2027-01-07",
        "variants": { "live/status-tile@1": "winter" },
        "conditions": { "excludeSegments": ["no-seasonal"] }
      }
      """.trimIndent(),
    )

    // Before the season starts: inactive (scheduled).
    val beforeSeason = CompatibilityCheck.compareTrees(new, sample, "main", nowEpochMs = Seasons.instant("2026-11-15"))
    assertTrue(beforeSeason.report.ok, beforeSeason.report.problems.toString())
    // Variant-scoped seasons do not raise minClient beyond level 6 (required by automatic=false).
    assertEquals(6, beforeSeason.after!!.manifest.minClient)
    val tpl = beforeSeason.report.templates.single { it.design == "tile-winter" }
    assertEquals("tile-default", tpl.baseDesign)
    assertTrue(tpl.baseBytes != null && tpl.baseBytes!! > 0)
    val inactiveAvail = beforeSeason.report.availability["tile-winter"]!!
    assertEquals("inactive", inactiveAvail.state)
    assertTrue(inactiveAvail.filters.any { "scheduled 2026-12-01..2027-01-07" in it && "exclude: no-seasonal" in it }, inactiveAvail.toString())

    // During the season: partial (with date window + excludeSegments filter).
    val duringSeason = CompatibilityCheck.compare(new, sample, "main", nowEpochMs = Seasons.instant("2026-12-20"))
    val partialAvail = duringSeason.availability["tile-winter"]!!
    assertEquals("partial", partialAvail.state)
    assertTrue(partialAvail.filters.any { "season winter_2026: 2026-12-01..2027-01-07, exclude: no-seasonal" in it }, partialAvail.toString())
    // Base default design is fully active (conditions on the season mean it isn't unconditionally superseded).
    assertEquals("active", duringSeason.availability["tile-default"]!!.state)

    val md = CompatibilityCheck.markdown(duringSeason)
    assertTrue("`tile-winter` (variant of `tile-default`)" in md, md)
    assertTrue("Availability" in md, md)
    assertTrue("partial (season winter_2026: 2026-12-01..2027-01-07, exclude: no-seasonal)" in md, md)
  }

  test("placement arm gate affects availability") {
    val new = copy()
    val promoDir = File(new, "designs/tile-promo").apply { mkdirs() }
    File(new, "designs/tile-default/in-app.rc").copyTo(File(promoDir, "in-app.rc"))
    File(new, "designs/tile-default/in-app.json").copyTo(File(promoDir, "in-app.json"))
    File(promoDir, "design.json").writeText(
      """
      {
        "id": "tile-promo",
        "contract": "live/status-tile@1",
        "title": "Status tile (Promo)",
        "install": "Always",
        "automatic": false
      }
      """.trimIndent(),
    )
    File(new, "experiments").mkdirs()
    File(new, "experiments/promo_exp.json").writeText(
      """
      {
        "id": "promo_exp",
        "startEpochMs": ${Seasons.instant("2026-12-01")},
        "endEpochMs": ${Seasons.instant("2026-12-15")},
        "allocationBasisPoints": 5000,
        "arms": [{ "id": "control" }, { "id": "on" }]
      }
      """.trimIndent(),
    )
    File(new, "placements").mkdirs()
    File(new, "placements/home_promo.json").writeText(
      """
      {
        "id": "home-promo",
        "placement": "home.top",
        "priority": 10,
        "arm": { "experiment": "promo_exp", "arm": "on" },
        "template": { "contract": "live/status-tile@1", "designId": "tile-promo" },
        "data": { "name": "Promo", "state": "on" }
      }
      """.trimIndent(),
    )

    // Before the gated experiment starts: placement is inactive.
    val before = CompatibilityCheck.compare(new, sample, "main", nowEpochMs = Seasons.instant("2026-11-20"))
    assertTrue(before.ok, before.problems.toString())
    val beforeAvail = before.availability["tile-promo"]!!
    assertEquals("inactive", beforeAvail.state)
    assertTrue(beforeAvail.filters.any { "arm promo_exp/on" in it && "scheduled 2026-12-01..2026-12-15" in it }, beforeAvail.toString())

    // During the gated experiment: placement is partial with arm details.
    val during = CompatibilityCheck.compare(new, sample, "main", nowEpochMs = Seasons.instant("2026-12-10"))
    val duringAvail = during.availability["tile-promo"]!!
    assertEquals("partial", duringAvail.state)
    assertTrue(duringAvail.filters.any { "arm promo_exp/on" in it && "50.0%" in it }, duringAvail.toString())

    // After the gated experiment ends: placement is inactive.
    val after = CompatibilityCheck.compare(new, sample, "main", nowEpochMs = Seasons.instant("2026-12-20"))
    val afterAvail = after.availability["tile-promo"]!!
    assertEquals("inactive", afterAvail.state)
    assertTrue(afterAvail.filters.any { "arm promo_exp/on" in it && "ended 2026-12-01..2026-12-15" in it }, afterAvail.toString())
  }

  test("seasonal theme pack builds without bumping min client") {
    val new = copy()
    File(new, "themes").mkdirs()
    File(new, "themes/halloween-dark.json").writeText(
      """
      {
        "id": "halloween-dark",
        "title": "Halloween Dark",
        "mode": "dark",
        "group": "halloween",
        "automatic": false,
        "values": {
          "theme.primary": { "type": "color", "argb": 4294929664 },
          "theme.shape.medium": { "type": "float", "value": 2.0 },
          "theme.font.display": { "type": "string", "value": "serif" }
        }
      }
      """.trimIndent(),
    )
    File(new, "seasons").mkdirs()
    File(new, "seasons/halloween.json").writeText(
      """
      {
        "id": "halloween_2026",
        "start": "2026-10-25",
        "end": "2026-11-02",
        "theme": "halloween"
      }
      """.trimIndent(),
    )
    val c = CompatibilityCheck.compareTrees(new, sample, "main", nowEpochMs = Seasons.instant("2026-10-31"))
    assertTrue(c.report.ok, c.report.problems.toString())
    // Additive theme pack + Arm.theme do not raise minClient for legacy clients.
    assertEquals(c.before!!.manifest.minClient, c.after!!.manifest.minClient)
    val expReport = c.report.experiments.single { it.id == "halloween_2026" }
    assertTrue(expReport.changes.any { "theme -> halloween" in it }, expReport.toString())
  }
}

private val sample by lazy { File(requireNotNull(System.getProperty("livery.samples")) { "run through Gradle: gradle/sample-catalogs.gradle.kts" }).canonicalFile }

private fun copy(): File = Files.createTempDirectory("check").toFile().also { sample.copyRecursively(it) }

private fun File.edit(path: String, f: (String) -> String) = File(this, path).let { it.writeText(f(it.readText())) }
