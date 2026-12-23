import A2UICore
import A2UISwiftUI
import BasicCatalog
import BasicCatalogSwiftUI
import Livery
import LiveryA2UI
import OrderedJSON
import SwiftUI

@main
struct SampleApp: App {
  var body: some Scene {
    WindowGroup { ChatView() }
  }
}

/// The surface the agent sent, over the events it has received.
struct ChatView: View {
  @StateObject private var chat = Chat()

  var body: some View {
    VStack(spacing: 0) {
      ScrollView {
        if let surface = chat.surface, let catalog = chat.catalog {
          LiverySurface(viewModel: surface, catalog: catalog).padding()
        } else {
          Text(chat.status).padding()
        }
      }
      Divider()
      ScrollView {
        VStack(alignment: .leading, spacing: 4) {
          Text("The agent received").font(.headline)
          ForEach(Array(chat.log.enumerated().reversed()), id: \.offset) { Text($1).font(.caption.monospaced()) }
        }
        .frame(maxWidth: .infinity, alignment: .leading).padding()
      }
      .frame(height: 150)
    }
    .task { await chat.start() }
  }
}

/// A2UI's client with Livery's components in its catalog.
@MainActor
final class Chat: ObservableObject {
  @Published private(set) var surface: SurfaceViewModel?
  @Published private(set) var status = "Loading the templates…"
  @Published private(set) var log: [String] = []
  private(set) var catalog: Catalog<ComponentImplementation>?
  private var processor: MessageProcessor?
  private var agent: Agent?

  /// Confetti's published templates, trusted by the key that signed them.
  private let livery = LiveryHost(
    source: StaticSource("https://raw.githubusercontent.com/joreilly/Confetti/livery-templates/catalogs/confetti/"),
    trust: .signed([
      TrustedKey(keyId: "confetti", publicKey: Data(base64Encoded: "q4tqwcXBW1Gy9NXBvF1Bn0Rxh+DVQozKE4TXoDnXQXc=")!)
    ]),
    directImageHosts: ["raw.githubusercontent.com"])

  func start() async {
    guard processor == nil else { return }
    let host = LiveryA2UIHost(
      livery: livery,
      templateValues: { [livery] in await livery.themeBindings(mode: $0 == .dark ? "dark" : "light") })
    let refreshed = await host.refresh()
    // One component per contract with a template this device can play.
    let contracts = await host.playableContracts()
    guard !contracts.isEmpty else { return status = "No templates: \(refreshed)" }
    do {
      let catalog = try host.catalog(
        id: "https://livery.coo.ee/samples/a2ui/catalog/v1",
        base: BasicCatalogImplementation.makeCatalog(version: .v09), contracts: contracts)
      let agent = Agent { [weak self] in self?.received($0, reply: $1) }
      let processor = MessageProcessor(catalog: catalog, actionHandler: agent)
      processor.process(payload: try Agent.messages())
      (self.catalog, self.agent, self.processor) = (catalog, agent, processor)
      surface = processor.surfaceGroupModel["chat"]
    } catch {
      status = "\(error)"
    }
  }

  private func received(_ line: String, reply: OrderedJSON.JSONValue?) {
    log.append(line)
    print("agent received: \(line)")
    if let reply { processor?.process(payload: reply) }
  }
}
