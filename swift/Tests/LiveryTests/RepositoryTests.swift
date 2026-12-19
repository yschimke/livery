import Foundation
import XCTest

@testable import Livery

/// The repository over a fake host: refresh, rollback refusal, install vs preview, offline bundled.
final class RepositoryTests: XCTestCase {
  struct Host: Fetcher {
    let files: [String: Data]
    func get(_ url: String, etag: String?) async -> FetchResult {
      files.first { url.hasSuffix($0.key) }.map { .ok($0.value, etag: nil) } ?? .failed(status: 404, message: "no \(url)")
    }
  }

  private func blob(_ s: String) -> Data { Data("rc:\(s)".utf8) }

  private func manifestJSON(serial: Int, experiments: String = "[]") -> (Data, [String: Data]) {
    let a = blob("a"), b = blob("b")
    let json = """
      {"catalog":"t","serial":\(serial),"generatedAtEpochMs":0,"expiresAtEpochMs":9000000000000,
       "contracts":[{"id":"c/tile","major":1,"inputs":{"name":{"type":"string","required":true}}}],
       "designs":[{"id":"builtin","contract":"c/tile@1","title":"Built-in","install":"Always"},
                  {"id":"skin","contract":"c/tile@1","title":"Skin","install":"OnRequest"}],
       "templates":[{"sha256":"\(Hashing.sha256Hex(a))","bytes":\(a.count),"designId":"builtin","contract":"c/tile@1","target":{"surface":"in-app","rcApiLevel":7}},
                    {"sha256":"\(Hashing.sha256Hex(b))","bytes":\(b.count),"designId":"skin","contract":"c/tile@1","target":{"surface":"in-app","rcApiLevel":7}}],
       "experiments":\(experiments)}
      """
    return (Data(json.utf8), ["blobs/\(Hashing.sha256Hex(a)).rc": a, "blobs/\(Hashing.sha256Hex(b)).rc": b])
  }

  private let caps = PlayerCapabilities(surface: Surfaces.inApp, maxRcApiLevel: 7, profiles: [])

  func testRefreshInstallPreviewAndRollback() async throws {
    let (m, blobs) = manifestJSON(serial: 5)
    var files = blobs
    files["manifest.json"] = m
    let store = MemoryBlobStore(), kv = MemoryKeyValueStore()
    let repo = TemplateRepository(source: StaticSource("https://cdn.example/c"), fetcher: Host(files: files), trust: .allowUnsigned,
      blobs: store, kv: kv, clock: { 1_000 }, targets: [caps])
    let r = await repo.refresh()
    XCTAssertEqual(r, .updated(serial: 5))
    let q = TemplateQuery(contract: "c/tile@1", caps: caps)
    let resolved = await repo.resolve(q)
    XCTAssertEqual(resolved?.entry.designId, "builtin")
    var chosen = q
    chosen.designId = "skin"
    let notInstalled = await repo.resolve(chosen)
    XCTAssertEqual(notInstalled?.entry.designId, "builtin", "a chosen skin not downloaded draws the built-in")
    let preview = await repo.preview("skin", q)
    XCTAssertEqual(preview?.entry.designId, "skin")
    let installedBefore = await repo.installedIds()
    XCTAssertFalse(installedBefore.contains("skin"))
    let installed = await repo.install("skin")
    XCTAssertTrue(installed)

    let (old, _) = manifestJSON(serial: 4)
    var oldFiles = blobs
    oldFiles["manifest.json"] = old
    let repo2 = TemplateRepository(source: StaticSource("https://cdn.example/c"), fetcher: Host(files: oldFiles), trust: .allowUnsigned,
      blobs: store, kv: kv, clock: { 1_000 }, targets: [caps])
    let rolled = await repo2.refresh(force: true)
    if case .failed(let reason) = rolled { XCTAssertTrue(reason.contains("rollback")) } else { XCTFail("rollback accepted: \(rolled)") }
  }

