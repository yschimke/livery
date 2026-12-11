package ee.schimke.livery.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * A projection (PROTOCOL.md §9): how data an app hands over raw, of a kind it may never have heard
 * of, becomes a [contract]'s dataset, so a catalog can draw it in an app released before it. An
 * app says what it has as a [kind] (its own word: an AT Protocol collection, an embed type, an API's
 * object type) and the value as JSON; the projection's CEL expressions read it as `value`, and the
 * app's own `context` beside it, and write the contract's inputs and lists.
 *
 * Livery gives kinds no meaning. Whatever a projection writes still passes `ContractBinder`, so a
 * projection can make a card say something, never make it do something the contract doesn't allow.
 */
@Serializable
data class Projection(
  val id: String,
  /** The kind of value it reads, as the app names it: matched exactly. */
  val kind: String,
  /** The contract (`id@major`) whose dataset it writes. */
  val contract: String,
  /** A CEL guard: the projection applies only when it is true. Absent means always. */
  val `when`: String? = null,
  /** Contract input → CEL expression. A result of `optional.none()` leaves the input unset. */
  val inputs: Map<String, String> = emptyMap(),
  /** Contract list → CEL expression giving a list of maps, one per item. */
  val lists: Map<String, String> = emptyMap(),
  /** Fact name → CEL expression giving a string: facts for design selection (§2.3, §5.1). */
  val facts: Map<String, String> = emptyMap(),
  /** Among projections of one kind that apply, the highest priority wins, then the lowest id. */
  val priority: Int = 0,
  /** Example values the publisher projects and binds before it signs anything. */
  val examples: Map<String, ProjectionExample> = emptyMap(),
  val revoked: Boolean = false,
)

/** A [Projection]'s example: a value of its kind and the app context beside it. */
@Serializable
data class ProjectionExample(
  val value: JsonElement,
  val context: JsonObject = JsonObject(emptyMap()),
)
