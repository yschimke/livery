import A2UICore
import A2UIJSON
import A2UISwiftUI
import JSONSchema
import Livery
import LiveryRcNativePlayer
import LiveryUI
import SwiftUI

/// What every Livery component in an A2UI surface shares: where templates come from, the player
/// that draws them, and the app's own handling of the actions an agent didn't wire.
@MainActor
public final class LiveryA2UIHost: ObservableObject {
  public let livery: LiveryHost
  public let capabilities: PlayerCapabilities
  let appActions: [String: ActionRouter.Handler]
  let urlAllowed: @Sendable (String) -> Bool
  let roleColors: (ColorScheme) -> [String: Int64]
  let templateValues: (ColorScheme) async -> Bindings
  let fallback: (Contract, String) -> AnyView
  let player: (PlayerInput) -> AnyView
  /// Bumped when a refresh changes the catalog, so components on screen choose again.
  @Published private(set) var revision = 0

  /// - Parameters:
  ///   - appActions: the app's handlers by action kind (`navigate`, `app:…`), for an action whose
  ///     `actions` entry the agent left out.
  ///   - urlAllowed: the URLs an `open-url` action may carry. None by default.
  ///   - roleColors: ARGB by theme role, for a contract's theme inputs. Material's baseline by
  ///     default; the surface's own `primaryColor` wins for `primary`.
  ///   - templateValues: values pushed beside the agent's data, such as the catalog's theme pack
  ///     (`LiveryHost.themeBindings(mode:)`).
  ///   - fallback: what draws when no template can play or the data doesn't fit; the agent is told
  ///     either way. Nothing by default.
  ///   - player: draws a document. rc-swift's native player needs UIKit, so an AppKit app has to
  ///     bring its own; elsewhere use the initializer without this parameter.
  public init(
    livery: LiveryHost,
    capabilities: PlayerCapabilities = .inAppNativeSwift,
    appActions: [String: ActionRouter.Handler] = [:],
    urlAllowed: @escaping @Sendable (String) -> Bool = { _ in false },
    roleColors: @escaping (ColorScheme) -> [String: Int64] = LiveryA2UIHost.materialBaseline,
    templateValues: @escaping (ColorScheme) async -> Bindings = { _ in Bindings() },
    fallback: @escaping (Contract, String) -> AnyView = { _, _ in AnyView(EmptyView()) },
    player: @escaping (PlayerInput) -> AnyView
  ) {
    self.livery = livery
    self.capabilities = capabilities
    self.appActions = appActions
    self.urlAllowed = urlAllowed
    self.roleColors = roleColors
    self.templateValues = templateValues
    self.fallback = fallback
    self.player = player
  }

  #if canImport(UIKit) && !os(watchOS) && !os(tvOS)
    /// A host that plays templates with `LiveryRcNativePlayer`.
    public convenience init(
      livery: LiveryHost,
      capabilities: PlayerCapabilities = .inAppNativeSwift,
      appActions: [String: ActionRouter.Handler] = [:],
      urlAllowed: @escaping @Sendable (String) -> Bool = { _ in false },
      roleColors: @escaping (ColorScheme) -> [String: Int64] = LiveryA2UIHost.materialBaseline,
      templateValues: @escaping (ColorScheme) async -> Bindings = { _ in Bindings() },
      fallback: @escaping (Contract, String) -> AnyView = { _, _ in AnyView(EmptyView()) }
    ) {
      self.init(
        livery: livery, capabilities: capabilities, appActions: appActions, urlAllowed: urlAllowed,
        roleColors: roleColors, templateValues: templateValues, fallback: fallback,
        player: { AnyView(LiveryRcNativePlayer(input: $0, host: livery)) })
    }
  #endif

  /// Refreshes the catalog; components on screen choose again if it changed.
  @discardableResult
  public func refresh(force: Bool = false) async -> RefreshResult {
    let result = await livery.refresh(force: force)
    if case .updated = result { revision += 1 }
    return result
  }

