import A2UICore
import Combine
import Livery
import LiveryUI
import SwiftUI

/// One Livery contract as one A2UI component: a slot typed by the contract. The agent's values pass
/// `ContractBinder`, `TemplateSelector` picks a signed template for the width A2UI gives it, and a
/// data-model change is pushed into the playing document.
struct LiveryA2UIComponent: View {
  let contract: Contract
  let node: Node
  let host: LiveryA2UIHost
  @Environment(\.liverySurface) private var surface

  var body: some View {
    if let surface {
      LiveryA2UISlot(contract: contract, node: node, host: host, surface: surface)
    } else {
      host.fallback(contract, "draw the surface with LiverySurface, not A2UI's Surface")
    }
  }
}

private struct LiveryA2UISlot: View {
  let contract: Contract
  let node: Node
  @ObservedObject var host: LiveryA2UIHost
  let surface: SurfaceViewModel
  @Environment(\.colorScheme) private var colorScheme
  @State private var widthDp: Int?
  @State private var result: PlanResult?
  @State private var reported: String?
  @State private var unsetBooleans: Set<String> = []

  /// Everything a plan depends on.
  private struct Request: Equatable {
    var query: TemplateQuery
    var data: [String: LiveryJSON]
    var pending: Bool
    var refusedTemplate: Bool
    var revision: Int
  }

  var body: some View {
    let request = request
    ZStack {
      switch result {
      case .ready(let plan)?:
        LiveryTemplateView(plan: plan, actions: router, events: host.livery.events, player: host.player)
          .id(plan.renderIdentity)
      case .fallback(let reason)?: host.fallback(contract, reason)
      case nil: EmptyView()
      }
    }
    .frame(maxWidth: .infinity)
    .onGeometryChange(for: Int.self) { Int($0.size.width) } action: { widthDp = $0 }
    // A2UI resolves a boolean with nothing at its path to false, so the value arriving as false
    // changes no property: watch the data model for it.
    .onReceive(surface.dataModel.dataPublisher) { _ in
      let now = currentUnsetBooleans
      if now != unsetBooleans { unsetBooleans = now }
    }
    .task(id: request) { await plan(request) }
  }

  // MARK: Planning

  private var request: Request {
    let resolved = resolvedValues
    let requested = node.jsonValue(for: LiveryA2UI.template).map { LiveryJSON($0) }
    var refused = node.properties[LiveryA2UI.template] != nil
    // A query draws the automatic design until its answer comes, and this client asks no server.
    if case .object(let form)? = requested, form["query"] != nil, form.count == 1 { refused = false }
    var roles = host.roleColors(colorScheme)
    if let primary = surface.theme?["primaryColor"]?.stringValue, let argb = ContractBinder.parseColor(primary) {
      roles["primary"] = argb
    }
    return Request(
      query: TemplateQuery(
        contract: contract.ref, caps: host.capabilities, widthDp: widthDp,
        designId: node.string(for: LiveryA2UI.design), variant: node.string(for: LiveryA2UI.variant),
        theme: colorScheme == .dark ? "dark" : "light", minor: contract.minor),
      data: LiveryA2UI.dataset(contract, resolved)
        .merging(LiveryA2UI.themeValues(contract, argbByRole: roles)) { _, role in role },
      // Bound, but nothing there yet: A2UI's loading state. One the agent left out is its mistake.
      pending: LiveryA2UI.agentInputs(contract).contains { key, spec in
        spec.required && spec.default == nil && node.properties[key] != nil && resolved[key] == nil
      },
      refusedTemplate: refused,
      revision: host.revision)
  }

  private func plan(_ request: Request) async {
    guard request.query.widthDp != nil else { return }
    if request.pending { result = nil; return }
    if request.refusedTemplate {
      // Never another template in place of the one the agent named.
      return fall("this client plays no named or inline documents")
    }
    let extra = await host.templateValues(colorScheme)
    var planned = await host.livery.planner.forAppData(request.query, data: request.data, extra: extra)
    guard !Task.isCancelled else { return }
    switch planned {
    case .ready(var plan):
      plan.decisionIdOverride = "a2ui:\(surface.surfaceID)/\(node.id)"
      planned = .ready(plan)
      reported = nil
      result = planned
    case .fallback(let reason):
      // The planner's reason doesn't say which value was wrong; the agent needs to know.
      if case .invalid(let problems) = ContractBinder.bind(contract, request.data) {
        fall("invalid data: " + problems.map { "\($0.name): \($0.message)" }.joined(separator: ", "))
      } else {
        fall(reason)
      }
    }
  }

  private func fall(_ reason: String) {
    result = .fallback(reason)
    if reported != reason { report("\(node.type) (\(contract.ref)): \(reason)") }
    reported = reason
  }

  // MARK: Values

