package ee.schimke.livery.client

import ee.schimke.livery.protocol.Arm
import ee.schimke.livery.protocol.ArmRef
import ee.schimke.livery.protocol.Audience
import ee.schimke.livery.protocol.Conditions
import ee.schimke.livery.protocol.Contract
import ee.schimke.livery.protocol.Design
import ee.schimke.livery.protocol.Experiment
import ee.schimke.livery.protocol.FrequencyCap
import ee.schimke.livery.protocol.InputSpec
import ee.schimke.livery.protocol.InstallPolicy
import ee.schimke.livery.protocol.Manifest
import ee.schimke.livery.protocol.PlacementRule
import ee.schimke.livery.protocol.PlayerCapabilities
import ee.schimke.livery.protocol.Surfaces
import ee.schimke.livery.protocol.Target
import ee.schimke.livery.protocol.TemplateEntry
import ee.schimke.livery.protocol.TemplateEvent
import ee.schimke.livery.protocol.TemplateRef
import ee.schimke.livery.protocol.ValueType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject

class ExperimentsTest {
  private fun ctx(id: String, segments: Set<String> = emptySet()) =
    DecisionContext(nowEpochMs = 1_000, platform = "android", locale = "en-GB", appVersion = 10, bucketingId = id, segments = segments)

  private val ab = Experiment("tile-look", listOf(Arm("control", 1), Arm("retro", 1, designs = mapOf("live/status-tile@1" to "tile-retro"))))

  @Test fun bucketingIsStickyAndSplitsByWeight() {
    val users = (0 until 4_000).map { "user-$it" }
    val arms = users.map { LocalBucketing.assignNow(ab, ctx(it)) }
    assertEquals(arms, users.map { LocalBucketing.assignNow(ab, ctx(it)) }, "sticky")
    val retro = arms.count { it == "retro" }
    assertTrue(retro in 1_800..2_200, "about half: $retro")
    val weighted = ab.copy(arms = listOf(Arm("control", 3), Arm("retro", 1)))
    val few = users.count { LocalBucketing.assignNow(weighted, ctx(it)) == "retro" }
    assertTrue(few in 850..1_150, "about a quarter: $few")
  }

  @Test fun allocationOnlyAddsUsers() {
    val users = (0 until 2_000).map { "user-$it" }
    val tenth = users.associateWith { LocalBucketing.assignNow(ab.copy(allocationBasisPoints = 1_000), ctx(it)) }
    val half = users.associateWith { LocalBucketing.assignNow(ab.copy(allocationBasisPoints = 5_000), ctx(it)) }
    assertTrue(tenth.values.count { it != null } in 150..250)
    for ((u, arm) in tenth) if (arm != null) assertEquals(arm, half[u], "$u changed arm when the experiment grew")
    assertTrue(users.count { half[it] != null && tenth[it] == null } > 0, "growing added users")
  }

  @Test fun scheduleAndConditionsGateEnrolment() {
    assertNull(LocalBucketing.assignNow(ab.copy(startEpochMs = 2_000), ctx("u")))
    assertNull(LocalBucketing.assignNow(ab.copy(endEpochMs = 1_000), ctx("u")))
    assertNull(LocalBucketing.assignNow(ab.copy(conditions = Conditions(segments = setOf("beta"))), ctx("u")))
    assertTrue(LocalBucketing.assignNow(ab.copy(conditions = Conditions(segments = setOf("beta"))), ctx("u", setOf("beta"))) != null)
  }

  @Test fun aRemoteAssignerWinsAndUnknownArmsFallThrough() = runTest {
    val remote = ExperimentAssigner { e, _ -> if (e.id == "tile-look") "retro" else null }
    assertEquals("retro", FirstAssigner(remote, LocalBucketing).assign(ab, ctx("u")))
    val stale = ExperimentAssigner { _, _ -> "gone" }
    assertEquals(LocalBucketing.assignNow(ab, ctx("u")), FirstAssigner(stale, LocalBucketing).assign(ab, ctx("u")))
    val broken = ExperimentAssigner { _, _ -> error("not fetched") }
    assertEquals(LocalBucketing.assignNow(ab, ctx("u")), FirstAssigner(broken, LocalBucketing).assign(ab, ctx("u")))
  }

