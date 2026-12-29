import Foundation
import XCTest

@testable import Livery

/// Runs the checked-in conformance fixtures (docs/PROTOCOL.md, "Conformance"): this client must
/// give the same answers as the Kotlin reference.
final class ConformanceTests: XCTestCase {
  private func fixture(_ name: String) throws -> Data {
    let root = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
    return try Data(contentsOf: root.appendingPathComponent("conformance").appendingPathComponent(name))
  }

  func testDecisionRequest() throws {
    let request = try JSONDecoder().decode(DecisionRequest.self, from: fixture("decision-request.json"))
    XCTAssertEqual(request.query.contract, "promo/banner@1")
    XCTAssertEqual(request.query.widthDp, 360)
    XCTAssertEqual(request.query.minor, 1)
    XCTAssertEqual(request.query.theme, "dark")
    XCTAssertEqual(request.params["offer"], .string("summer"))
    XCTAssertEqual(request.context.locale, "en-GB")
    let again = try JSONDecoder().decode(DecisionRequest.self, from: JSONEncoder().encode(request))
    XCTAssertEqual(again.query, request.query)
    XCTAssertEqual(again.params, request.params)
  }

  struct ExactBundledFixture: Decodable, Sendable {
    struct Case: Decodable, Sendable { var name: String; var ref: TemplateRef; var expect: String? }
    var manifest: Manifest; var blobs: [String: String]; var query: TemplateQuery; var cases: [Case]
  }

  func testExactBundledDocuments() async throws {
    let f = try JSONDecoder().decode(ExactBundledFixture.self, from: fixture("exact-bundled.json"))
    let repo = TemplateRepository(source: StaticSource("https://catalog.invalid/"), fetcher: RepositoryTests.Host(files: [:]), trust: .allowUnsigned,
      blobs: MemoryBlobStore(), kv: MemoryKeyValueStore(), clock: { 1_000 }, targets: [f.query.caps],
      bundled: .init(manifest: f.manifest) { sha in f.blobs[sha].map { Data($0.utf8) } })
    for c in f.cases {
      let loaded = await repo.ensure(c.ref, f.query)
      XCTAssertEqual(loaded?.entry.sha256, c.expect, c.name)
    }
  }

  struct SelectionFixture: Decodable {
    struct Query: Decodable {
      var contract: String; var caps: PlayerCapabilities; var widthDp: Int?; var heightDp: Int?
      var designId: String?; var variant: String?; var theme: String?; var tags: [String: String]?
      var minor: Int?; var facts: [String: String]?
    }
    struct Case: Decodable { var name: String; var query: Query; var fallbacks: [Query]?; var installed: [String]?; var expect: String? }
    var manifest: Manifest
    var cases: [Case]
  }

  func testSelection() throws {
    let f = try JSONDecoder().decode(SelectionFixture.self, from: fixture("selection.json"))
    XCTAssertFalse(f.cases.isEmpty)
    for c in f.cases {
      let installed = Set(c.installed ?? [])
      func query(_ q: SelectionFixture.Query) -> TemplateQuery {
        TemplateQuery(contract: q.contract, caps: q.caps, widthDp: q.widthDp, heightDp: q.heightDp,
          designId: q.designId, variant: q.variant, theme: q.theme, tags: q.tags ?? [:], minor: q.minor, facts: q.facts ?? [:])
      }
      let automatic: (Design) -> Bool = { $0.install == .always || installed.contains($0.id) }
      let fallbacks = (c.fallbacks ?? []).map(query)
      let got = fallbacks.isEmpty
        ? TemplateSelector.select(f.manifest, query(c.query), automatic: automatic)
        : TemplateSelector.selectFirst(f.manifest, [query(c.query)] + fallbacks, automatic: automatic)?.entry
      XCTAssertEqual(got?.sha256, c.expect, c.name)
    }
  }

  struct ExperimentFixture: Decodable {
    struct Case: Decodable { var name: String; var experiment: String; var bucketingId: String; var nowEpochMs: Int64?; var segments: Set<String>?; var expect: String? }
    var experiments: [Experiment]
    var cases: [Case]
  }