  /// The agent's inputs and lists as A2UI resolved them; nothing for one that has no value yet.
  private var resolvedValues: [String: LiveryJSON] {
    _ = unsetBooleans
    var out: [String: LiveryJSON] = [:]
    for key in Array(contract.inputs.keys) + Array(contract.lists.keys) {
      switch node.properties[key] {
      case let b as DataBinding<String>: out[key] = b.value.map { .string($0) }
      case let b as DataBinding<Double>: out[key] = b.value.map { .double($0) }
      case let b as DataBinding<Bool>: out[key] = isUnset(b) ? nil : b.value.map { .bool($0) }
      case let b as DataBinding<A2UIJSONValue>: out[key] = b.value.map { LiveryJSON($0) }
      default: break
      }
    }
    return out.filter { $0.value != .null }
  }

  private func isUnset(_ binding: DataBinding<Bool>) -> Bool {
    guard case .path(let path) = binding.identity else { return false }
    return (surface.dataModel.get(path) ?? .null) == .null
  }

  private var currentUnsetBooleans: Set<String> {
    Set(contract.inputs.keys.filter { (node.properties[$0] as? DataBinding<Bool>).map(isUnset) ?? false })
  }

  /// Where the agent bound `input`, the only place a value can be written back to.
  private func path(of input: String) -> String? {
    switch node.properties[input] {
    case let b as DataBinding<String>: if case .path(let p) = b.identity { return p }
    case let b as DataBinding<Double>: if case .path(let p) = b.identity { return p }
    case let b as DataBinding<Bool>: if case .path(let p) = b.identity { return p }
    default: break
    }
    return nil
  }

  // MARK: Actions

  /// Every kind the contract declares goes to `perform`, once `ActionGate` has passed the action.
  private var router: ActionRouter {
    let handler: ActionRouter.Handler = { plan, action, args in await perform(plan, action, args) }
    return ActionRouter(
      handlers: Dictionary(contract.actions.values.map { ($0.kind, handler) }, uniquingKeysWith: { a, _ in a }),
      urlAllowed: host.urlAllowed, events: host.livery.events)
  }

  /// A `set` writes its value back (and then tells the agent, if it wired it); any other action goes
  /// to the agent when it wired it, and otherwise to the app's handler for its kind.
  private func perform(_ plan: RenderPlan, _ action: String, _ all: [String: String]) async {
    // The agent sees only the arguments the contract declares; the app's handlers get them all.
    let args = ActionGate.check(plan.contract, action, all).args
    guard let spec = plan.contract.actions[action] else { return }
    let wired = node.dictionary(for: LiveryA2UI.actions)?[action] as? ResolvedAction
    if spec.kind == ActionKinds.set { write(plan, action, spec, args) }
    if let wired {
      send(wired, action, args)
    } else if spec.kind == ActionKinds.set || spec.kind == ActionKinds.track {
      return
    } else if let handler = host.appActions[spec.kind] {
      await handler(plan, action, all)
    } else {
      emitError(plan, action, "no handler for \(spec.kind)")
    }
  }

  private func write(_ plan: RenderPlan, _ action: String, _ spec: ActionSpec, _ args: [String: String]) {
    guard let input = spec.input, let type = contract.inputs[input]?.type else { return }
    guard let path = path(of: input), let value = args["value"].flatMap({ LiveryA2UI.writable($0, type) }) else {
      let why = "\(node.type).\(input) is not bound to a data-model path, so \(action) can't write it"
      report(why)
      return emitError(plan, action, why)
    }
    do {
      try surface.dataModel.setThrowing(path, value: value.a2ui)
    } catch {
      report("\(node.type): \(action) can't write \(path): \(error)")
    }
  }

  /// Sends the agent's own action, with the template's checked arguments in its event's context.
  /// `ResolvedAction` can't take extra context, so this sends the action as the agent wrote it, and
  /// A2UI resolves the paths in it.
  private func send(_ wired: ResolvedAction, _ action: String, _ args: [String: String]) {
    let id = wired.sourceComponentID ?? node.id
    guard let written = surface.componentsModel.get(id)?.properties[LiveryA2UI.actions]?.objectValue?[action] else { return }
    let payload = LiveryA2UI.eventPayload(LiveryJSON(written), args: args)
    if !payload.shadowed.isEmpty {
      report("\(node.type): the event context names the template's own arguments \(payload.shadowed)")
    }
    let scope = wired.dataContextPath ?? "/"
    do {
      try surface.dispatchAction(
        payload.action.a2ui, sourceComponentID: id, scope: scope,
        index: scope.split(separator: "/").last.flatMap { Int($0) }, userActivation: true)
    } catch {
      report("\(node.type): \(action): \(error)")
    }
  }

  /// Tells the agent, as A2UI reports its own errors.
  private func report(_ message: String) {
    surface.actionHandler?.handle(
      error: .generic(GenericError(code: "LIVERY_ERROR", surfaceID: surface.surfaceID, message: message, version: surface.protocolVersion)),
      from: surface.surfaceID)
  }

  private func emitError(_ plan: RenderPlan, _ action: String, _ detail: String) {
    host.livery.events(TemplateEvent(
      type: .error, atEpochMs: Int64(Date().timeIntervalSince1970 * 1000), decisionId: plan.decisionId,
      designId: plan.template.entry.designId, sha256: plan.template.entry.sha256, action: action, detail: detail))
  }
}