  private fun repo(m: ee.schimke.livery.protocol.Manifest) = TemplateRepository(
    StaticSource("https://cdn.example/c"), { _, _ -> FetchResult.Failed(503, "down") }, FakeCrypto, TrustPolicy.AllowUnsigned,
    MemoryBlobStore(), MemoryKeyValueStore(), { 1_000 }, listOf(Fx.inApp),
    TemplateRepository.Bundled(m) { sha -> listOf("default-v7", "retro-v7").map(Fx::blob).firstOrNull { FakeCrypto.sha(it) == sha } },
  )

  /** What a renderer reports when a plan's first frame draws. */
  private fun impression(p: RenderPlan) = TemplateEvent(
    TemplateEvent.Type.Impression, 1_000, p.decision?.placement, p.decision?.decisionId,
    designId = p.template.entry.designId, sha256 = p.template.entry.sha256, experiments = p.experiments,
  )

  @Test fun anArmPicksTheDesignAndIsExposedOnceWhenItDraws() = runTest {
    // The retro skin is shipped by default here: an arm only picks a design automatic selection may.
    val m = Fx.manifest().let { m -> m.copy(experiments = listOf(ab), designs = m.designs.map { if (it.id == "tile-retro") it.copy(install = ee.schimke.livery.protocol.InstallPolicy.Always) else it }) }
    val events = mutableListOf<TemplateEvent>()
    val q = TemplateQuery("live/status-tile@1", Fx.inApp.copy(maxRcApiLevel = 7))
    val data = JsonObject(mapOf("name" to kotlinx.serialization.json.JsonPrimitive("Hall")))
    fun experiments(arm: String) = Experiments({ m }, { ctx("u") }, { _, _ -> arm }, EventSink { events += it })
    fun planner(e: Experiments) = SlotPlanner(repo(m), e.sink, { 1_000 }, e)

    val retro = experiments("retro")
    val p = assertIs<PlanResult.Ready>(planner(retro).forAppData(q, data)).plan
    assertEquals("tile-retro", p.template.entry.designId)
    assertEquals(mapOf("tile-look" to "retro"), p.experiments)
    assertTrue(events.none { it.type == TemplateEvent.Type.Exposure }, "planning isn't seeing")
    retro.sink.emit(impression(p))
    retro.sink.emit(impression(p))
    assertEquals(1, events.count { it.type == TemplateEvent.Type.Exposure }, "one exposure per arm")
    assertEquals(mapOf("tile-look" to "retro"), events.single { it.type == TemplateEvent.Type.Exposure }.experiments)
    assertEquals(2, events.count { it.type == TemplateEvent.Type.Impression }, "every event still passes through")

    // The control arm picks no design: the usual choice, carrying its arm, so the analysis has a
    // control group exposed the same way.
    events.clear()
    val control = experiments("control")
    val c = assertIs<PlanResult.Ready>(planner(control).forAppData(q, data)).plan
    assertEquals("tile-default", c.template.entry.designId)
    assertEquals(mapOf("tile-look" to "control"), c.experiments)
    assertTrue(events.none { it.type == TemplateEvent.Type.Exposure })
    control.sink.emit(impression(c))
    assertEquals(mapOf("tile-look" to "control"), events.single { it.type == TemplateEvent.Type.Exposure }.experiments)

    // An experiment over another contract doesn't touch this slot.
    val other = Experiment("banner-look", listOf(Arm("a", designs = mapOf("promo/banner@1" to "banner-bold"))))
    val unrelated = Experiments({ m.copy(experiments = listOf(other)) }, { ctx("u") }, { _, _ -> "a" })
    assertEquals(emptyMap(), assertIs<PlanResult.Ready>(SlotPlanner(repo(m), unrelated.sink, { 1_000 }, unrelated).forAppData(q, data)).plan.experiments)

    // A slot that names its design keeps it.
    assertEquals("tile-default", assertIs<PlanResult.Ready>(planner(experiments("retro")).forAppData(q.copy(designId = "tile-default"), data)).plan.template.entry.designId)
  }

