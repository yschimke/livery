import Foundation

public struct DecisionContext: Codable, Sendable {
  public var nowEpochMs: Int64
  public var platform: String
  public var locale: String
  public var appVersion: Int64
  /// Stable, app-scoped, resettable; used only for sticky rollout buckets.
  public var bucketingId: String
  public var segments: Set<String>

  public init(nowEpochMs: Int64, platform: String = "ios", locale: String, appVersion: Int64, bucketingId: String, segments: Set<String> = []) {
    self.nowEpochMs = nowEpochMs; self.platform = platform; self.locale = locale
    self.appVersion = appVersion; self.bucketingId = bucketingId; self.segments = segments
  }
  private enum CodingKeys: String, CodingKey { case nowEpochMs, platform, locale, appVersion, bucketingId, segments }
  public init(from decoder: Decoder) throws {
    let c = try decoder.container(keyedBy: CodingKeys.self)
    nowEpochMs = try c.decodeIfPresent(Int64.self, forKey: .nowEpochMs) ?? 0
    platform = try c.decode(String.self, forKey: .platform); locale = try c.decode(String.self, forKey: .locale)
    appVersion = try c.decode(Int64.self, forKey: .appVersion); bucketingId = try c.decode(String.self, forKey: .bucketingId)
    segments = try c.decodeIfPresent(Set<String>.self, forKey: .segments) ?? []
  }

}

public protocol FrequencyStore: Sendable {
  func impressions(_ ruleId: String, since: Int64) async -> Int
  func record(_ ruleId: String, at: Int64) async
}

public actor MemoryFrequencyStore: FrequencyStore {
  private var log: [String: [Int64]] = [:]
  public init() {}
  public func impressions(_ ruleId: String, since: Int64) -> Int { log[ruleId]?.filter { $0 >= since }.count ?? 0 }
  public func record(_ ruleId: String, at: Int64) { log[ruleId, default: []].append(at) }
}

/// Who decides an experiment's arm: `LocalBucketing` by default, or a remote service. Return an arm id
/// of the experiment, or nil when there's no answer; never wait on the network.
public protocol ExperimentAssigner: Sendable {
  func assign(_ experiment: Experiment, context: DecisionContext) async -> String?
}

/// Sticky, offline assignment (§8.1): enrolled when `bucket(id, bucketingId) < allocationBasisPoints`,
/// in the arm whose cumulative weight covers `bucket(id + "#arm", bucketingId) × total / 10000`.
public struct LocalBucketing: ExperimentAssigner {
  public init() {}
  public func assign(_ experiment: Experiment, context: DecisionContext) async -> String? { Self.assignNow(experiment, context) }

  public static func assignNow(_ e: Experiment, _ c: DecisionContext) -> String? {
    guard running(e, c) else { return nil }
    let arms = e.arms.filter { $0.weight > 0 }
    let total = arms.reduce(Int64(0)) { $0 + Int64($1.weight) }
    let allocation = min(max(e.allocationBasisPoints, 0), 10_000)
    guard total > 0, allocation > 0, let last = arms.last else { return nil }
    guard LocalRulesDecider.bucket(e.id, c.bucketingId) < allocation else { return nil }
    let position = Int64(LocalRulesDecider.bucket(e.id + "#arm", c.bucketingId)) * total / 10_000
    var upTo: Int64 = 0
    for arm in arms {
      upTo += Int64(arm.weight)
      if position < upTo { return arm.id }
    }
    return last.id
  }

  public static func running(_ e: Experiment, _ c: DecisionContext) -> Bool {
    if let s = e.startEpochMs, c.nowEpochMs < s { return false }
    if let end = e.endEpochMs, c.nowEpochMs >= end { return false }
    return e.conditions.matches(c)
  }
}

extension Conditions {
  public func matches(_ c: DecisionContext) -> Bool {
    if !platforms.isEmpty && !platforms.contains(c.platform) { return false }
    if !locales.isEmpty && !locales.contains(where: { c.locale == $0 || c.locale.hasPrefix("\($0)-") }) { return false }
    if let v = minAppVersion, c.appVersion < v { return false }
    if let v = maxAppVersion, c.appVersion > v { return false }
    if !segments.isSubset(of: c.segments) { return false }
    if !excludeSegments.isDisjoint(with: c.segments) { return false }
    return true
  }
}