  /// The contracts this device has a template for now, from disk alone: an agent is only offered
  /// what can draw.
  public func playableContracts() async -> [Contract] {
    var playable: [Contract] = []
    for contract in LiveryA2UI.newestMinors(await livery.repository.current()?.contracts ?? []) {
      if await livery.repository.resolve(TemplateQuery(contract: contract.ref, caps: capabilities)) != nil {
        playable.append(contract)
      }
    }
    return playable
  }

  /// `base` (A2UI's basic catalog, typically) plus one component per contract, as `id`. Give it to
  /// both the `MessageProcessor` and `LiverySurface`.
  public func catalog(
    id: String, base: Catalog<ComponentImplementation>, contracts: [Contract]
  ) throws -> Catalog<ComponentImplementation> {
    try base.derive(
      id: id,
      components: base.components.values.map { .add($0) } + contracts.map { .add(try component($0)) })
  }

  /// `schema` with its common types named by absolute URI. Through the relative
  /// `common_types.json` the Swift renderer loses the types' own `#/$defs` references: a literal
  /// validates and a data binding does not.
  static func resolvable(_ schema: LiveryJSON) -> LiveryJSON {
    switch schema {
    case .object(let o):
      return .object(Dictionary(uniqueKeysWithValues: o.map { key, value in
        if key == "$ref", case .string(let ref) = value, ref.hasPrefix(LiveryA2UI.commonTypes) {
          return (key, .string(A2UICommonSchema.uri(for: String(ref.dropFirst(LiveryA2UI.commonTypes.count)))))
        }
        return (key, resolvable(value))
      }))
    case .array(let a): return .array(a.map(resolvable))
    default: return schema
    }
  }

  /// `contract` as one A2UI component.
  public func component(_ contract: Contract) throws -> ComponentImplementation {
    ComponentImplementation(
      name: LiveryA2UI.componentName(contract),
      schema: try Schema(rawSchema: Self.resolvable(LiveryA2UI.schema(contract)).a2ui, context: A2UISchemaRegistry.makeContext())
    ) { [self] node in
      LiveryA2UIComponent(contract: contract, node: node, host: self)
    }
  }

  /// Material 3's baseline colours by role.
  public nonisolated static func materialBaseline(_ scheme: ColorScheme) -> [String: Int64] {
    scheme == .dark
      ? [
        "primary": 0xFFD0_BCFF, "onPrimary": 0xFF38_1E72, "secondary": 0xFFCC_C2DC, "onSecondary": 0xFF33_2D41,
        "surface": 0xFF21_1F26, "onSurface": 0xFFE6_E0E9, "surfaceVariant": 0xFF49_454F, "onSurfaceVariant": 0xFFCA_C4D0,
        "background": 0xFF14_1218, "onBackground": 0xFFE6_E0E9, "error": 0xFFF2_B8B5, "onError": 0xFF60_1410,
      ]
      : [
        "primary": 0xFF67_50A4, "onPrimary": 0xFFFF_FFFF, "secondary": 0xFF62_5B71, "onSecondary": 0xFFFF_FFFF,
        "surface": 0xFFF3_EDF7, "onSurface": 0xFF1D_1B20, "surfaceVariant": 0xFFE7_E0EC, "onSurfaceVariant": 0xFF49_454F,
        "background": 0xFFFE_F7FF, "onBackground": 0xFF1D_1B20, "error": 0xFFB3_261E, "onError": 0xFFFF_FFFF,
      ]
  }
}

/// A2UI's `Surface`, with what Livery components need beside it: A2UI gives a component its node but
/// not the surface it is in, which sends its events and holds its data.
public struct LiverySurface: View {
  let viewModel: SurfaceViewModel
  let catalog: Catalog<ComponentImplementation>

  public init(viewModel: SurfaceViewModel, catalog: Catalog<ComponentImplementation>) {
    self.viewModel = viewModel
    self.catalog = catalog
  }

  public var body: some View {
    Surface(viewModel: viewModel, catalog: catalog).environment(\.liverySurface, viewModel)
  }
}

private struct LiverySurfaceKey: EnvironmentKey {
  static var defaultValue: SurfaceViewModel? { nil }
}

extension EnvironmentValues {
  var liverySurface: SurfaceViewModel? {
    get { self[LiverySurfaceKey.self] }
    set { self[LiverySurfaceKey.self] = newValue }
  }
}