  actor MutableHost: Fetcher {
    var files: [String: Data]
    init(_ files: [String: Data]) { self.files = files }
    func replace(_ files: [String: Data]) { self.files = files }
    func get(_ url: String, etag: String?) async -> FetchResult {
      files.first { url.hasSuffix($0.key) }.map { .ok($0.value, etag: nil) } ?? .failed(status: 404, message: "missing")
    }
  }

  func testFailedReplacementPreservesPlayableCacheAndRollbackWatermark() async throws {
    let (original, blobs) = manifestJSON(serial: 5)
    let store = MemoryBlobStore(), kv = MemoryKeyValueStore()
    var files = blobs; files["manifest.json"] = original
    let host = MutableHost(files)
    let repo = TemplateRepository(source: StaticSource("https://cdn.example/c"), fetcher: host, trust: .allowUnsigned,
      blobs: store, kv: kv, clock: { 1_000 }, targets: [caps])
    let first = await repo.refresh()
    XCTAssertEqual(first, .updated(serial: 5))
    let q = TemplateQuery(contract: "c/tile@1", caps: caps)
    let oldHash = Hashing.sha256Hex(blob("a")), newHash = Hashing.sha256Hex(blob("b"))
    let (next, _) = manifestJSON(serial: 6)
    let replacement = Data(String(decoding: next, as: UTF8.self).replacingOccurrences(of: oldHash, with: newHash).utf8)
    files["manifest.json"] = replacement; files.removeValue(forKey: "blobs/\(newHash).rc")
    await host.replace(files)
    let failed = await repo.refresh(force: true)
    if case .failed = failed {} else { XCTFail("replacement with missing blobs activated") }
    let stillPlayable = await repo.resolve(q)
    XCTAssertEqual(stillPlayable?.entry.sha256, oldHash)
    files["manifest.json"] = original; await host.replace(files)
    let rollback = await repo.refresh(force: true)
    if case .failed(let reason) = rollback { XCTAssertTrue(reason.contains("rollback")) } else { XCTFail("rollback accepted") }
    files["manifest.json"] = replacement; files["blobs/\(newHash).rc"] = blob("b")
    await host.replace(files)
    let repaired = await repo.refresh(force: true)
    XCTAssertEqual(repaired, .updated(serial: 6))
    let latest = await repo.resolve(q)
    XCTAssertEqual(latest?.entry.sha256, newHash)
  }

  final class MutableClock: @unchecked Sendable {
    private let lock = NSLock()
    private var value: Int64 = 1_000
    func now() -> Int64 { lock.lock(); defer { lock.unlock() }; return value }
    func advance(_ milliseconds: Int64) { lock.lock(); defer { lock.unlock() }; value += milliseconds }
  }

  func testPendingReplacementRetriesBeforeTheOldTTLExpires() async throws {
    let (original, blobs) = manifestJSON(serial: 5)
    let clock = MutableClock()
    var files = blobs; files["manifest.json"] = original
    let host = MutableHost(files)
    let repo = TemplateRepository(source: StaticSource("https://cdn.example/c"), fetcher: host, trust: .allowUnsigned,
      blobs: MemoryBlobStore(), kv: MemoryKeyValueStore(), clock: { clock.now() }, targets: [caps])
    _ = await repo.refresh()
    let (next, _) = manifestJSON(serial: 6)
    let oldHash = Hashing.sha256Hex(blob("a")), newHash = Hashing.sha256Hex(blob("b"))
    files["manifest.json"] = Data(String(decoding: next, as: UTF8.self).replacingOccurrences(of: oldHash, with: newHash).utf8)
    files.removeValue(forKey: "blobs/\(newHash).rc")
    await host.replace(files)
    if case .failed = await repo.refresh(force: true) {} else { XCTFail("replacement activated") }
    clock.advance(60_001)
    files["blobs/\(newHash).rc"] = blob("b"); await host.replace(files)
    let retried = await repo.refresh()
    XCTAssertEqual(retried, .updated(serial: 6), "pending replacement must bypass the old TTL")
  }

