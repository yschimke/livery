package ee.schimke.livery.embed

import ee.schimke.livery.client.DecisionContext
import ee.schimke.livery.protocol.PlayerCapabilities
import ee.schimke.livery.protocol.Surfaces
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

internal val EmbedJson = Json { ignoreUnknownKeys = true; encodeDefaults = false; explicitNulls = false }

/** A session's configuration, as JavaScript and Dart send it: the catalog, who signs it, and what the app allows. */
@Serializable
data class EmbedConfig(
  /** The catalog's base URL: `manifest.json` is fetched from beside it. */
  val catalog: String,
  /** Trusted Ed25519 keys; with none, [unsigned] must be true. */
  val keys: List<Key> = emptyList(),
  /** Accept an unsigned catalog: a development build only. */
  val unsigned: Boolean = false,
  /** A catalog built into the app, played before (and without) any download: a folder of its assets. */
  val bundled: String? = null,
  val capabilities: PlayerCapabilities = PlayerCapabilities(Surfaces.IN_APP, maxRcApiLevel = 7, profiles = setOf("androidx")),
  /** What the app knows of itself and its user, for designs with an audience. An agent never sets these. */
  val facts: Map<String, String> = emptyMap(),
  /** Documents an agent sends with a message: refused unless set. */
  val agentBytes: AgentBytes? = null,
  /** Risky features a signed inline document may use (`shaders`, …). */
  val signedFeatures: Set<String> = emptySet(),
  /** Hosts images are fetched from directly; any other remote image goes through the catalog's proxy, if it names one. */
  val imageHosts: Set<String> = emptySet(),
  /** URL prefixes an `open-url` action may open. */
  val urlAllowlist: List<String> = emptyList(),
  /** Action kinds the app handles when an agent didn't wire them. */
  val appKinds: Set<String> = emptySet(),
  val decisionEndpoint: String? = null,
  val decisionContext: DecisionContext? = null,
) {
  @Serializable data class Key(val keyId: String, val publicKey: String, val contracts: Set<String> = emptySet())

  @Serializable data class AgentBytes(val contracts: Set<String>, val maxBytes: Int = 64 * 1024, val allowedKinds: Set<String> = emptySet())
}

/** What one native view shows: an app's slot ([contract]) or an agent's component ([component]). */
@Serializable
data class EmbedRequest(
  /** A contract the app fills itself: `promo/banner@1`. Every action it declares reaches the app. */
  val contract: String? = null,
  /** An A2UI component name from [LiveryEmbedSession.components]: `PromoBanner`. */
  val component: String? = null,
  /**
   * The contract's inputs and lists by name, and `design`, `variant`, `template` and `actions` as an
   * agent writes them (docs/A2UI.md).
   */
  val props: JsonObject = JsonObject(emptyMap()),
  /** Theme roles as `#RRGGBB` or `#AARRGGBB`; Material 3's baseline for the rest. */
  val theme: Map<String, String> = emptyMap(),
  /** `light` or `dark`; the system's when null. */
  val colorScheme: String? = null,
  /** Added to the session's [EmbedConfig.facts]. */
  val facts: Map<String, String> = emptyMap(),
  /** What the card's events carry; `a2ui:<surface>/<component>` for an agent's. */
  val decisionId: String? = null,
  /** Draw in the height the view has, which then also picks the design, rather than report the card's own. */
  val fillHeight: Boolean = false,
)