  @Test fun anArmNeverPicksASkinNobodyInstalled() = runTest {
    // tile-retro is OnRequest and not installed: the arm falls back to the usual choice, unexposed.
    val m = Fx.manifest().copy(experiments = listOf(ab))
    val events = mutableListOf<TemplateEvent>()
    val e = Experiments({ m }, { ctx("u") }, { _, _ -> "retro" }, EventSink { events += it })
    val q = TemplateQuery("live/status-tile@1", Fx.inApp.copy(maxRcApiLevel = 7))
    val p = assertIs<PlanResult.Ready>(SlotPlanner(repo(m), e.sink, { 1_000 }, e).forAppData(q, JsonObject(mapOf("name" to kotlinx.serialization.json.JsonPrimitive("Hall"))))).plan
    assertEquals("tile-default", p.template.entry.designId)
    assertEquals(emptyMap(), p.experiments)
    e.sink.emit(impression(p))
    assertTrue(events.none { it.type == TemplateEvent.Type.Exposure })
  }

  @Test fun aDecisionFromAnArmsRuleIsExposedWhenItDraws() = runTest {
    val events = mutableListOf<TemplateEvent>()
    val e = Experiments({ Fx.manifest() }, { ctx("u") }, events = EventSink { events += it })
    val drew = TemplateEvent(TemplateEvent.Type.Impression, 1_000, "home.top", "local:copy-a", experiments = mapOf("promo-copy" to "a"))
    e.sink.emit(drew)
    val exposure = events.single { it.type == TemplateEvent.Type.Exposure }
    assertEquals(mapOf("promo-copy" to "a"), exposure.experiments)
    assertEquals("home.top", exposure.placement)
  }

  @Test fun placementRulesCanTargetAnArm() = runTest {
    val promo = Experiment("promo-copy", listOf(Arm("a"), Arm("b")))
    val m = Fx.manifest().copy(
      experiments = listOf(promo),
      placements = listOf(
        PlacementRule("copy-a", "home.top", TemplateRef(designId = "banner"), arm = ArmRef("promo-copy", "a")),
        PlacementRule("copy-b", "home.top", TemplateRef(designId = "banner"), arm = ArmRef("promo-copy", "b")),
      ),
    )
    val forA = LocalRulesDecider({ m }, MemoryFrequencyStore(), { _, _ -> "a" }).decide("home.top", ctx("u"))!!
    assertEquals("local:copy-a", forA.decisionId)
    assertEquals(mapOf("promo-copy" to "a"), forA.experiments)
    assertEquals("local:copy-b", LocalRulesDecider({ m }, MemoryFrequencyStore(), { _, _ -> "b" }).decide("home.top", ctx("u"))?.decisionId)
    assertNull(LocalRulesDecider({ m }, MemoryFrequencyStore(), { _, _ -> null }).decide("home.top", ctx("u")), "not enrolled: neither")
    val ended = m.copy(experiments = listOf(promo.copy(endEpochMs = 500)))
    assertNull(LocalRulesDecider({ ended }, MemoryFrequencyStore(), { _, _ -> "a" }).decide("home.top", ctx("u")), "ended: neither")
  }

  @Test fun analyticsShape() {
    val e = TemplateEvent(
      TemplateEvent.Type.Action, 1, "home.top", "local:copy-a", designId = "banner", sha256 = "ab".repeat(32), action = "cta",
      detail = "x".repeat(300), experiments = mapOf("promo-copy" to "a", "9 lives" to "b"),
    )
    assertEquals("livery_action", AnalyticsEvents.name(e.type))
    assertEquals(
      mapOf("placement" to "home.top", "decision_id" to "local:copy-a", "design_id" to "banner", "template" to "abababababab", "action" to "cta", "detail" to "x".repeat(100), "exp_9_lives" to "b", "exp_promo_copy" to "a"),
      AnalyticsEvents.params(e),
    )
    val logged = mutableListOf<String>()
    val sink = AnalyticsEventSink(AnalyticsSink { _, _ -> error("down") }, AnalyticsSink { name, _ -> logged += name })
    eventSinks(sink, EventSink { error("also down") }).emit(e)
    assertEquals(listOf("livery_action"), logged, "one failing pipeline doesn't stop another")
  }