  func testWithdrawalsReloadTheLatestPersistedSnapshot() async throws {
    let (original, blobs) = manifestJSON(serial: 5)
    let store = MemoryBlobStore(), kv = MemoryKeyValueStore()
    var files = blobs; files["manifest.json"] = original
    let host = MutableHost(files)
    func open() -> TemplateRepository {
      TemplateRepository(source: StaticSource("https://cdn.example/c"), fetcher: host, trust: .allowUnsigned,
        blobs: store, kv: kv, clock: { 1_000 }, targets: [caps])
    }
    let first = open()
    _ = await first.refresh()
    let second = open()
    let initial = await second.manifest()
    XCTAssertEqual(initial?.serial, 5)
    var latest = try JSONDecoder().decode(Manifest.self, from: original)
    latest.serial = 6
    files["manifest.json"] = try JSONEncoder().encode(latest); await host.replace(files)
    _ = await first.refresh(force: true)
    var next = latest
    next.serial = 7
    next.designs = next.designs.map { d in var d = d; if d.id == "skin" { d.revoked = true }; return d }
    next.templates = next.templates.map { t in var t = t; if t.designId == "builtin" { t.sha256 = "missing" }; return t }
    files["manifest.json"] = try JSONEncoder().encode(next); await host.replace(files)
    if case .failed = await second.refresh(force: true) {} else { XCTFail("incomplete replacement activated") }
    let saved = await open().manifest()
    XCTAssertEqual(saved?.serial, 6)
    XCTAssertEqual(saved?.design("skin")?.revoked, true)
  }

  func testWithdrawalsForContentAbsentFromTheActiveCatalogStillApplyToTheBundle() async throws {
    for revokeDesign in [false, true] {
      let (original, bundledBlobs) = manifestJSON(serial: 5)
      let bundledManifest = try JSONDecoder().decode(Manifest.self, from: original)
      var active = bundledManifest
      active.serial = 6
      if revokeDesign {
        active.designs = active.designs.filter { $0.id != "builtin" }.map { d in var d = d; d.install = .always; return d }
        active.templates = active.templates.filter { $0.designId != "builtin" }
      } else {
        active.templates = active.templates.map { t in var t = t; if t.designId == "builtin" { t.sha256 = Hashing.sha256Hex(blob("b")) }; return t }
      }
      var files = bundledBlobs; files["manifest.json"] = try JSONEncoder().encode(active)
      let host = MutableHost(files)
      let store = MemoryBlobStore(), kv = MemoryKeyValueStore()
      func open() -> TemplateRepository {
        TemplateRepository(source: StaticSource("https://cdn.example/c"), fetcher: host, trust: .allowUnsigned,
          blobs: store, kv: kv, clock: { 1_000 }, targets: [caps],
          bundled: .init(manifest: bundledManifest, read: { sha in bundledBlobs["blobs/\(sha).rc"] }))
      }
      let repo = open()
      _ = await repo.refresh()
      var next = active
      next.serial = 7
      next.templates = active.templates.map { t in var t = t; t.sha256 = "missing"; return t }
      if revokeDesign {
        var d = bundledManifest.design("builtin")!; d.revoked = true; next.designs.append(d)
      } else {
        next.templates += bundledManifest.templates.filter { $0.designId == "builtin" }.map { t in var t = t; t.revoked = true; return t }
      }
      files["manifest.json"] = try JSONEncoder().encode(next); await host.replace(files)
      if case .failed = await repo.refresh(force: true) {} else { XCTFail("incomplete replacement activated") }
      for hash in await store.keys() { await store.delete(hash) }
      for reader in [repo, open()] {
        let resolved = await reader.resolve(TemplateQuery(contract: "c/tile@1", caps: caps))
        XCTAssertNotEqual(resolved?.entry.sha256, Hashing.sha256Hex(blob("a")), "bundle-only withdrawal survives restart")
      }
    }
  }