/// What the rules on the device say about a placement, before anything is asked of a server (§8.4).
public enum SlotContent: Sendable {
  /// Nothing can show here.
  case no
  /// The catalog itself has something to show.
  case always(Decision)
  /// Only the app's server knows; `otherwise` is for when it has nothing.
  case maybe(AskRule, otherwise: Decision?)
}

/// The manifest's placement rules evaluated on the device (docs/PROTOCOL.md §8).
public struct LocalRulesDecider: Sendable {
  public let frequency: FrequencyStore
  public let experiments: ExperimentAssigner
  public init(frequency: FrequencyStore = MemoryFrequencyStore(), experiments: ExperimentAssigner = LocalBucketing()) {
    self.frequency = frequency; self.experiments = experiments
  }

  public func decide(_ placement: String, in manifest: Manifest?, context c: DecisionContext) async -> Decision? {
    await rule(placement, manifest, c, []).map(decision)
  }

  /// Whether `placement` has something to show: no, always, or only the server knows (§8.4). `uncapped`
  /// names the rules and asks (`ask:<id>`) whose caps don't count now, for one already on screen.
  public func content(_ placement: String, in manifest: Manifest?, context c: DecisionContext, uncapped: Set<String> = []) async -> SlotContent {
    let rule = await rule(placement, manifest, c, uncapped)
    var asks: [AskRule] = []
    for a in manifest?.asks ?? [] where a.placement == placement {
      if await applies("ask:\(a.id)", a.startEpochMs, a.endEpochMs, a.conditions, a.rollout, a.arm, a.frequency, c, manifest, uncapped) { asks.append(a) }
    }
    let ask = asks.max(by: { a, b in a.priority != b.priority ? a.priority < b.priority : a.id > b.id })
    if let ask, rule.map({ ask.priority > $0.priority }) ?? true { return .maybe(ask, otherwise: rule.map(decision)) }
    if let rule { return .always(decision(rule)) }
    return .no
  }

  private func rule(_ placement: String, _ manifest: Manifest?, _ c: DecisionContext, _ uncapped: Set<String>) async -> PlacementRule? {
    var eligible: [PlacementRule] = []
    for r in manifest?.placements ?? [] where r.placement == placement {
      if await applies(r.id, r.startEpochMs, r.endEpochMs, r.conditions, r.rollout, r.arm, r.frequency, c, manifest, uncapped) { eligible.append(r) }
    }
    return eligible.max(by: { a, b in a.priority != b.priority ? a.priority < b.priority : a.id > b.id })
  }

  private func decision(_ rule: PlacementRule) -> Decision {
    Decision(
      placement: rule.placement, decisionId: "local:\(rule.id)", template: rule.template, data: rule.data,
      tracking: rule.tracking, experiments: experimentsOf(rule), presentation: rule.presentation, screens: rule.screens)
  }

  private func experimentsOf(_ rule: PlacementRule) -> [String: String] {
    var e: [String: String] = [:]
    if let ro = rule.rollout { e[ro.experiment] = ro.arm }
    if let a = rule.arm { e[a.experiment] = a.arm }
    return e
  }

  public func recordImpression(_ d: Decision, at: Int64) async {
    if d.decisionId.hasPrefix("local:") { await frequency.record(String(d.decisionId.dropFirst(6)), at: at) }
  }

  private func applies(
    _ key: String, _ start: Int64?, _ end: Int64?, _ conditions: Conditions, _ rollout: Rollout?, _ arm: ArmRef?, _ cap: FrequencyCap?,
    _ c: DecisionContext, _ m: Manifest?, _ uncapped: Set<String>
  ) async -> Bool {
    if let start, c.nowEpochMs < start { return false }
    if let end, c.nowEpochMs >= end { return false }
    if !conditions.matches(c) { return false }
    if let ref = arm {
      guard let e = m?.experiments.first(where: { $0.id == ref.experiment }), LocalBucketing.running(e, c) else { return false }
      if await experiments.assign(e, context: c) != ref.arm { return false }
    }
    if let ro = rollout {
      let b = Self.bucket(ro.experiment, c.bucketingId)
      if !(b >= ro.fromBasisPoints && b < ro.toBasisPoints) { return false }
    }
    if let cap, !uncapped.contains(key) {
      if await frequency.impressions(key, since: c.nowEpochMs - cap.perSeconds * 1000) >= cap.maxImpressions { return false }
    }
    return true
  }