  /** A backend shared by two devices, like Firestore would be. */
  private class SharedBackend : FrequencyBackend {
    val stored = mutableListOf<ImpressionRecord>()
    var down = false
    override suspend fun push(records: List<ImpressionRecord>) { if (down) error("offline"); stored += records }
    override suspend fun pull(sinceEpochMs: Long): List<ImpressionRecord> { if (down) error("offline"); return stored.filter { it.atEpochMs >= sinceEpochMs } }
  }

  @Test fun aCapHoldsAcrossDevicesAfterASync() = runTest {
    var now = 10_000L
    val backend = SharedBackend()
    val phone = SyncedFrequencyStore(MemoryKeyValueStore(), backend, "phone", { now })
    val tablet = SyncedFrequencyStore(MemoryKeyValueStore(), backend, "tablet", { now })
    val m = Fx.manifest().copy(placements = listOf(PlacementRule("nudge", "home.top", TemplateRef(designId = "banner"), frequency = FrequencyCap(2, 3600))))
    val c = ctx("u").copy(nowEpochMs = now)

    val onPhone = LocalRulesDecider({ m }, phone)
    repeat(2) { onPhone.recordImpression(onPhone.decide("home.top", c)!!, now) }
    assertNull(onPhone.decide("home.top", c))

    val onTablet = LocalRulesDecider({ m }, tablet)
    assertTrue(onTablet.decide("home.top", c) != null, "before syncing, the tablet hasn't heard")
    assertTrue(phone.sync()); assertTrue(tablet.sync())
    assertNull(onTablet.decide("home.top", c), "after syncing, the cap holds on the tablet too")
    assertEquals(2, tablet.impressions("nudge", 0), "each impression once")
    assertTrue(phone.sync()); assertEquals(2, phone.impressions("nudge", 0), "pulling its own back doesn't double them")

    // Offline: impressions stay queued and go up on the next sync that works.
    backend.down = true
    now += 1
    tablet.record("nudge", now)
    assertFalse(tablet.sync())
    backend.down = false
    assertTrue(tablet.sync()); assertTrue(phone.sync())
    assertEquals(3, phone.impressions("nudge", 0))

    // A device that uploads an older impression late, after the others last pulled, still counts.
    val laptop = SyncedFrequencyStore(MemoryKeyValueStore(), backend, "laptop", { now })
    laptop.record("nudge", 9_000)
    now += 1_000
    assertTrue(phone.sync())
    assertTrue(laptop.sync())
    assertTrue(phone.sync())
    assertEquals(4, phone.impressions("nudge", 0), "the late upload counts")
  }

  @Test fun theLocalStoreSurvivesARestart() = runTest {
    val kv = MemoryKeyValueStore()
    KeyValueFrequencyStore(kv).record("nudge", 5_000)
    assertEquals(1, KeyValueFrequencyStore(kv).impressions("nudge", 0))
    assertEquals(0, KeyValueFrequencyStore(kv).impressions("nudge", 6_000))
  }