  func testPendingReplacementWithdrawsDesignsAndTemplatesIncludingBundledFallback() async throws {
    for revokeDesign in [true, false] {
      let (original, blobs) = manifestJSON(serial: 5)
      let bundledManifest = try JSONDecoder().decode(Manifest.self, from: original)
      let store = MemoryBlobStore(), kv = MemoryKeyValueStore()
      var files = blobs; files["manifest.json"] = original
      let host = MutableHost(files)
      func open(at now: Int64 = 1_000) -> TemplateRepository {
        TemplateRepository(source: StaticSource("https://cdn.example/c"), fetcher: host, trust: .allowUnsigned,
          blobs: store, kv: kv, clock: { now }, targets: [caps],
          bundled: .init(manifest: bundledManifest, read: { sha in blobs["blobs/\(sha).rc"] }))
      }
      let repo = open()
      _ = await repo.refresh()
      var next = bundledManifest
      next.serial = 6
      next.designs = next.designs.map { d in
        var d = d
        if d.id == "builtin" { d.revoked = revokeDesign } else { d.install = .always }
        return d
      }
      next.templates = next.templates.map { t in var t = t; if t.designId == "builtin" { t.revoked = !revokeDesign }; return t }
      files["manifest.json"] = try JSONEncoder().encode(next)
      files.removeValue(forKey: "blobs/\(Hashing.sha256Hex(blob("b"))).rc")
      await host.replace(files)
      if case .failed = await repo.refresh(force: true) {} else { XCTFail("incomplete replacement activated") }
      for reader in [repo, open(), open(at: bundledManifest.expiresAtEpochMs + TemplateRepository.staleGraceMs + 1)] {
        let q = TemplateQuery(contract: "c/tile@1", caps: caps)
        let resolved = await reader.resolve(q)
        XCTAssertNil(resolved, "revoked content must not return through bundled fallback")
        let exact = await reader.ensure(TemplateRef(sha256: Hashing.sha256Hex(blob("a"))), q)
        XCTAssertNil(exact)
        if revokeDesign {
          let automatic = await reader.automaticallySelectable("builtin")
          XCTAssertFalse(automatic)
        }
      }
    }
  }

  func testPlannerBindsAndRefusesBadData() async throws {
    let (m, blobs) = manifestJSON(serial: 1)
    var files = blobs
    files["manifest.json"] = m
    let repo = TemplateRepository(source: StaticSource("https://cdn.example/c"), fetcher: Host(files: files), trust: .allowUnsigned,
      blobs: MemoryBlobStore(), kv: MemoryKeyValueStore(), clock: { 1_000 }, targets: [caps])
    _ = await repo.refresh()
    let planner = SlotPlanner(repository: repo)
    let q = TemplateQuery(contract: "c/tile@1", caps: caps)
    if case .ready(let plan) = await planner.forAppData(q, data: ["name": .string("Kitchen")]) {
      XCTAssertEqual(plan.bindings.values["name"], .string("Kitchen"))
    } else { XCTFail("not ready") }
    if case .ready = await planner.forAppData(q, data: ["typo": .int(1)]) { XCTFail("bad data accepted") }
  }

  func testEachDecisionInASlotIsItsOwnRenderedItem() async throws {
    let (m, blobs) = manifestJSON(serial: 1)
    var files = blobs
    files["manifest.json"] = m
    let repo = TemplateRepository(source: StaticSource("https://cdn.example/c"), fetcher: Host(files: files), trust: .allowUnsigned,
      blobs: MemoryBlobStore(), kv: MemoryKeyValueStore(), clock: { 1_000 }, targets: [caps])
    _ = await repo.refresh()
    let planner = SlotPlanner(repository: repo)
    let q = TemplateQuery(contract: "c/tile@1", caps: caps)
    func plan(_ id: String) async -> RenderPlan? {
      let d = Decision(placement: "home.top", decisionId: id, template: TemplateRef(designId: "builtin"), data: ["name": .string("Ad")])
      if case .ready(let p) = await planner.forDecision(q, d) { return p }
      return nil
    }
    let first = await plan("d1"), again = await plan("d1"), second = await plan("d2")
    XCTAssertNotNil(first)
    XCTAssertEqual(first?.renderIdentity, again?.renderIdentity, "the same item keeps its identity across renders")
    XCTAssertNotEqual(first?.renderIdentity, second?.renderIdentity, "a new decision in the slot is a new item")
  }

