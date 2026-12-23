#if os(macOS)
  import A2UICore
  import AppKit
  import BasicCatalogSwiftUI
  import Livery
  import LiveryUI
  import OrderedJSON
  import SwiftUI
  import XCTest

  @testable import LiveryA2UI

  /// Livery components in A2UI's real renderer, in a window, with a player that records what it is
  /// given (rc-swift's needs UIKit): messages in, plans, taps and writes out.
  @MainActor
  final class SurfaceTests: XCTestCase {
    private let agent = Agent()
    private let player = Recorder()
    private var window: NSWindow!
    private var processor: MessageProcessor!
    private var surface: SurfaceViewModel!

    private let banner = #""id": "root", "component": "PromoBanner", "headline": {"path": "/title"}, "cta": "Go""#

    func testADataChangeReachesTheSameDocument() async throws {
      try await show(#"{"title": "One"}"#, banner)
      try await until { self.player.input?.values["headline"] == .text("One") }
      XCTAssertEqual(player.input?.values["theme.primary"], .color(0xFF67_50A4))
      update("/title", #""Two""#)
      try await until { self.player.input?.values["headline"] == .text("Two") }
      XCTAssertEqual(player.appearances, 1)
      XCTAssertEqual(agent.errors, [])
    }

    func testATapSendsTheAgentsEventWithTheDeclaredArguments() async throws {
      try await show(
        #"{"title": "One", "offer": "o1"}"#,
        banner + #", "actions": {"cta": {"event": {"name": "start", "context": {"offer": {"path": "/offer"}, "route": "mine", "path": "/offer"}}}}"#)
      try await until { self.player.input != nil }
      player.input?.onAction("cta", #"{"route": "/premium", "extra": "x"}"#)
      try await until { !self.agent.events.isEmpty }
      XCTAssertEqual(agent.events.first?.name, "start")
      XCTAssertEqual(agent.events.first?.source, "root")
      XCTAssertEqual(agent.events.first?.context, ["offer": "o1", "route": "/premium", "path": "/offer"])
      XCTAssertEqual(agent.errors.count, 1, "the shadowed route is reported")
    }

    func testAnUnwiredActionGoesToTheApp() async throws {
      let routed = Routed()
      try await show(
        #"{"title": "One"}"#, banner,
        appActions: ["navigate": { _, action, args in await routed.add("\(action) \(args["route"] ?? "")") }])
      try await until { self.player.input != nil }
      player.input?.onAction("cta", #"{"route": "/premium"}"#)
      try await until { await routed.all == ["cta /premium"] }
      XCTAssertTrue(agent.events.isEmpty)
    }

    func testBadDataDrawsTheFallbackAndIsReported() async throws {
      try await show(#"{"title": "\#(String(repeating: "x", count: 41))"}"#, banner)
      try await until { !self.agent.errors.isEmpty }
      XCTAssertEqual(agent.errors, ["PromoBanner (promo/banner@1): invalid data: headline: 41 chars, at most 40"])
      XCTAssertNil(player.input)
      XCTAssertEqual(player.fallbacks.last, "invalid data: headline: 41 chars, at most 40")
      update("/title", #""Short""#)
      try await until { self.player.input?.values["headline"] == .text("Short") }
    }

    func testARequiredBindingWithNoValueYetWaits() async throws {
      try await show("{}", banner)
      try await Task.sleep(nanoseconds: 300_000_000)
      XCTAssertNil(player.input)
      XCTAssertEqual(agent.errors, [])
      update("/title", #""Here""#)
      try await until { self.player.input?.values["headline"] == .text("Here") }
    }

    func testASetWritesToTheBoundPathThenTellsTheAgent() async throws {
      try await show(
        #"{"qty": 1}"#,
        #""id": "root", "component": "ShopQuantity", "name": "Milk", "quantity": {"path": "/qty"}, "actions": {"setQuantity": {"event": {"name": "qty", "context": {"now": {"path": "/qty"}}}}}"#)
      try await until { self.player.input?.values["quantity"] == .integer(1) }
      player.input?.onAction("setQuantity", "2")
      try await until { self.player.input?.values["quantity"] == .integer(2) }
      XCTAssertEqual(surface.dataModel.get("/qty"), .integer(2))
      try await until { !self.agent.events.isEmpty }
      XCTAssertEqual(agent.events.first?.context, ["now": 2, "value": "2"])
      // Past the contract's limit: refused before anything is written.
      player.input?.onAction("setQuantity", "10")
      try await Task.sleep(nanoseconds: 200_000_000)
      XCTAssertEqual(surface.dataModel.get("/qty"), .integer(2))
      XCTAssertEqual(agent.events.count, 1)
    }

    func testASetOfALiteralIsReported() async throws {
      try await show("{}", #""id": "root", "component": "ShopQuantity", "name": "Milk", "quantity": 1"#)
      try await until { self.player.input != nil }
      player.input?.onAction("setQuantity", "2")
      try await until { !self.agent.errors.isEmpty }
      XCTAssertTrue(agent.errors[0].contains("not bound to a data-model path"))
    }

    func testAnUnsetBooleanKeepsTheContractsDefault() async throws {
      try await show(#"{"name": "Lamp"}"#, #""id": "root", "component": "LiveStatusTile", "name": {"path": "/name"}, "state": "On", "available": {"path": "/available"}"#)
      try await until { self.player.input != nil }
      XCTAssertEqual(player.input?.values["available"], .integer(1))
      update("/available", "false")
      try await until { self.player.input?.values["available"] == .integer(0) }
    }

    func testANamedDocumentIsNeverReplaced() async throws {
      try await show(#"{"title": "One"}"#, banner + #", "template": {"sha256": "\#(String(repeating: "a", count: 64))"}"#)
      try await until { !self.agent.errors.isEmpty }
      XCTAssertNil(player.input)
    }

    func testAComponentInATemplateReadsItsOwnItem() async throws {
      try await show(
        #"{"offers": [{"t": "A"}, {"t": "B"}]}"#,
        #""id": "root", "component": "Column", "children": {"componentId": "one", "path": "/offers"}"#,
        #""id": "one", "component": "PromoBanner", "headline": {"path": "t"}, "cta": "Go", "actions": {"dismiss": {"event": {"name": "bye", "context": {"which": {"path": "t"}}}}}"#)
      try await until { self.player.all["B"] != nil && self.player.all["A"] != nil }
      player.all["B"]?.onAction("dismiss", nil)
      try await until { !self.agent.events.isEmpty }
      XCTAssertEqual(agent.events.first?.context, ["which": "B"])
      XCTAssertEqual(agent.events.first?.source, "one")
    }

    // MARK: Fixtures

    private func show(_ data: String, _ components: String..., appActions: [String: ActionRouter.Handler] = [:]) async throws {
      let livery = try Self.livery()
      let host = LiveryA2UIHost(
        livery: livery, appActions: appActions,
        fallback: { [player] _, reason in player.fallbacks.append(reason); return AnyView(EmptyView()) },
        player: { [player] input in
          player.input = input
          if case .text(let headline)? = input.values["headline"] { player.all[headline] = input }
          return AnyView(Color.red.frame(height: 40).onAppear { player.appearances += 1 })
        })
      let contracts = await host.playableContracts()
      XCTAssertEqual(contracts.count, 5)
      let catalog = try host.catalog(id: "test", base: BasicCatalogImplementation.makeCatalog(version: .v09), contracts: contracts)
      processor = MessageProcessor(catalog: catalog, actionHandler: agent)
      let list = components.map { "{\($0)}" }.joined(separator: ",")
      send(#"[{"version":"v0.9","createSurface":{"surfaceId":"s","catalogId":"test"}},{"version":"v0.9","updateDataModel":{"surfaceId":"s","path":"/","value":\#(data)}},{"version":"v0.9","updateComponents":{"surfaceId":"s","components":[\#(list)]}}]"#)
      surface = try XCTUnwrap(processor.surfaceGroupModel["s"])
      window = NSWindow(contentRect: NSRect(x: 0, y: 0, width: 360, height: 400), styleMask: .borderless, backing: .buffered, defer: false)
      window.isReleasedWhenClosed = false
      window.contentView = NSHostingView(rootView: LiverySurface(viewModel: surface, catalog: catalog).environment(\.colorScheme, .light))
      window.orderFrontRegardless()
    }

    override func tearDown() async throws { window?.close() }

    private func update(_ path: String, _ value: String) {
      send(#"{"version":"v0.9","updateDataModel":{"surfaceId":"s","path":"\#(path)","value":\#(value)}}"#)
    }

    private func send(_ json: String) {
      processor.process(payload: try! JSONDecoder().decode(A2UIJSONValue.self, from: Data(json.utf8)))
    }

    private func until(_ condition: () async -> Bool, file: StaticString = #filePath, line: UInt = #line) async throws {
      for _ in 0..<100 {
        if await condition() { return }
        try await Task.sleep(nanoseconds: 20_000_000)
      }
      XCTFail("timed out; agent errors: \(agent.errors), values: \(player.input?.values ?? [:])", file: file, line: line)
    }

    /// The conformance contracts, each with one bundled stand-in template.
    private static func livery() throws -> LiveryHost {
      let root = (0..<5).reduce(URL(fileURLWithPath: #filePath)) { url, _ in url.deletingLastPathComponent() }
      let fixture = try JSONDecoder().decode(LiveryJSON.self, from: Data(contentsOf: root.appendingPathComponent("conformance/a2ui.json")))
      guard case .object(let f) = fixture, case .array(let components)? = f["components"] else { throw CocoaError(.fileReadCorruptFile) }
      let document = Data("document".utf8)
      let sha = Hashing.sha256Hex(document)
      var contracts: [LiveryJSON] = [], designs: [LiveryJSON] = [], templates: [LiveryJSON] = []
      for case .object(let c) in components {
        guard let contract = c["contract"], case .object(let o) = contract, case .string(let id)? = o["id"] else { continue }
        contracts.append(contract)
        designs.append(.object(["id": .string("d-\(id)"), "contract": .string("\(id)@1"), "title": .string(id), "install": .string("Always")]))
        templates.append(.object([
          "sha256": .string(sha), "bytes": .int(Int64(document.count)), "designId": .string("d-\(id)"), "contract": .string("\(id)@1"),
          "target": .object(["surface": .string("in-app"), "rcApiLevel": .int(7)]),
        ]))
      }
      let manifest = LiveryJSON.object([
        "catalog": .string("test"), "serial": .int(1), "generatedAtEpochMs": .int(0), "expiresAtEpochMs": .int(4_000_000_000_000),
        "contracts": .array(contracts), "designs": .array(designs), "templates": .array(templates),
      ])
      return LiveryHost(
        source: StaticSource("https://catalog.invalid"), trust: .signed([]),
        bundled: .init(manifest: try JSONDecoder().decode(Manifest.self, from: JSONEncoder().encode(manifest)), read: { _ in document }),
        storageName: "livery-a2ui-tests")
    }
  }

  private actor Routed {
    var all: [String] = []
    func add(_ s: String) { all.append(s) }
  }

  @MainActor
  private final class Recorder {
    var input: PlayerInput?
    var all: [String: PlayerInput] = [:]
    var fallbacks: [String] = []
    var appearances = 0
  }

  private final class Agent: ActionHandling, @unchecked Sendable {
    var events: [(name: String, source: String?, context: [String: A2UIJSONValue])] = []
    var errors: [String] = []

    func handle(action: ResolvedAction, from surfaceID: String) {
      guard case .event(let name, let context, _) = action.identity else { return }
      events.append((name, action.sourceComponentID, context ?? [:]))
    }

    func handle(error: RendererError, from surfaceID: String) {
      switch error {
      case .generic(let e): errors.append(e.message)
      case .validationFailed(let e): errors.append(e.message)
      }
    }
  }
#endif
