import Foundation
import Livery
import OrderedJSON

/// A JSON value as Livery's contracts and datasets hold it.
public typealias LiveryJSON = Livery.JSONValue
/// A JSON value as A2UI's messages and data model hold it.
public typealias A2UIJSONValue = OrderedJSON.JSONValue

/// Livery contracts in A2UI's terms (docs/A2UI.md): the component a contract becomes, its schema,
/// and the data and events that cross between A2UI and Livery. The Swift counterpart of the Kotlin
/// `LiveryA2ui`, pinned to it by `conformance/a2ui.json`.
public enum LiveryA2UI {
  public static let design = "design"
  public static let variant = "variant"
  public static let actions = "actions"
  public static let template = "template"

  /// `promo/banner@1` is `PromoBanner`; `promo/banner@2` is `PromoBannerV2`.
  public static func componentName(_ contract: Contract) -> String {
    let base = contract.id.split(whereSeparator: { "/-_.".contains($0) })
      .map { $0.prefix(1).uppercased() + $0.dropFirst() }.joined()
    return contract.major > 1 ? "\(base)V\(contract.major)" : base
  }

  /// The inputs an agent gives: every input but the theme roles, which the host fills.
  public static func agentInputs(_ contract: Contract) -> [String: InputSpec] {
    contract.inputs.filter { $0.value.role == nil }
  }

  /// One contract per major, at the newest minor: one component per major.
  public static func newestMinors(_ contracts: [Contract]) -> [Contract] {
    Dictionary(grouping: contracts, by: \.ref).values
      .compactMap { $0.max { $0.minor < $1.minor } }.sorted { $0.ref < $1.ref }
  }

  static let commonTypes = "common_types.json#/$defs/"

  /// The component's JSON schema, as A2UI advertises it. Swift's `Contract` keeps no key order, so
  /// where the Kotlin schema's text lists names in the contract's order, this one sorts them.
  public static func schema(_ contract: Contract) -> LiveryJSON {
    let inputs = agentInputs(contract)
    var properties: [String: LiveryJSON] = [
      "component": .object(["type": .string("string"), "const": .string(componentName(contract))]),
      design: .object(["type": .string("string"), "description": .string("A Livery design id to prefer; unavailable falls back to the automatic choice.")]),
      variant: .object(["type": .string("string"), "description": .string("A layout variant to prefer, such as compact or hero.")]),
      template: .object(["description": .string(
        "Usually left out: the client picks a reviewed design. {\"query\": {...}} asks the app server; "
          + "{\"sha256\": <hash>, \"url\"?: <https>, \"signature\"?: {...}} names an exact document. To send bytes: "
          + "{\"inline\": <base64 Remote Compose bytes>, \"signature\": {\"keyId\", \"signature\"}}; unsigned bytes play only "
          + "where the app allows them, and never with shaders or other risky features.")]),
      actions: .object([
        "type": .string("object"),
        "properties": .object(contract.actions.mapValues { ref("Action", describe($0)) }),
        "additionalProperties": .bool(false),
        "description": .string("What each of the template's actions does; an action left out is handled by the app."),
      ]),
    ]
    for (key, spec) in inputs {
      switch spec.type {
      case .string, .color, .image: properties[key] = ref("DynamicString", describe(spec))
      case .int, .long, .float: properties[key] = ref("DynamicNumber", describe(spec))
      case .bool: properties[key] = ref("DynamicBoolean", describe(spec))
      }
    }
    for (key, spec) in contract.lists {
      let items = "An array of at most \(spec.max) objects, each with \(spec.item.keys.sorted().joined(separator: ", "))."
      properties[key] = ref("DynamicValue", [spec.description, items].compactMap { $0 }.joined(separator: " "))
    }
    // Required to the agent only when the template has no default to draw instead.
    let required = inputs.filter { $0.value.required && $0.value.default == nil }.keys.sorted()
    let about = "Livery contract \(contract.ref): a server-driven template; its look is chosen by the client."
    return .object([
      "type": .string("object"),
      "properties": .object(properties),
      "required": .array((["component"] + required).map { .string($0) }),
      "description": .string([contract.title, about].compactMap { $0 }.joined(separator: ". ")),
    ])
  }

  /// The dataset for `contract` from the component's resolved properties. Only agent inputs and
  /// lists are kept, as given: `ContractBinder` decides whether a value fits, never this.
  public static func dataset(_ contract: Contract, _ resolved: [String: LiveryJSON]) -> [String: LiveryJSON] {
    let inputs = agentInputs(contract)
    return resolved.filter { $0.value != .null && (inputs[$0.key] != nil || contract.lists[$0.key] != nil) }
  }