  /// FNV-1a 32 of `<experiment>:<id>` (UTF-8), unsigned, modulo 10000.
  public static func bucket(_ experiment: String, _ id: String) -> Int {
    var h: UInt32 = 0x811C_9DC5
    for b in "\(experiment):\(id)".utf8 { h ^= UInt32(b); h = h &* 0x0100_0193 }
    return Int(h % 10_000)
  }
}

/// Seasons, experiments, variants or designs the user turned off locally.
public struct DesignOptOut: Equatable, Sendable {
  public var experiments: Set<String>
  public var variants: Set<String>
  public var designs: Set<String>
  public var themes: Set<String>

  public init(experiments: Set<String> = [], variants: Set<String> = [], designs: Set<String> = [], themes: Set<String> = []) {
    self.experiments = experiments; self.variants = variants; self.designs = designs; self.themes = themes
  }

  public func excludes(_ experimentId: String, arm: Arm, contract: String, designVariant: (String) -> String? = { _ in nil }) -> Bool {
    if experiments.contains(experimentId) { return true }
    if let d = arm.designs[contract] {
      if designs.contains(d) { return true }
      if let v = designVariant(d), variants.contains(v) { return true }
    }
    if let v = arm.variants[contract], variants.contains(v) { return true }
    return false
  }

  public func excludesTheme(_ experimentId: String, arm: Arm) -> Bool {
    if experiments.contains(experimentId) { return true }
    if let t = arm.theme, themes.contains(t) { return true }
    return false
  }

  public static let none = DesignOptOut()
}

/// A user's arm of a season or experiment over the host app's theme (`ThemePack` id or group).
public struct ThemeArm: Equatable, Sendable {
  public var experiment: String
  public var arm: String
  public var theme: String?

  public init(experiment: String, arm: String, theme: String? = nil) {
    self.experiment = experiment; self.arm = arm; self.theme = theme
  }

  public static func choose(_ experiments: [Experiment], context: DecisionContext,
                            optOut: DesignOptOut = .none,
                            assign: (Experiment) async -> String?) async -> ThemeArm? {
    for e in experiments {
      guard e.arms.contains(where: { $0.theme != nil }), LocalBucketing.running(e, context) else { continue }
      if optOut.experiments.contains(e.id) { continue }
      guard let id = await assign(e), let arm = e.arms.first(where: { $0.id == id }) else { continue }
      if optOut.excludesTheme(e.id, arm: arm) { continue }
      return ThemeArm(experiment: e.id, arm: arm.id, theme: arm.theme)
    }
    return nil
  }
}

/// A user's arm of an experiment over a contract's design or variant (§8.1). When both `designId`
/// and `variant` are nil (a control), that user draws the usual choice and still carries the arm.
public struct DesignArm: Equatable, Sendable {
  public var experiment: String
  public var arm: String
  public var designId: String?
  public var variant: String?

  public init(experiment: String, arm: String, designId: String? = nil, variant: String? = nil) {
    self.experiment = experiment; self.arm = arm; self.designId = designId; self.variant = variant
  }

  /// §8.1: only experiments with an arm that names a design or variant for `contract` apply; the
  /// first of those, in manifest order, that is running, not opted out, and gives the user an arm
  /// (`assign`) decides. Pinned with Kotlin by `conformance/design-arms.json`.
  public static func choose(_ experiments: [Experiment], contract: String, context: DecisionContext,
                            optOut: DesignOptOut = .none,
                            designVariant: (String) -> String? = { _ in nil },
                            assign: (Experiment) async -> String?) async -> DesignArm? {
    for e in experiments {
      guard e.arms.contains(where: { $0.designs[contract] != nil || $0.variants[contract] != nil }), LocalBucketing.running(e, context) else { continue }
      if optOut.experiments.contains(e.id) { continue }
      guard let id = await assign(e), let arm = e.arms.first(where: { $0.id == id }) else { continue }
      if optOut.excludes(e.id, arm: arm, contract: contract, designVariant: designVariant) { continue }
      return DesignArm(experiment: e.id, arm: arm.id, designId: arm.designs[contract], variant: arm.variants[contract])
    }
    return nil
  }
}

/// The manifest's experiments for one app (the Swift counterpart of the Kotlin `Experiments`): the
/// user's arm, the design arm a contract's slot draws, and one `Exposure` per experiment and arm the
/// first time it shapes what draws. Give views `sink` as their event sink so an `Impression` carrying
/// an arm reports it; a host that reports no impressions calls `exposed` when the user saw the plan.
public final class Experiments: @unchecked Sendable {
  private let manifest: @Sendable () async -> Manifest?
  private let context: @Sendable () async -> DecisionContext
  private let assigner: ExperimentAssigner
  private let events: EventSink
  private let optOut: @Sendable () async -> DesignOptOut
  private let lock = NSLock()
  private var seen: Set<String> = []

