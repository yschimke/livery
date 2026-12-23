import A2UICore
import Foundation
import OrderedJSON

/// Stands in for the agent: replays `samples/a2ui/messages.json` and answers `toggleBookmark`. A
/// real one is at the other end of your transport.
final class Agent: ActionHandling {
  /// Shows a line for what arrived, and processes the reply, if any.
  private let received: @MainActor (String, JSONValue?) -> Void
  @MainActor private var bookmarked: Set<String> = []

  init(received: @escaping @MainActor (String, JSONValue?) -> Void) { self.received = received }

  static func messages() throws -> JSONValue {
    let url = Bundle.main.url(forResource: "messages", withExtension: "json")!
    return try JSONDecoder().decode(JSONValue.self, from: Data(contentsOf: url))
  }

  func handle(action: ResolvedAction, from surfaceID: String) {
    guard case .event(let name, let sent, _) = action.identity else { return }
    let context = sent ?? [:]
    let values = context.sorted { $0.key < $1.key }.map { "\($0.key): \($0.value.stringValue ?? "\($0.value)")" }
    Task { @MainActor in
      received("\(name) {\(values.joined(separator: ", "))}", name == "toggleBookmark" ? toggle(context, surfaceID) : nil)
    }
  }

  func handle(error: RendererError, from surfaceID: String) {
    Task { @MainActor in received("error: \(error)", nil) }
  }

  /// The boolean at the event's `path`, flipped. Nothing else is sent again.
  @MainActor private func toggle(_ context: [String: JSONValue], _ surfaceID: String) -> JSONValue? {
    guard let path = context["path"]?.stringValue else { return nil }
    if bookmarked.remove(path) == nil { bookmarked.insert(path) }
    return [
      "version": "v0.9",
      "updateDataModel": [
        "surfaceId": .string(surfaceID), "path": .string(path), "value": .boolean(bookmarked.contains(path)),
      ],
    ]
  }
}