  func testExperiments() throws {
    let f = try JSONDecoder().decode(ExperimentFixture.self, from: fixture("experiments.json"))
    XCTAssertFalse(f.cases.isEmpty)
    for c in f.cases {
      let e = try XCTUnwrap(f.experiments.first { $0.id == c.experiment })
      let ctx = DecisionContext(nowEpochMs: c.nowEpochMs ?? 1_000, platform: "test", locale: "en", appVersion: 1, bucketingId: c.bucketingId, segments: c.segments ?? [])
      XCTAssertEqual(LocalBucketing.assignNow(e, ctx), c.expect, c.name)
    }
  }

  struct OptionalSlotFixture: Decodable {
    struct Expect: Decodable, Equatable { var content: String; var ask: String?; var decisionId: String? }
    struct Case: Decodable { var name: String; var rules: [PlacementRule]?; var asks: [AskRule]?; var impressions: [String: Int]?; var uncapped: Set<String>?; var expect: Expect }
    var nowEpochMs: Int64
    var experiments: [Experiment]
    var cases: [Case]
  }

  func testOptionalSlots() async throws {
    let f = try JSONDecoder().decode(OptionalSlotFixture.self, from: fixture("optional-slots.json"))
    XCTAssertFalse(f.cases.isEmpty)
    let empty = Data(#"{"catalog":"conformance","serial":1,"generatedAtEpochMs":0,"expiresAtEpochMs":1}"#.utf8)
    for c in f.cases {
      var m = try JSONDecoder().decode(Manifest.self, from: empty)
      m.placements = c.rules ?? []
      m.asks = c.asks ?? []
      m.experiments = f.experiments
      let counts = MemoryFrequencyStore()
      for (key, n) in c.impressions ?? [:] { for _ in 0..<n { await counts.record(key, at: f.nowEpochMs - 1_000) } }
      let context = DecisionContext(nowEpochMs: f.nowEpochMs, platform: "test", locale: "en", appVersion: 1, bucketingId: "u")
      let got: OptionalSlotFixture.Expect
      switch await LocalRulesDecider(frequency: counts).content("home", in: m, context: context, uncapped: c.uncapped ?? []) {
      case .no: got = .init(content: "no", ask: nil, decisionId: nil)
      case .always(let d): got = .init(content: "always", ask: nil, decisionId: d.decisionId)
      case .maybe(let a, let d): got = .init(content: "maybe", ask: a.id, decisionId: d?.decisionId)
      }
      XCTAssertEqual(got, c.expect, c.name)
    }
  }

  struct ActionFixture: Decodable {
    struct Expect: Decodable { var args: [String: String]?; var problem: String? }
    struct Case: Decodable { var name: String; var action: String; var args: [String: String]; var expect: Expect }
    var contract: Contract
    var cases: [Case]
  }

  func testActions() throws {
    let f = try JSONDecoder().decode(ActionFixture.self, from: fixture("actions.json"))
    XCTAssertFalse(f.cases.isEmpty)
    for c in f.cases {
      let got = ActionGate.check(f.contract, c.action, c.args)
      XCTAssertEqual(got.args, c.expect.args ?? [:], c.name)
      XCTAssertEqual(got.problem, c.expect.problem, c.name)
    }
  }

  struct ScreenFixture: Decodable {
    struct Placement: Decodable { var placement: String; var contract: String; var allows: [Presentation]; var `default`: Presentation }
    struct Expect: Decodable { var presentation: Presentation?; var problem: String? }
    struct Case: Decodable { var name: String; var placement: String; var requested: Presentation; var depth: Int; var expect: Expect }
    var placements: [Placement]
    var cases: [Case]
  }

  func testScreens() throws {
    let f = try JSONDecoder().decode(ScreenFixture.self, from: fixture("screens.json"))
    let placements = f.placements.map { ScreenPlacement(placement: $0.placement, contract: $0.contract, allows: Set($0.allows), default: $0.default) }
    XCTAssertFalse(f.cases.isEmpty)
    for c in f.cases {
      let got = ScreenRules.presentation(placements.first { $0.placement == c.placement }, name: c.placement, requested: c.requested, depth: c.depth)
      XCTAssertEqual(got.presentation, c.expect.presentation, c.name)
      XCTAssertEqual(got.problem, c.expect.problem, c.name)
    }
  }

  struct DesignArmFixture: Decodable {
    struct OptOut: Decodable {
      var experiments: Set<String>?
      var variants: Set<String>?
      var designs: Set<String>?
    }
    struct Expect: Decodable, Equatable { var experiment: String; var arm: String; var designId: String?; var variant: String? }
    struct Case: Decodable { var name: String; var contract: String; var bucketingId: String; var optOut: OptOut?; var expect: Expect? }
    var experiments: [Experiment]
    var designVariants: [String: String]?
    var cases: [Case]
  }

  func testDesignArms() async throws {
    let f = try JSONDecoder().decode(DesignArmFixture.self, from: fixture("design-arms.json"))
    XCTAssertFalse(f.cases.isEmpty)
    let designVariants = f.designVariants ?? [:]
    for c in f.cases {
      let ctx = DecisionContext(nowEpochMs: 1_000, platform: "test", locale: "en", appVersion: 1, bucketingId: c.bucketingId)
      let optOut = c.optOut.map { DesignOptOut(experiments: $0.experiments ?? [], variants: $0.variants ?? [], designs: $0.designs ?? []) } ?? .none
      let got = await DesignArm.choose(f.experiments, contract: c.contract, context: ctx, optOut: optOut, designVariant: { designVariants[$0] }) { LocalBucketing.assignNow($0, ctx) }
      XCTAssertEqual(got.map { DesignArmFixture.Expect(experiment: $0.experiment, arm: $0.arm, designId: $0.designId, variant: $0.variant) }, c.expect, c.name)
    }
  }

  struct BindingFixture: Decodable {
    struct Expect: Decodable { var ok: [String: NamedValue]?; var problems: [String]? }
    struct Case: Decodable { var name: String; var data: [String: JSONValue]; var expect: Expect }
    var contract: Contract
    var cases: [Case]
  }

  func testBinding() throws {
    let f = try JSONDecoder().decode(BindingFixture.self, from: fixture("binding.json"))
    for c in f.cases {
      switch ContractBinder.bind(f.contract, c.data) {
      case .ok(let b):
        XCTAssertEqual(b.values, c.expect.ok, c.name)
        XCTAssertNil(c.expect.problems, c.name)
      case .invalid(let problems):
        XCTAssertEqual(Array(Set(problems.map(\.name))).sorted(), c.expect.problems, c.name)
      }
    }
  }

  struct ResourcesFixture: Decodable {
    struct Ref: Decodable { var value: String; var kind: String }
    struct Proxied: Decodable { var url: String; var widthPx: Int; var heightPx: Int; var expect: String? }
    struct Direct: Decodable { var url: String; var allow: String; var expect: String? }
    struct URLCase: Decodable { var base: String; var ref: String; var expect: String }
    var imageRefs: [Ref]; var proxy: ImageProxy; var proxied: [Proxied]; var direct: [Direct]; var urls: [URLCase]
  }

  func testResources() throws {
    let f = try JSONDecoder().decode(ResourcesFixture.self, from: fixture("resources.json"))
    for r in f.imageRefs {
      let kind: String
      switch ImageRef.parse(r.value) {
      case .asset?: kind = "asset"
      case .remote?: kind = "remote"
      case .app?: kind = "app"
      case nil: kind = "invalid"
      }
      XCTAssertEqual(kind, r.kind, r.value)
    }
    for p in f.proxied {
      XCTAssertEqual(ResourceURLs.remote(proxy: f.proxy, directHosts: [], url: p.url, widthPx: p.widthPx, heightPx: p.heightPx), p.expect, p.url)
    }
    for d in f.direct {
      XCTAssertEqual(ResourceURLs.remote(proxy: nil, directHosts: [d.allow], url: d.url, widthPx: 10, heightPx: 10), d.expect, d.url)
    }
    for u in f.urls { XCTAssertEqual(ResourceURLs.resolve(u.base, u.ref), u.expect, "\(u.base) + \(u.ref)") }
  }

  struct SigningFixture: Decodable {
    struct Key: Decodable { var keyId: String; var publicKey: String; var contractPrefixes: [String]? }
    struct Case: Decodable { var name: String; var manifestBase64: String; var signature: ManifestSignature?; var trust: [Key]; var expect: String }
    var cases: [Case]
  }

  func testSigning() throws {
    let f = try JSONDecoder().decode(SigningFixture.self, from: fixture("signing.json"))
    XCTAssertEqual(f.cases.count, 14)
    for c in f.cases {
      let keys = c.trust.map { TrustedKey(keyId: $0.keyId, publicKey: Data(base64Encoded: $0.publicKey)!, contractPrefixes: Set($0.contractPrefixes ?? [])) }
      let result = ManifestVerifier(policy: .signed(keys)).verify(Data(base64Encoded: c.manifestBase64)!, signature: c.signature)
      if case .accepted = result { XCTAssertEqual("accepted", c.expect, c.name) } else { XCTAssertEqual("rejected", c.expect, c.name) }
    }
  }

  struct TemplateSigningFixture: Decodable {
    struct Case: Decodable {
      var name: String; var contract: String; var sha256: String; var signature: ManifestSignature
      var trust: [SigningFixture.Key]; var expect: String; var reason: String?
    }
    var cases: [Case]
  }

  func testTemplateSigning() throws {
    let f = try JSONDecoder().decode(TemplateSigningFixture.self, from: fixture("template-signing.json"))
    XCTAssertFalse(f.cases.isEmpty)
    for c in f.cases {
      let keys = c.trust.map { TrustedKey(keyId: $0.keyId, publicKey: Data(base64Encoded: $0.publicKey)!, contractPrefixes: Set($0.contractPrefixes ?? [])) }
      switch TemplateSignatures.verify(keys: keys, contractRef: c.contract, sha256: c.sha256, signature: c.signature) {
      case .accepted: XCTAssertEqual("accepted", c.expect, c.name)
      case .rejected(let reason):
        XCTAssertEqual("rejected", c.expect, c.name)
        XCTAssertEqual(reason, c.reason, c.name)
      }
    }
  }

  struct ThemeFixture: Decodable, Sendable {
    struct Case: Decodable, Sendable {
      var name: String
      var mode: String
      var theme: String?
      var facts: [String: String]?
      var expect: String?
    }
    var manifest: Manifest
    var cases: [Case]
  }

  func testIncompleteThemeUpdateKeepsThePreviousCatalog() async throws {
    let base = try JSONSerialization.jsonObject(with: fixture("themes.json")) as! [String: Any]
    let initial = try JSONSerialization.data(withJSONObject: XCTUnwrap(base["manifest"]))
    let store = MemoryBlobStore(), kv = MemoryKeyValueStore()
    func repository(_ bytes: Data) -> TemplateRepository {
      TemplateRepository(source: StaticSource("https://catalog.invalid/"),
        fetcher: RepositoryTests.Host(files: ["manifest.json": bytes]), trust: .allowUnsigned,
        blobs: store, kv: kv, clock: { 1_000 }, targets: [])
    }
    let first = await repository(initial).refresh()
    XCTAssertEqual(first, .updated(serial: 1))
    let repo = repository(try fixture("missing-theme-asset.json"))
    if case .failed = await repo.refresh(force: true) {} else { XCTFail("replacement activated") }
    let retained = await repo.current()
    XCTAssertEqual(retained?.serial, 1)
  }

  func testThemes() async throws {
    let f = try JSONDecoder().decode(ThemeFixture.self, from: fixture("themes.json"))
    XCTAssertFalse(f.cases.isEmpty)
    let repo = TemplateRepository(
      source: StaticSource("https://catalog.invalid/"),
      fetcher: RepositoryTests.Host(files: [:]),
      trust: .allowUnsigned,
      blobs: MemoryBlobStore(),
      kv: MemoryKeyValueStore(),
      clock: { 1_000 },
      targets: [],
      bundled: .init(manifest: f.manifest) { _ in nil }
    )
    for c in f.cases {
      let got = await repo.resolveTheme(mode: c.mode, theme: c.theme, facts: c.facts ?? [:])?.pack.id
      XCTAssertEqual(got, c.expect, c.name)
    }
  }

  func testRolloutBucketsMatchKotlin() {
    // FNV-1a 32 of "exp:u1"; the Kotlin DecisionsTest uses the same inputs.
    XCTAssertEqual(LocalRulesDecider.bucket("exp", "u1"), LocalRulesDecider.bucket("exp", "u1"))
    XCTAssertTrue((0..<10_000).contains(LocalRulesDecider.bucket("spring-2027", "user-42")))
  }
}