  public init(manifest: @escaping @Sendable () async -> Manifest?, context: @escaping @Sendable () async -> DecisionContext,
              assigner: ExperimentAssigner = LocalBucketing(), events: @escaping EventSink = { _ in },
              optOut: @escaping @Sendable () async -> DesignOptOut = { .none }) {
    self.manifest = manifest; self.context = context; self.assigner = assigner; self.events = events; self.optOut = optOut
  }

  /// The user's arm of `experimentId`, or nil when it isn't running for them.
  public func arm(_ experimentId: String) async -> String? {
    guard let e = await manifest()?.experiments.first(where: { $0.id == experimentId }) else { return nil }
    return await armOf(e, await context())
  }

  /// The user's design arm for `contract` (`id@major`), or nil to select as usual.
  public func designFor(_ contract: String) async -> DesignArm? {
    let ctx = await context()
    let excluded = await optOut()
    let m = await manifest()
    let experiments = m?.experiments ?? []
    return await DesignArm.choose(experiments, contract: contract, context: ctx, optOut: excluded,
                                  designVariant: { id in m?.design(id)?.variant }) { await self.armOf($0, ctx) }
  }

  /// The user's active theme arm (from a running season or experiment whose arm names a `theme`), or nil.
  public func themeFor() async -> ThemeArm? {
    let ctx = await context()
    let excluded = await optOut()
    let experiments = await manifest()?.experiments ?? []
    return await ThemeArm.choose(experiments, context: ctx, optOut: excluded) { await self.armOf($0, ctx) }
  }

  /// Milliseconds until `themeFor()` may answer differently as time passes, or nil when none is due.
  public func nextThemeChangeDelayMs() async -> Int64? {
    let now = await context().nowEpochMs
    let experiments = await manifest()?.experiments ?? []
    let next = experiments
      .filter { e in e.arms.contains { $0.theme != nil } }
      .flatMap { [$0.startEpochMs, $0.endEpochMs].compactMap { $0 } }
      .filter { $0 > now }
      .min()
    guard let next else { return nil }
    return max(1, next - now)
  }

  /// Whether the user explicitly opted out of `designId` (e.g. a design picked by a variant arm).
  func isDesignOptedOut(_ designId: String) async -> Bool {
    await optOut().designs.contains(designId)
  }

  /// Passes every event on, adding one `Exposure` the first time an arm's template draws.
  public var sink: EventSink {
    { [self] e in
      events(e)
      guard e.type == .impression else { return }
      for (experiment, arm) in e.experiments.sorted(by: { $0.key < $1.key }) {
        exposed(experiment, arm: arm, atEpochMs: e.atEpochMs, placement: e.placement, designId: e.designId)
      }
    }
  }

  /// Reports the exposure once per experiment and arm for this `Experiments`.
  public func exposed(_ experiment: String, arm: String, atEpochMs: Int64, placement: String? = nil, designId: String? = nil) {
    lock.lock()
    let fresh = seen.insert("\(experiment)\u{0}\(arm)").inserted
    lock.unlock()
    guard fresh else { return }
    events(TemplateEvent(type: .exposure, atEpochMs: atEpochMs, placement: placement, designId: designId, experiments: [experiment: arm]))
  }

  private func armOf(_ e: Experiment, _ ctx: DecisionContext) async -> String? {
    guard LocalBucketing.running(e, ctx), let id = await assigner.assign(e, context: ctx), e.arms.contains(where: { $0.id == id }) else { return nil }
    return id
  }
}

/// Contract query request (§8.3): device query and app context, with opaque agent parameters.
public struct DecisionRequest: Codable, Sendable {
  public var query: TemplateQuery
  public var params: [String: JSONValue]
  public var context: DecisionContext
  public init(query: TemplateQuery, params: [String: JSONValue], context: DecisionContext) {
    self.query = query; self.params = params; self.context = context
  }
}

public protocol Decider: Sendable {
  func decide(_ placement: String, context: DecisionContext) async -> Decision?
  func decide(_ request: DecisionRequest) async -> Decision?
}

public extension Decider {
  func decide(_ request: DecisionRequest) async -> Decision? { nil }
}