  struct Fixed: ExperimentAssigner {
    let arm: String
    func assign(_ experiment: Experiment, context: DecisionContext) async -> String? { arm }
  }

  final class Log: @unchecked Sendable {
    private let lock = NSLock()
    private var all: [TemplateEvent] = []
    func add(_ e: TemplateEvent) { lock.lock(); all.append(e); lock.unlock() }
    var exposures: [TemplateEvent] { lock.lock(); defer { lock.unlock() }; return all.filter { $0.type == .exposure } }
    var events: [TemplateEvent] { lock.lock(); defer { lock.unlock() }; return all }
  }

  func testDesignArmsIncludingTheControl() async throws {
    let (m, blobs) = manifestJSON(serial: 1, experiments: """
      [{"id":"tile_look","arms":[{"id":"control"},{"id":"skin","designs":{"c/tile@1":"skin"}}]}]
      """)
    var files = blobs
    files["manifest.json"] = m
    let repo = TemplateRepository(source: StaticSource("https://cdn.example/c"), fetcher: Host(files: files), trust: .allowUnsigned,
      blobs: MemoryBlobStore(), kv: MemoryKeyValueStore(), clock: { 1_000 }, targets: [caps])
    _ = await repo.refresh()
    let q = TemplateQuery(contract: "c/tile@1", caps: caps)
    let data: [String: JSONValue] = ["name": .string("Hall")]
    func plan(_ arm: String, _ log: Log = Log()) async -> (RenderPlan?, Experiments) {
      let e = Experiments(manifest: { await repo.manifest() },
        context: { DecisionContext(nowEpochMs: 1_000, locale: "en", appVersion: 1, bucketingId: "u") },
        assigner: Fixed(arm: arm), events: { log.add($0) })
      if case .ready(let p) = await SlotPlanner(repository: repo, events: e.sink, experiments: e).forAppData(q, data: data) { return (p, e) }
      return (nil, e)
    }

    // The skin is OnRequest and not installed: its arm draws the built-in, untagged.
    let (notInstalled, _) = await plan("skin")
    XCTAssertEqual(notInstalled?.template.entry.designId, "builtin")
    XCTAssertEqual(notInstalled?.experiments, [:])

    // The control picks no design: the built-in, tagged, and exposed once when it draws.
    let log = Log()
    let (control, e) = await plan("control", log)
    XCTAssertEqual(control?.template.entry.designId, "builtin")
    XCTAssertEqual(control?.experiments, ["tile_look": "control"])
    XCTAssertTrue(log.exposures.isEmpty, "planning isn't seeing")
    let impression = TemplateEvent(type: .impression, atEpochMs: 1_000, designId: "builtin", experiments: control?.experiments ?? [:])
    e.sink(impression)
    e.sink(impression)
    XCTAssertEqual(log.exposures.map(\.experiments), [["tile_look": "control"]])

    // Installed, the skin's arm draws it, tagged.
    let installed = await repo.install("skin")
    XCTAssertTrue(installed)
    let (skin, _) = await plan("skin")
    XCTAssertEqual(skin?.template.entry.designId, "skin")
    XCTAssertEqual(skin?.experiments, ["tile_look": "skin"])
  }