  @Test fun variantArmPreservesAudiencesAndRespectsOptOut() = runTest {
    val contract = Contract("confetti/conference", 1, inputs = mapOf("name" to InputSpec(ValueType.String, required = true)))
    val amAudience = listOf(Audience(mapOf("conference" to "androidmakers*")))
    val dfAudience = listOf(Audience(mapOf("conference" to "devfest*")))
    val designs = listOf(
      Design("confetti-header", contract.ref, "Confetti", install = InstallPolicy.Always),
      Design("am-header", contract.ref, "AM", install = InstallPolicy.Always, audience = amAudience),
      Design("df-header", contract.ref, "DF", install = InstallPolicy.Always, audience = dfAudience),
      Design("confetti-header-winter", contract.ref, "Confetti Winter", variant = "winter", install = InstallPolicy.Always, automatic = false),
      Design("am-header-winter", contract.ref, "AM Winter", variant = "winter", install = InstallPolicy.Always, automatic = false, audience = amAudience),
    )
    val blobs = designs.associate { d -> d.id to Fx.blob(d.id) }
    val templates = designs.map { d ->
      val b = blobs.getValue(d.id)
      TemplateEntry(FakeCrypto.sha(b), b.size.toLong(), d.id, contract.ref, Target(Surfaces.IN_APP, 7))
    }
    val season = Experiment(
      id = "winter_2026",
      arms = listOf(Arm("on", 1, variants = mapOf(contract.ref to "winter"))),
      startEpochMs = 1_000,
      endEpochMs = 2_000,
    )
    val manifest = Manifest(
      catalog = "confetti",
      serial = 1,
      generatedAtEpochMs = 0,
      expiresAtEpochMs = 10_000,
      contracts = listOf(contract),
      designs = designs,
      templates = templates,
      experiments = listOf(season),
    )
    val repo = TemplateRepository(
      StaticSource("https://cdn.example/c"), { _, _ -> FetchResult.Failed(503, "down") }, FakeCrypto, TrustPolicy.AllowUnsigned,
      MemoryBlobStore(), MemoryKeyValueStore(), { 1_500 }, listOf(Fx.inApp),
      TemplateRepository.Bundled(manifest) { sha -> blobs.values.firstOrNull { FakeCrypto.sha(it) == sha } },
    )

    var optOut = DesignOptOut.NONE
    val experiments = Experiments({ manifest }, { ctx("u").copy(nowEpochMs = 1_500) }, optOut = { optOut })
    val planner = SlotPlanner(repo, EventSink {}, { 1_500 }, experiments)
    val caps = Fx.inApp.copy(maxRcApiLevel = 7)
    val data = kotlinx.serialization.json.buildJsonObject { put("name", kotlinx.serialization.json.JsonPrimitive("x")) }

    // Android Makers gets its own winter variant.
    val am = (planner.forAppData(TemplateQuery(contract.ref, caps, facts = mapOf("conference" to "androidmakers-2026")), data) as PlanResult.Ready).plan
    assertEquals("am-header-winter", am.template.entry.designId)
    assertEquals(mapOf("winter_2026" to "on"), am.experiments)

    // DevFest has no winter variant: keeps its own audience header (never clobbered by generic winter) and records no exposure.
    val df = (planner.forAppData(TemplateQuery(contract.ref, caps, facts = mapOf("conference" to "devfest-london")), data) as PlanResult.Ready).plan
    assertEquals("df-header", df.template.entry.designId)
    assertEquals(emptyMap(), df.experiments)

    // Unbranded conference gets the general winter variant.
    val general = (planner.forAppData(TemplateQuery(contract.ref, caps, facts = mapOf("conference" to "other")), data) as PlanResult.Ready).plan
    assertEquals("confetti-header-winter", general.template.entry.designId)
    assertEquals(mapOf("winter_2026" to "on"), general.experiments)

    // User opts out of the winter variant and invalidates SlotPlanner -> bumps revision and switches back immediately.
    val revBefore = repo.revision.value
    optOut = DesignOptOut(variants = setOf("winter"))
    planner.invalidate()
    assertTrue(repo.revision.value > revBefore, "invalidate() must bump repository revision for displayed slots")
    val amAfterVariantOptOut = (planner.forAppData(TemplateQuery(contract.ref, caps, facts = mapOf("conference" to "androidmakers-2026")), data) as PlanResult.Ready).plan
    assertEquals("am-header", amAfterVariantOptOut.template.entry.designId)
    assertEquals(emptyMap(), amAfterVariantOptOut.experiments)

    // Opting out of a specific design ID also excludes it when selected via a variant-scoped arm.
    optOut = DesignOptOut(designs = setOf("am-header-winter"))
    planner.invalidate()
    val amAfterDesignOptOut = (planner.forAppData(TemplateQuery(contract.ref, caps, facts = mapOf("conference" to "androidmakers-2026")), data) as PlanResult.Ready).plan
    assertEquals("am-header", amAfterDesignOptOut.template.entry.designId)
    assertEquals(emptyMap(), amAfterDesignOptOut.experiments)
    // General conference still gets its winter header because only am-header-winter was dismissed.
    val generalStillWinter = (planner.forAppData(TemplateQuery(contract.ref, caps, facts = mapOf("conference" to "other")), data) as PlanResult.Ready).plan
    assertEquals("confetti-header-winter", generalStillWinter.template.entry.designId)

    // Conversely, opting out of a variant name also excludes a design-scoped arm pointing to a design of that variant.
    val designScopedSeason = manifest.copy(experiments = listOf(
      Experiment("winter_direct", listOf(Arm("on", 1, designs = mapOf(contract.ref to "am-header-winter"))), startEpochMs = 1_000, endEpochMs = 2_000),
    ))
    val directExp = Experiments({ designScopedSeason }, { ctx("u").copy(nowEpochMs = 1_500) }, optOut = { DesignOptOut(variants = setOf("winter")) })
    assertNull(directExp.designFor(contract.ref))
  }

