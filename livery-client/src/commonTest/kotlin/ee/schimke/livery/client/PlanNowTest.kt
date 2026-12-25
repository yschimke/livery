package ee.schimke.livery.client

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.livery.protocol.Arm
import ee.schimke.livery.protocol.AssetEntry
import ee.schimke.livery.protocol.AssetKind
import ee.schimke.livery.protocol.FontFace
import ee.schimke.livery.protocol.Design
import ee.schimke.livery.protocol.Experiment
import ee.schimke.livery.protocol.InstallPolicy
import ee.schimke.livery.protocol.Manifest
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** `SlotPlanner.forAppDataNow`: a plan from memory, for the first answer a slot draws when its data changes. */
val PlanNowTest by testSuite {
  testFixture {
    object {
      val repo = TemplateRepository(
        StaticSource("https://cdn.example/c"), { _, _ -> FetchResult.Failed(503, "down") }, FakeCrypto, TrustPolicy.AllowUnsigned,
        MemoryBlobStore(), MemoryKeyValueStore(), { 1_000 }, listOf(Fx.inApp),
        TemplateRepository.Bundled(m) { sha -> listOf("default-v7", "retro-v7").map(Fx::blob).firstOrNull { FakeCrypto.sha(it) == sha } },
      )

      val planner = SlotPlanner(repo, {}, { 1_000 })

      fun repo(manifest: Manifest, now: () -> Long = { 1_000 }) = TemplateRepository(
        StaticSource("https://cdn.example/c"), { _, _ -> FetchResult.Failed(503, "down") }, FakeCrypto, TrustPolicy.AllowUnsigned,
        MemoryBlobStore(), MemoryKeyValueStore(), now, listOf(Fx.inApp),
        TemplateRepository.Bundled(manifest) { sha -> listOf("default-v7", "retro-v7", "keynote-v7").map(Fx::blob).firstOrNull { FakeCrypto.sha(it) == sha } },
      )
    }
  } asContextForEach {
    test("nothing before the first plan has resolved the template") {
      assertNull(planner.forAppDataNow(query, data("Hall")))
    }

    test("after a plan new data is planned from memory to the same answer") {
      val usual = assertIs<PlanResult.Ready>(planner.forAppData(query, data("Hall")))
      val now = assertNotNull(planner.forAppDataNow(query, data("Hall")))
      assertEquals(usual.plan, now.plan)
      val other = assertNotNull(planner.forAppDataNow(query, data("Kitchen")))
      assertEquals(usual.plan.template, other.plan.template)
      assertEquals(false, usual.plan.bindings == other.plan.bindings)
    }

    test("data the contract rejects is left to the usual plan") {
      planner.forAppData(query, data("Hall"))
      assertNull(planner.forAppDataNow(query, JsonObject(mapOf("name" to JsonPrimitive(1)))))
    }

    test("a changed catalog means planning the usual way again") {
      planner.forAppData(query, data("Hall"))
      assertNotNull(planner.forAppDataNow(query, data("Hall")))
      // An uninstall changes what the catalog chooses: the answer is only ever for the revision it was resolved at.
      repo.uninstall("tile-retro")
      assertNull(planner.forAppDataNow(query, data("Hall")))
      // The usual plan resolves it again, at the new revision.
      planner.forAppData(query, data("Hall"))
      assertNotNull(planner.forAppDataNow(query, data("Hall")))
    }

    test("a downloaded catalog that aged out is not planned from memory") {
      var now = 1_000L
      val names = listOf("default-v7", "retro-v7")
      val json = kotlinx.serialization.json.Json { encodeDefaults = false }
      val fetcher = Fetcher { url, _ ->
        when {
          url.endsWith("manifest.json") -> FetchResult.Ok(okio.ByteString.Companion.run { json.encodeToString(Manifest.serializer(), m).encodeToByteArray().toByteString() }, "e")
          else -> {
            val sha = url.substringAfterLast('/').removeSuffix(".rc")
            names.map(Fx::blob).firstOrNull { FakeCrypto.sha(it) == sha }?.let { FetchResult.Ok(it, null) } ?: FetchResult.Failed(404, "no blob")
          }
        }
      }
      val downloaded = TemplateRepository(
        StaticSource("https://cdn.example/c"), fetcher, FakeCrypto, TrustPolicy.AllowUnsigned,
        MemoryBlobStore(), MemoryKeyValueStore(), { now }, listOf(Fx.inApp),
      )
      assertIs<RefreshResult.Updated>(downloaded.refresh())
      val p = SlotPlanner(downloaded, {}, { now })
      assertIs<PlanResult.Ready>(p.forAppData(query, data("Hall")))
      assertNotNull(p.forAppDataNow(query, data("Hall")))
      // The revision does not change when the catalog ages out, but the usual plan would no longer play it.
      now = m.expiresAtEpochMs + TemplateRepository.STALE_GRACE_MS + 1
      assertNull(p.forAppDataNow(query, data("Hall")))
    }

    test("an item with no design of its own is planned from any other like it") {
      val p = SlotPlanner(repo(keynote), {}, { 1_000 })
      val usual = assertIs<PlanResult.Ready>(p.forAppData(queries("talk-1"), data("Hall")))
      // Another item asks first for a design of its own, which the catalog has none of: the same kind of slot.
      val now = assertNotNull(p.forAppDataNow(queries("talk-2"), data("Kitchen")))
      assertEquals(usual.plan.template, now.plan.template)
      // One the catalog has a design for is another kind, not planned yet.
      assertNull(p.forAppDataNow(queries("keynote"), data("Hall")))
      assertEquals("tile-keynote", assertIs<PlanResult.Ready>(p.forAppData(queries("keynote"), data("Hall"))).plan.template.entry.designId)
      assertEquals("tile-keynote", assertNotNull(p.forAppDataNow(queries("keynote"), data("Main"))).plan.template.entry.designId)
    }

    test("less specific draws the usual design until an items own is planned") {
      val p = SlotPlanner(repo(keynote), {}, { 1_000 })
      p.forAppData(queries("talk-1"), data("Hall"))
      assertNull(p.forAppDataNow(queries("keynote"), data("Hall")))
      val standIn = assertNotNull(p.forAppDataNow(queries("keynote"), data("Hall"), lessSpecific = true))
      assertEquals("tile-default", standIn.plan.template.entry.designId)
      p.forAppData(queries("keynote"), data("Hall"))
      assertEquals("tile-keynote", assertNotNull(p.forAppDataNow(queries("keynote"), data("Hall"), lessSpecific = true)).plan.template.entry.designId)
    }

    test("a prepared slot is planned from memory before any plan") {
      val p = SlotPlanner(repo(keynote), {}, { 1_000 })
      assertEquals("tile-default", p.prepareAppData(listOf(query))?.entry?.designId)
      assertEquals("tile-default", assertNotNull(p.forAppDataNow(queries("talk-9"), data("Hall"))).plan.template.entry.designId)
    }

    test("preparing every tagged design plans an items own design from memory before any plan") {
      val p = SlotPlanner(repo(keynote), {}, { 1_000 })
      val ready = p.prepareTagged(query)
      assertEquals(setOf("tile-default", "tile-keynote"), ready.map { it.entry.designId }.toSet())
      // The keynote's card draws its own design on its first frame, not the usual one and not the app's fallback.
      assertEquals("tile-keynote", assertNotNull(p.forAppDataNow(queries("keynote"), data("Main"))).plan.template.entry.designId)
      // Any other item has no design of its own: the usual one.
      assertEquals("tile-default", assertNotNull(p.forAppDataNow(queries("talk-3"), data("Hall"))).plan.template.entry.designId)
      // The same choices the usual plan makes.
      assertEquals("tile-keynote", assertIs<PlanResult.Ready>(p.forAppData(queries("keynote"), data("Main"))).plan.template.entry.designId)
    }

    test("a downloaded usual design wins over a bundled items own as in the usual plan") {
      // Downloaded: only the usual design. Bundled: a keynote design too. The downloaded catalog answers every query first.
      val downloadedManifest = m.copy(serial = m.serial + 1)
      val json = kotlinx.serialization.json.Json { encodeDefaults = false }
      val names = listOf("default-v7", "retro-v7", "keynote-v7")
      fun blob(sha: String) = names.map(Fx::blob).firstOrNull { FakeCrypto.sha(it) == sha }
      val fetcher = Fetcher { url, _ ->
        when {
          url.endsWith("manifest.json") ->
            FetchResult.Ok(json.encodeToString(Manifest.serializer(), downloadedManifest).encodeToByteArray().let { okio.ByteString.Companion.run { it.toByteString() } }, "e")
          else -> blob(url.substringAfterLast('/').removeSuffix(".rc"))?.let { FetchResult.Ok(it, null) } ?: FetchResult.Failed(404, "no blob")
        }
      }
      val r = TemplateRepository(
        StaticSource("https://cdn.example/c"), fetcher, FakeCrypto, TrustPolicy.AllowUnsigned,
        MemoryBlobStore(), MemoryKeyValueStore(), { 1_000 }, listOf(Fx.inApp),
        TemplateRepository.Bundled(keynote) { sha -> blob(sha) },
      )
      assertIs<RefreshResult.Updated>(r.refresh())
      val p = SlotPlanner(r, {}, { 1_000 })
      p.prepareTagged(query)
      val usual = assertIs<PlanResult.Ready>(SlotPlanner(r, {}, { 1_000 }).forAppData(queries("keynote"), data("Main")))
      assertEquals("tile-default", usual.plan.template.entry.designId)
      assertEquals(usual.plan.template, assertNotNull(p.forAppDataNow(queries("keynote"), data("Main"))).plan.template)
    }

    test("a contract with more tagged designs than are remembered still plans its slots from memory") {
      // More designs for single items than the planner remembers answers for (256): the plain query's answer must survive.
      val items = (1..300).map { "talk-$it" }
      val many = keynote.copy(designs = keynote.designs + items.map { Design("tile-$it", "live/status-tile@1", it, tags = mapOf("item" to it)) })
      val p = SlotPlanner(repo(many), {}, { 1_000 })
      p.prepareTagged(query)
      assertEquals("tile-default", assertNotNull(p.forAppDataNow(queries("talk-9999"), data("Hall"))).plan.template.entry.designId)
    }

    test("designs sharing a document but not its fonts are each returned to ready") {
      // The keynote design draws the usual document with a font of its own: both need readying, not one per document.
      val font = AssetEntry("f".repeat(64), 1, "font/ttf", AssetKind.Font, font = FontFace("Display"), license = "OFL-1.1")
      val sameBytes = m.copy(
        designs = keynote.designs,
        templates = m.templates + Fx.entry("tile-keynote", "default-v7", Fx.inAppV7).copy(assets = listOf(font.sha256)),
        assets = listOf(font),
      )
      val ready = SlotPlanner(repo(sameBytes), {}, { 1_000 }).prepareTagged(query)
      assertEquals(setOf("tile-default", "tile-keynote"), ready.map { it.entry.designId }.toSet())
    }

    test("a tag already named is not replaced when preparing") {
      val p = SlotPlanner(repo(keynote), {}, { 1_000 })
      // A query for another item already names `item`: no variant swaps it for the keynote's.
      assertEquals(emptyList(), p.prepareTagged(query.copy(tags = mapOf("item" to "talk-1"))).map { it.entry.designId })
      assertNull(p.forAppDataNow(queries("keynote"), data("Main")))
    }

    test("prepared tags hold only for their catalog revision") {
      val r = repo(keynote)
      val p = SlotPlanner(r, {}, { 1_000 })
      p.prepareTagged(query)
      assertNotNull(p.forAppDataNow(queries("keynote"), data("Main")))
      r.uninstall("tile-retro")
      assertNull(p.forAppDataNow(queries("keynote"), data("Main")))
      p.prepareTagged(query)
      assertEquals("tile-keynote", assertNotNull(p.forAppDataNow(queries("keynote"), data("Main"))).plan.template.entry.designId)
    }

    test("an arms own document for a tag is returned to ready") {
      // The arm's design is picked only by the arm (not automatic), and has a document of its own for keynotes.
      val ab = Experiment("tile-look", listOf(Arm("retro", 1, designs = mapOf("live/status-tile@1" to "tile-retro"))), endEpochMs = 5_000)
      val catalog = m.copy(
        designs = m.designs.map { if (it.id == "tile-retro") it.copy(install = InstallPolicy.Always, automatic = false) else it },
        templates = m.templates + Fx.entry("tile-retro", "keynote-v7", Fx.inAppV7).copy(tags = mapOf("item" to "keynote")),
        experiments = listOf(ab),
      )
      val r = repo(catalog)
      val experiments = Experiments({ r.current() }, { DecisionContext(1_000, "android", "en", 1, "user") })
      val p = SlotPlanner(r, experiments.sink, { 1_000 }, experiments)
      val ready = p.prepareTagged(query)
      // A slot asking only for keynotes draws the arm's keynote document: it was readied with the rest.
      val keynoteOnly = assertNotNull(p.forAppDataNow(listOf(query.copy(tags = mapOf("item" to "keynote"))), data("Main")))
      assertEquals(FakeCrypto.sha(Fx.blob("keynote-v7")), keynoteOnly.plan.template.entry.sha256)
      assertEquals(true, ready.any { it.entry.sha256 == keynoteOnly.plan.template.entry.sha256 }, "readied: ${ready.map { it.entry.designId }}")
    }

    test("an arms plan is remembered with its arm until the experiment ends") {
      var now = 1_000L
      val ab = Experiment(
        "tile-look", listOf(Arm("retro", 1, designs = mapOf("live/status-tile@1" to "tile-retro"))), endEpochMs = 5_000,
      )
      val catalog = m.copy(
        designs = m.designs.map { if (it.id == "tile-retro") it.copy(install = InstallPolicy.Always) else it },
        experiments = listOf(ab),
      )
      val r = repo(catalog) { now }
      val experiments = Experiments({ r.current() }, { DecisionContext(now, "android", "en", 1, "user") })
      val p = SlotPlanner(r, experiments.sink, { now }, experiments)
      val usual = assertIs<PlanResult.Ready>(p.forAppData(query, data("Hall")))
      assertEquals("tile-retro", usual.plan.template.entry.designId)
      val memory = assertNotNull(p.forAppDataNow(query, data("Kitchen")))
      assertEquals(usual.plan.template, memory.plan.template)
      assertEquals(mapOf("tile-look" to "retro"), memory.plan.experiments)
      // When the experiment ends the arm no longer applies: plan the usual way.
      now = 5_000
      assertNull(p.forAppDataNow(query, data("Hall")))
    }

    test("an experiment ending while its arm is chosen still bounds the plan") {
      // Each read of the experiment context is a millisecond later: the experiment ends between two reads of one plan.
      var now = 4_998L
      val ab = Experiment(
        "tile-look", listOf(Arm("retro", 1, designs = mapOf("live/status-tile@1" to "tile-retro"))), endEpochMs = 5_000,
      )
      val catalog = m.copy(
        designs = m.designs.map { if (it.id == "tile-retro") it.copy(install = InstallPolicy.Always) else it },
        experiments = listOf(ab),
      )
      val r = repo(catalog) { now }
      val experiments = Experiments({ r.current() }, { DecisionContext(++now, "android", "en", 1, "user") })
      val p = SlotPlanner(r, experiments.sink, { now }, experiments)
      p.forAppData(query, data("Hall"))
      // Whatever arm it chose, it is not drawn from memory past the experiment's end.
      now = 5_000
      val memory = p.forAppDataNow(query, data("Hall"))
      assertEquals(null, memory?.plan?.experiments?.get("tile-look"))
    }
  }
}

private val m: Manifest = Fx.manifest()

private val query = TemplateQuery("live/status-tile@1", Fx.inApp.copy(maxRcApiLevel = 7))

private fun data(name: String) = JsonObject(mapOf("name" to JsonPrimitive(name)))

/** A catalog with a design made for one item (`item=keynote`) beside the usual one. */
private val keynote: Manifest = m.copy(
  designs = m.designs + Design("tile-keynote", "live/status-tile@1", "Keynote", tags = mapOf("item" to "keynote"), install = InstallPolicy.Always),
  templates = m.templates + Fx.entry("tile-keynote", "keynote-v7", Fx.inAppV7),
)

/** Most specific first: a design made for the item, then the usual one. */
private fun queries(item: String) = listOf(query.copy(tags = mapOf("item" to item)), query)