  func testTrackActionsNeedNoHandlerAndEventsCarryOnlyDeclaredArguments() async throws {
    let json = """
      {"id":"c/card","major":1,"actions":{"expand":{"kind":"track","args":{"section":{"type":"string"}}},"open":{"kind":"navigate"}}}
      """
    let contract = try JSONDecoder().decode(Contract.self, from: Data(json.utf8))
    let entry = try JSONDecoder().decode(TemplateEntry.self, from: Data("""
      {"sha256":"ab","bytes":1,"designId":"card","contract":"c/card@1","target":{"surface":"in-app","rcApiLevel":7}}
      """.utf8))
    let plan = RenderPlan(template: LoadedTemplate(entry: entry, design: nil, bytes: Data(), origin: .fresh, contract: contract, assets: []),
      contract: contract, bindings: Bindings(), decision: nil, feedItem: nil, experiments: ["look": "b"])
    let log = Log()
    let router = ActionRouter(handlers: [:], urlAllowed: { _ in false }, events: { log.add($0) }, clock: { 5 })
    await router.dispatch(plan, "expand", ["section": "specs", "note": "free text"])
    await router.dispatch(plan, "open", [:])
    XCTAssertEqual(log.events.map(\.type), [.action, .error])
    XCTAssertEqual(log.events.first?.args, ["section": "specs"])
    XCTAssertEqual(log.events.first?.experiments, ["look": "b"])
    XCTAssertEqual(log.events.last?.detail, "no handler for navigate")
    XCTAssertEqual(plan.slotTag, "livery:c/card@1:card")
  }

  func testScreensOpenFromADecisionOneLevelDeep() async throws {
    let card = blob("card"), full = blob("full")
    let json = """
      {"catalog":"t","serial":1,"generatedAtEpochMs":0,"expiresAtEpochMs":9000000000000,
       "contracts":[{"id":"c/card","major":1,"actions":{"details":{"kind":"present","placement":"promo.details"},"close":{"kind":"dismiss"}}},
                    {"id":"c/details","major":1,"inputs":{"title":{"type":"string"}},"actions":{"more":{"kind":"present","placement":"promo.details"},"close":{"kind":"dismiss"}}}],
       "designs":[{"id":"card","contract":"c/card@1","title":"Card","install":"Always"},
                  {"id":"details","contract":"c/details@1","title":"Details","install":"Always"}],
       "templates":[{"sha256":"\(Hashing.sha256Hex(card))","bytes":\(card.count),"designId":"card","contract":"c/card@1","target":{"surface":"in-app","rcApiLevel":7}},
                    {"sha256":"\(Hashing.sha256Hex(full))","bytes":\(full.count),"designId":"details","contract":"c/details@1","target":{"surface":"in-app","rcApiLevel":7,"container":"screen:fullscreen"}}]}
      """
    let files = ["manifest.json": Data(json.utf8), "blobs/\(Hashing.sha256Hex(card)).rc": card, "blobs/\(Hashing.sha256Hex(full)).rc": full]
    let placements = [ScreenPlacement(placement: "promo.details", contract: "c/details@1", allows: [.fullscreen])]
    // Screens open only from what is on the device, so the repository prefetches for their targets too.
    let repo = TemplateRepository(source: StaticSource("https://cdn.example/c"), fetcher: Host(files: files), trust: .allowUnsigned,
      blobs: MemoryBlobStore(), kv: MemoryKeyValueStore(), clock: { 1_000 }, targets: [caps] + LiveryScreens.targets(placements) { _ in self.caps })
    _ = await repo.refresh()
    let log = Log()
    let planner = SlotPlanner(repository: repo, events: { log.add($0) }, clock: { 1_000 })
    let screens = LiveryScreens(planner: planner, placements: placements,
      caps: { _ in self.caps }, context: { DecisionContext(nowEpochMs: 1_000, locale: "en", appVersion: 1, bucketingId: "u") },
      decide: { _, _ in nil }, appData: { _, _ in ["title": .string("More")] })
    let ad = Decision(placement: "home.top", decisionId: "d1", template: TemplateRef(designId: "card"),
      screens: ["details": Screen(template: TemplateRef(designId: "details"), data: ["title": .string("Sale")])])
    guard case .ready(let slot) = await planner.forDecision(TemplateQuery(contract: "c/card@1", caps: caps), ad) else { return XCTFail("no slot") }

    let opened = await screens.present(slot, "details", [:])
    XCTAssertTrue(opened)
    XCTAssertEqual(screens.stack.first?.plan.decision?.decisionId, "d1>details")
    XCTAssertEqual(screens.stack.first?.presentation, .fullscreen)
    let second = await screens.present(screens.stack[0].plan, "more", [:])
    XCTAssertTrue(second, "one level more")
    let third = await screens.present(screens.stack[1].plan, "more", [:])
    XCTAssertFalse(third, "no deeper")
    XCTAssertEqual(log.events.last?.detail, "a screen opened from a screen can't open another")

    // The two screens draw the same template from the same app data: alike in content, yet each
    // screen's actions are its own.
    XCTAssertEqual(screens.stack[0].plan.template.entry.sha256, screens.stack[1].plan.template.entry.sha256)
    XCTAssertEqual(screens.screen(of: screens.stack[1].plan)?.depth, 2)
    let router = ActionRouter(handlers: screens.handlers(), urlAllowed: { _ in false }, events: { log.add($0) })
    await router.dispatch(screens.stack[1].plan, "close", [:])
    XCTAssertEqual(screens.stack.count, 1, "the top screen's close closes only it")
    await router.dispatch(screens.stack[0].plan, "close", [:])
    XCTAssertTrue(screens.stack.isEmpty)
    XCTAssertEqual(log.events.filter { $0.type == .dismiss }.map(\.detail), ["action", "action"])
  }