  @Test fun seasonalThemeResolutionRespectsModeAudienceAndOptOut() = runTest {
    val halloweenLight = ee.schimke.livery.protocol.ThemePack(
      id = "halloween-light",
      title = "Halloween Light",
      mode = "light",
      group = "halloween",
      automatic = false,
      values = mapOf(
        ee.schimke.livery.protocol.ThemeRoles.PRIMARY to ee.schimke.livery.protocol.NamedValue.Color(0xFFFF6D00),
        ee.schimke.livery.protocol.ThemeRoles.SHAPE_MEDIUM to ee.schimke.livery.protocol.NamedValue.F(2f),
      ),
    )
    val halloweenDark = halloweenLight.copy(id = "halloween-dark", title = "Halloween Dark", mode = "dark")
    val defaultDark = ee.schimke.livery.protocol.ThemePack(
      id = "default-dark",
      title = "Default Dark",
      mode = "dark",
      automatic = true,
      values = mapOf(ee.schimke.livery.protocol.ThemeRoles.PRIMARY to ee.schimke.livery.protocol.NamedValue.Color(0xFF6750A4)),
    )
    val season = Experiment(
      id = "halloween_2026",
      arms = listOf(Arm("on", 1, theme = "halloween")),
      startEpochMs = 1_000,
      endEpochMs = 2_000,
    )
    val darkOnly = halloweenDark.copy(id = "spooky-dark-only", group = "spooky")
    val manifest = Manifest(
      catalog = "confetti",
      serial = 1,
      generatedAtEpochMs = 0,
      expiresAtEpochMs = 10_000,
      themes = listOf(halloweenLight, halloweenDark, defaultDark, darkOnly),
      experiments = listOf(season),
    )
    val repo = TemplateRepository(
      StaticSource("https://cdn.example/c"), { _, _ -> FetchResult.Failed(503, "down") }, FakeCrypto, TrustPolicy.AllowUnsigned,
      MemoryBlobStore(), MemoryKeyValueStore(), { 1_500 }, listOf(Fx.inApp),
      TemplateRepository.Bundled(manifest) { null },
    )

    // During Halloween season: themeFor() picks "halloween", resolving dark/light packs accordingly.
    var optOut = DesignOptOut.NONE
    val during = Experiments({ manifest }, { ctx("u").copy(nowEpochMs = 1_500) }, optOut = { optOut })
    val arm = during.themeFor()
    assertEquals(ThemeArm("halloween_2026", "on", "halloween"), arm)
    assertEquals("halloween-dark", repo.resolveTheme("dark", theme = arm?.theme)?.pack?.id)
    assertEquals("halloween-light", repo.resolveTheme("light", theme = arm?.theme)?.pack?.id)

    // Named theme resolution stays within the requested mode (never returns a dark pack for light mode).
    assertEquals("spooky-dark-only", repo.resolveTheme("dark", theme = "spooky")?.pack?.id)
    assertNull(repo.resolveTheme("light", theme = "spooky"))

    // Schedule boundary delays: before start -> wait until start; during -> wait until end; after -> null.
    val before = Experiments({ manifest }, { ctx("u").copy(nowEpochMs = 500) })
    assertEquals(500L, before.nextThemeChangeDelayMs())
    assertEquals(500L, during.nextThemeChangeDelayMs())

    // Opting out by theme name reverts to automatic theme (never picks automatic=false Halloween pack).
    optOut = DesignOptOut(themes = setOf("halloween"))
    assertNull(during.themeFor())
    assertEquals("default-dark", repo.resolveTheme("dark", theme = during.themeFor()?.theme)?.pack?.id)
    assertNull(repo.resolveTheme("light", theme = during.themeFor()?.theme))

    // Outside season: themeFor() and nextThemeChangeDelayMs() are null.
    val outside = Experiments({ manifest }, { ctx("u").copy(nowEpochMs = 3_000) })
    assertNull(outside.themeFor())
    assertNull(outside.nextThemeChangeDelayMs())
  }
}
