import Foundation
import Livery
import LiveryA2UI
import XCTest

/// `conformance/a2ui.json`, written by the Kotlin projection. Swift's `Contract` keeps no key order,
/// so name lists inside descriptions, and `required`, are compared as sets.
final class ConformanceTests: XCTestCase {
  private struct Fixture: Decodable {
    struct Component: Decodable { var contract: Contract; var name: String; var schema: LiveryJSON }
    struct Name: Decodable { var contract: String; var name: String }
    struct Dataset: Decodable { var name: String; var contract: String; var resolved, expect: [String: LiveryJSON] }
    struct Theme: Decodable { var contract: String; var argbByRole: [String: Int64]; var expect: [String: LiveryJSON] }
    struct Writable: Decodable { var type: ValueType; var value: String; var expect: LiveryJSON? }
    struct Event: Decodable {
      struct Expect: Decodable { var action: LiveryJSON; var shadowed: [String] }
      var name: String; var action: LiveryJSON; var args: [String: String]; var expect: Expect
    }
    var components: [Component]; var names: [Name]; var datasets: [Dataset]
    var themes: [Theme]; var writable: [Writable]; var events: [Event]
    func contract(_ ref: String) -> Contract { components.first { $0.contract.ref == ref }!.contract }
  }

  private let fixture: Fixture = {
    let root = (0..<5).reduce(URL(fileURLWithPath: #filePath)) { url, _ in url.deletingLastPathComponent() }
    return try! JSONDecoder().decode(Fixture.self, from: Data(contentsOf: root.appendingPathComponent("conformance/a2ui.json")))
  }()

  func testSchemas() {
    XCTAssertEqual(fixture.components.count, 5)
    for c in fixture.components {
      XCTAssertEqual(LiveryA2UI.componentName(c.contract), c.name)
      XCTAssertEqual(unordered(LiveryA2UI.schema(c.contract)), unordered(c.schema), c.name)
    }
  }

  func testNames() throws {
    XCTAssertFalse(fixture.names.isEmpty)
    for n in fixture.names {
      let at = n.contract.lastIndex(of: "@")!
      let json = #"{"id": "\#(n.contract[..<at])", "major": \#(n.contract[n.contract.index(after: at)...])}"#
      XCTAssertEqual(LiveryA2UI.componentName(try JSONDecoder().decode(Contract.self, from: Data(json.utf8))), n.name)
    }
  }

  func testDatasets() {
    XCTAssertFalse(fixture.datasets.isEmpty)
    for d in fixture.datasets {
      XCTAssertEqual(LiveryA2UI.dataset(fixture.contract(d.contract), d.resolved), d.expect, d.name)
    }
  }

  func testThemes() {
    XCTAssertFalse(fixture.themes.isEmpty)
    for t in fixture.themes {
      XCTAssertEqual(LiveryA2UI.themeValues(fixture.contract(t.contract), argbByRole: t.argbByRole), t.expect)
    }
  }

  func testWritable() {
    XCTAssertFalse(fixture.writable.isEmpty)
    for w in fixture.writable { XCTAssertEqual(LiveryA2UI.writable(w.value, w.type), w.expect, w.value) }
  }

  func testEvents() {
    XCTAssertFalse(fixture.events.isEmpty)
    for e in fixture.events {
      let payload = LiveryA2UI.eventPayload(e.action, args: e.args)
      XCTAssertEqual(payload.action, e.expect.action, e.name)
      XCTAssertEqual(payload.shadowed, e.expect.shadowed, e.name)
    }
  }

  /// `value` with `required` sorted, and the names in "each with a, b." and "Adds a, b to" sorted.
  private func unordered(_ value: LiveryJSON) -> LiveryJSON {
    guard case .object(let o) = value else { return value }
    return .object(Dictionary(uniqueKeysWithValues: o.map { key, v in
      switch (key, v) {
      case ("required", .array(let names)):
        return (key, .array(names.sorted { "\($0)" < "\($1)" }))
      case ("description", .string(let text)):
        return (key, .string(sortNames(sortNames(text, after: "each with ", before: "."), after: "Adds ", before: " to an event")))
      default: return (key, unordered(v))
      }
    }))
  }

  private func sortNames(_ text: String, after: String, before: String) -> String {
    guard let start = text.range(of: after), let end = text.range(of: before, range: start.upperBound..<text.endIndex) else { return text }
    let names = text[start.upperBound..<end.lowerBound].components(separatedBy: ", ").sorted().joined(separator: ", ")
    return text.replacingCharacters(in: start.upperBound..<end.lowerBound, with: names)
  }
}