  func testActionArguments() {
    XCTAssertEqual(ActionRouter.arguments(fromText: nil), [:])
    XCTAssertEqual(ActionRouter.arguments(fromText: #"{"route":"/premium"}"#), ["route": "/premium"])
    XCTAssertEqual(ActionRouter.arguments(fromText: "/a"), ["value": "/a"])
    XCTAssertNil(ActionRouter.arguments(fromText: #"{"nested":{"a":1}}"#))
  }

  func testCatalogChannelBindingBundledSerialFloorAndExpiredRefresh() async throws {
    let (original, blobs) = manifestJSON(serial: 10)
    let bundledManifest = try JSONDecoder().decode(Manifest.self, from: original)
    let store = MemoryBlobStore(), kv = MemoryKeyValueStore()
    var files = blobs; files["manifest.json"] = original
    let host = MutableHost(files)
    let clock = MutableClock()
    let repo = TemplateRepository(
      source: StaticSource("https://cdn.example/c"), fetcher: host, trust: .allowUnsigned,
      blobs: store, kv: kv, clock: { clock.now() }, targets: [caps],
      bundled: .init(manifest: bundledManifest, read: { sha in blobs["blobs/\(sha).rc"] })
    )

    // Bundled serial floor: serial 9 < bundled serial 10 is rejected on fresh install.
    var lower = bundledManifest; lower.serial = 9
    files["manifest.json"] = try JSONEncoder().encode(lower); await host.replace(files)
    if case .failed(let reason) = await repo.refresh(force: true) {
      XCTAssertTrue(reason.contains("rollback"), reason)
    } else { XCTFail("downgrade below bundled serial accepted") }

    // Catalog mismatch against bundled is rejected.
    var wrongCatalog = bundledManifest; wrongCatalog.serial = 11; wrongCatalog.catalog = "other"
    files["manifest.json"] = try JSONEncoder().encode(wrongCatalog); await host.replace(files)
    if case .failed(let reason) = await repo.refresh(force: true) {
      XCTAssertTrue(reason.contains("catalog/channel"), reason)
    } else { XCTFail("catalog mismatch accepted") }

    // Channel mismatch against bundled is rejected.
    var wrongChannel = bundledManifest; wrongChannel.serial = 11; wrongChannel.channel = "staging"
    files["manifest.json"] = try JSONEncoder().encode(wrongChannel); await host.replace(files)
    if case .failed(let reason) = await repo.refresh(force: true) {
      XCTAssertTrue(reason.contains("catalog/channel"), reason)
    } else { XCTFail("channel mismatch accepted") }

    // Already-expired manifest is rejected on refresh.
    var expired = bundledManifest; expired.serial = 11; expired.expiresAtEpochMs = 1_000
    files["manifest.json"] = try JSONEncoder().encode(expired); await host.replace(files)
    if case .failed(let reason) = await repo.refresh(force: true) {
      XCTAssertTrue(reason.contains("expired"), reason)
    } else { XCTFail("already-expired manifest accepted") }

    // Matching catalog/channel, >= bundled serial, and unexpired succeeds.
    var good = bundledManifest; good.serial = 11; good.expiresAtEpochMs = 5_000
    files["manifest.json"] = try JSONEncoder().encode(good); await host.replace(files)
    let ok = await repo.refresh(force: true)
    XCTAssertEqual(ok, .updated(serial: 11))

    // Stale cache still plays after expiry, while an already-expired replacement is refused.
    clock.advance(5_000) // now == 6_000 > 5_000
    let stale = await repo.resolve(TemplateQuery(contract: "c/tile@1", caps: caps))
    XCTAssertEqual(stale?.origin, .stale)
    var expiredReplacement = good; expiredReplacement.serial = 12; expiredReplacement.expiresAtEpochMs = 6_000
    files["manifest.json"] = try JSONEncoder().encode(expiredReplacement); await host.replace(files)
    if case .failed(let reason) = await repo.refresh(force: true) {
      XCTAssertTrue(reason.contains("expired"), reason)
    } else { XCTFail("expired replacement accepted") }
    let stillSerial = await repo.manifest()?.serial
    XCTAssertEqual(stillSerial, 11)
  }

  func testRevocationDoesNotCrossContractsOnIdCollision() async throws {
    let (original, blobs) = manifestJSON(serial: 5)
    let bundledManifest = try JSONDecoder().decode(Manifest.self, from: original)
    let revocationJSON = """
      {"catalog":"t","serial":6,"generatedAtEpochMs":0,"expiresAtEpochMs":9000000000000,
       "designs":[{"id":"builtin","contract":"ads/banner@1","title":"Ad","revoked":true,"install":"Always"}],
       "templates":[]}
      """
    var files = blobs; files["manifest.json"] = Data(revocationJSON.utf8)
    let repo = TemplateRepository(
      source: StaticSource("https://cdn.example/c"), fetcher: Host(files: files), trust: .allowUnsigned,
      blobs: MemoryBlobStore(), kv: MemoryKeyValueStore(), clock: { 1_000 }, targets: [caps],
      bundled: .init(manifest: bundledManifest, read: { sha in blobs["blobs/\(sha).rc"] })
    )
    let updated = await repo.refresh()
    XCTAssertEqual(updated, .updated(serial: 6))
    let resolved = await repo.resolve(TemplateQuery(contract: "c/tile@1", caps: caps))
    XCTAssertNotNil(resolved, "revoking ads/banner@1 builtin must not revoke c/tile@1 builtin")
  }

  func testFileBlobStoreRejectsInvalidKeys() async throws {
    let root = FileManager.default.temporaryDirectory.appendingPathComponent("livery-blob-test-\(UUID().uuidString)")
    let dir = root.appendingPathComponent("blobs")
    defer { try? FileManager.default.removeItem(at: root) }
    let store = FileBlobStore(directory: dir)
    let payload = Data("secret".utf8)
    let validSha = Hashing.sha256Hex(payload)

    // Invalid keys must be ignored on put/delete and return nil on get.
    let badKeys = ["../escape", "sub/dir", "short", String(repeating: "A", count: 64), String(repeating: "g", count: 64)]
    for bad in badKeys {
      await store.put(bad, payload)
      let got = await store.get(bad)
      XCTAssertNil(got, "invalid key \(bad) must not be read")
      await store.delete(bad)
    }
    XCTAssertFalse(FileManager.default.fileExists(atPath: root.appendingPathComponent("escape.rc").path))

    // Valid 64-char lowercase hex sha256 works normally.
    await store.put(validSha, payload)
    let roundTrip = await store.get(validSha)
    XCTAssertEqual(roundTrip, payload)
    await store.delete(validSha)
    let deleted = await store.get(validSha)
    XCTAssertNil(deleted)
  }
}
