package ee.schimke.livery.car

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Livery's car support is an experiment: what a layout can say, and this API, will change as we
 * learn what cars allow. It is not published.
 */
@RequiresOptIn("Livery's car support is experimental and will change.")
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY)
annotation class ExperimentalLiveryCar

/**
 * How one contract's data becomes a car screen: which list or grid sections, and what each item says
 * and does. Plain JSON, so an app can fetch a new one without a release. The car's host draws the
 * items, so a layout holds no colours, sizes or positions.
 *
 * Strings marked CEL are expressions in the subset projections use (docs/PROJECTIONS.md), over
 * `value` (the contract's dataset) and `context` (what the app adds); in a section with [CarSection.each]
 * also `item` and `index`. One that gives `optional.none()` leaves its field out.
 */
@ExperimentalLiveryCar
@Serializable
data class CarLayout(
  val id: String,
  /** The contract the layout is for: `home/controls@1`. */
  val contract: String,
  /** CEL, a string: the screen's title. */
  val title: String,
  val sections: List<CarSection>,
) {
  companion object {
    // Strict: a layout from a newer version of this experiment fails, and the next one is tried.
    private val json = Json

    /** Reads a layout; throws [IllegalArgumentException] when it isn't one. */
    fun parse(text: String): CarLayout = json.decodeFromString(serializer(), text)
  }
}

@ExperimentalLiveryCar
@Serializable
data class CarSection(
  val style: Style = Style.List,
  /** CEL, a string: the section's heading. */
  val heading: String? = null,
  /** CEL, a list: the section has one item for each entry. Without it, one item. */
  val each: String? = null,
  /** CEL, a bool: whether to keep an entry. */
  val `when`: String? = null,
  val item: Item,
) {
  @Serializable
  enum class Style {
    @SerialName("list") List,
    @SerialName("grid") Grid,
  }

  /** What one row or grid item shows, each field CEL giving a string. */
  @Serializable
  data class Item(
    val title: String,
    val text: String? = null,
    /** An image reference, which the app resolves to an icon. */
    val image: String? = null,
    val tap: Tap? = null,
  )

  /** One of the contract's actions, and CEL for its arguments. */
  @Serializable
  data class Tap(val action: String, val args: Map<String, String> = emptyMap())
}