  /// Theme role inputs from the host's colours by role (`primary` → ARGB), as `#AARRGGBB`.
  public static func themeValues(_ contract: Contract, argbByRole: [String: Int64]) -> [String: LiveryJSON] {
    contract.inputs.compactMapValues { spec in
      guard spec.type == .color, let argb = spec.role.flatMap({ argbByRole[$0] }) else { return nil }
      return .string(String(format: "#%08X", UInt32(truncatingIfNeeded: argb)))
    }
  }

  /// A `set`'s value, already checked by `ActionGate`, as the data model holds the input's type.
  public static func writable(_ value: String, _ type: ValueType) -> LiveryJSON? {
    switch type {
    case .int, .long: return Int64(value).map { .int($0) }
    case .float: return Double(value).map { .double($0) }
    case .bool: return Bool(value).map { .bool($0) }
    case .string, .color, .image: return .string(value)
    }
  }

  /// The agent's A2UI `action` with the template's declared, checked `args` in its event's context.
  /// They win over a context key of the same name, which `shadowed` reports as the agent's mistake.
  /// A `functionCall` is the agent's own and passes as it is.
  public static func eventPayload(_ action: LiveryJSON, args: [String: String]) -> (action: LiveryJSON, shadowed: [String]) {
    guard case .object(var outer) = action, case .object(var event)? = outer["event"] else { return (action, []) }
    var context: [String: LiveryJSON] = [:]
    if case .object(let given)? = event["context"] { context = given }
    let shadowed = args.keys.filter { context[$0] != nil }.sorted()
    event["context"] = .object(context.merging(args.mapValues { .string($0) }) { _, declared in declared })
    outer["event"] = .object(event)
    return (.object(outer), shadowed)
  }

  private static func ref(_ type: String, _ description: String) -> LiveryJSON {
    .object(["$ref": .string(commonTypes + type), "description": .string(description)])
  }

  private static func describe(_ spec: ActionSpec) -> String {
    let input = spec.input ?? "null"
    return [
      spec.description,
      spec.kind == ActionKinds.set
        ? "Writes \(input) back through its data-model path, so bind \(input) to one; an event here also gets the new value as value."
        : "Kind \(spec.kind).",
      spec.args.isEmpty ? nil : "Adds \(spec.args.keys.sorted().joined(separator: ", ")) to an event's context.",
    ].compactMap { $0 }.joined(separator: " ")
  }

  private static func describe(_ spec: InputSpec) -> String {
    var parts = [
      spec.description,
      spec.maxLength.map { "At most \($0) characters." },
      spec.min.map { "At least \(number($0))." },
      spec.max.map { "At most \(number($0))." },
    ].compactMap { $0 }
    switch spec.type {
    case .color: parts.append("A colour, #RRGGBB or #AARRGGBB.")
    case .image: parts.append("An image: asset:<sha256>, https://… or app:<key>.")
    case .int, .long: parts.append("A whole number.")
    default: break
    }
    if let value = spec.default { parts.append("Default \(json(value)).") }
    return parts.isEmpty ? spec.type.rawValue : parts.joined(separator: " ")
  }

  private static func number(_ d: Double) -> String {
    d == d.rounded() && abs(d) < 1e15 ? String(Int64(d)) : String(d)
  }

  private static func json(_ value: LiveryJSON) -> String {
    let encoder = JSONEncoder()
    encoder.outputFormatting = [.withoutEscapingSlashes, .sortedKeys]
    return (try? encoder.encode(value)).map { String(decoding: $0, as: UTF8.self) } ?? ""
  }
}

extension LiveryJSON {
  public init(_ value: A2UIJSONValue) {
    switch value {
    case .null: self = .null
    case .boolean(let b): self = .bool(b)
    case .integer(let i): self = .int(Int64(i))
    case .number(let d): self = .double(d)
    case .string(let s): self = .string(s)
    case .array(let a): self = .array(a.map { LiveryJSON($0) })
    case .object(let o): self = .object(Dictionary(uniqueKeysWithValues: o.map { ($0.key, LiveryJSON($0.value)) }))
    }
  }

  public var a2ui: A2UIJSONValue {
    switch self {
    case .null: return .null
    case .bool(let b): return .boolean(b)
    case .int(let i): return .integer(Int(i))
    case .double(let d): return .number(d)
    case .string(let s): return .string(s)
    case .array(let a): return .array(a.map(\.a2ui))
    case .object(let o): return .object(.init(uniqueKeysWithValues: o.sorted { $0.key < $1.key }.map { ($0.key, $0.value.a2ui) }))
    }
  }
}
