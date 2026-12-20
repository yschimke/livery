import Foundation

/// What a slot asks for (docs/PROTOCOL.md §5).
public struct TemplateQuery: Codable, Sendable, Equatable {
  public var contract: String
  public var caps: PlayerCapabilities
  public var widthDp: Int?
  public var heightDp: Int?
  public var designId: String?
  public var variant: String?
  public var theme: String?
  public var tags: [String: String]
  /// The contract minor the app implements; templates needing a newer one are skipped. Nil accepts any.
  public var minor: Int?
  /// What the slot draws, in the app's words; a design with an audience is automatic only for facts it matches (§5.2).
  public var facts: [String: String]

  public init(contract: String, caps: PlayerCapabilities, widthDp: Int? = nil, heightDp: Int? = nil, designId: String? = nil, variant: String? = nil, theme: String? = nil, tags: [String: String] = [:], minor: Int? = nil, facts: [String: String] = [:]) {
    self.contract = contract; self.caps = caps; self.widthDp = widthDp; self.heightDp = heightDp
    self.designId = designId; self.variant = variant; self.theme = theme; self.tags = tags; self.minor = minor
    self.facts = facts
  }
  private enum CodingKeys: String, CodingKey { case contract, caps, widthDp, heightDp, designId, variant, theme, tags, minor, facts }
  public init(from decoder: Decoder) throws {
    let c = try decoder.container(keyedBy: CodingKeys.self)
    contract = try c.decode(String.self, forKey: .contract); caps = try c.decode(PlayerCapabilities.self, forKey: .caps)
    widthDp = try c.decodeIfPresent(Int.self, forKey: .widthDp); heightDp = try c.decodeIfPresent(Int.self, forKey: .heightDp)
    designId = try c.decodeIfPresent(String.self, forKey: .designId); variant = try c.decodeIfPresent(String.self, forKey: .variant)
    theme = try c.decodeIfPresent(String.self, forKey: .theme); minor = try c.decodeIfPresent(Int.self, forKey: .minor)
    tags = try c.decodeIfPresent([String: String].self, forKey: .tags) ?? [:]
    facts = try c.decodeIfPresent([String: String].self, forKey: .facts) ?? [:]
  }

}

/// Pure selection over a manifest: the same answer as the Kotlin `TemplateSelector`.
public enum TemplateSelector {
  /// §5.1: whether `t` may play for `query`. Exact references pass this same check.
  public static func eligible(_ manifest: Manifest, _ t: TemplateEntry, _ query: TemplateQuery) -> Bool {
    guard let design = manifest.designs.first(where: { $0.id == t.designId && !$0.revoked && $0.contract == query.contract }) else { return false }
    return !t.revoked && t.contract == query.contract
      && (query.minor.map { t.requiresMinor <= $0 } ?? true)
      && t.bytes <= query.caps.maxBytes
      && query.caps.features.isSuperset(of: t.features)
      && t.target.themeFits(query.caps, wanted: query.theme)
      && t.target.fits(query.caps, widthDp: query.widthDp, heightDp: query.heightDp)
      && query.tags.allSatisfy { t.tags[$0.key] == $0.value || design.tags[$0.key] == $0.value }
  }

  /// §5.2. `automatic` says which designs may be chosen without being named (`Always` or installed).
  public static func select(_ manifest: Manifest, _ query: TemplateQuery, automatic: (Design) -> Bool = { _ in true }, allowNonAutomaticVariant: Bool = false) -> TemplateEntry? {
    let candidates = manifest.templates.filter { eligible(manifest, $0, query) }
    if candidates.isEmpty { return nil }
    let designs = Dictionary(manifest.designs.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })

    func best(_ of: [TemplateEntry]) -> TemplateEntry? {
      of.min { a, b in
        if a.target.rcApiLevel != b.target.rcApiLevel { return a.target.rcApiLevel > b.target.rcApiLevel }
        let am = query.theme != nil && a.target.theme == query.theme, bm = query.theme != nil && b.target.theme == query.theme
        if am != bm { return am }
        if a.target.size.span != b.target.size.span { return a.target.size.span < b.target.size.span }
        return a.sha256 < b.sha256
      }
    }
    if let id = query.designId, let e = best(candidates.filter { $0.designId == id }) { return e }
    // A design that isn't automatic plays only when named (above) or picked by an arm (by id or variant).
    let auto = candidates.filter {
      designs[$0.designId].map { d in
        (d.automatic || (allowNonAutomaticVariant && query.variant != nil && d.variant == query.variant)) && automatic(d)
      } ?? false
    }
    func byVariant(_ of: [TemplateEntry]) -> TemplateEntry? {
      func inVariant(_ v: String) -> [TemplateEntry] { of.filter { designs[$0.designId]?.variant == v } }
      if let v = query.variant, let e = best(inVariant(v)) { return e }
      return best(inVariant(Design.defaultVariant)) ?? best(of)
    }
    // Designs made for these facts first, the best-ranked audience only; then designs for everyone.
    // A design with an audience the facts don't match is never picked automatically.
    let targeted = auto.filter { !(designs[$0.designId]?.audience.isEmpty ?? true) }
    let general = auto.filter { designs[$0.designId]?.audience.isEmpty ?? false }
    let ranked = targeted.compactMap { e in designs[e.designId]?.audienceRank(query.facts).map { (e, $0) } }
    if let top = ranked.map({ $0.1 }).max(), let e = byVariant(ranked.filter { $0.1 == top }.map { $0.0 }) { return e }
    return byVariant(general)
  }

  /// §5.4: the first of `queries` that has a template, with its index (most specific first: this
  /// talk, its track, its category, then none).
  public static func selectFirst(_ manifest: Manifest, _ queries: [TemplateQuery], automatic: (Design) -> Bool = { _ in true }, allowNonAutomaticVariant: Bool = false) -> (index: Int, entry: TemplateEntry)? {
    for (i, q) in queries.enumerated() {
      if let e = select(manifest, q, automatic: automatic, allowNonAutomaticVariant: allowNonAutomaticVariant) { return (i, e) }
    }
    return nil
  }
}
