package ee.schimke.livery.live

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ee.schimke.composeai.rcdata.RcDataChange
import ee.schimke.composeai.rcdata.RcDataFeed
import ee.schimke.composeai.rcdata.RcDataScalar
import ee.schimke.composeai.rcdata.RcDataStep
import ee.schimke.composeai.rcdata.RcJson
import ee.schimke.composeai.rcdata.compose.RcDataSources
import ee.schimke.composeai.rcreactive.RcRow
import ee.schimke.composeai.rcreactive.rcRowChanges
import ee.schimke.livery.client.BindResult
import ee.schimke.livery.client.BindingProblem
import ee.schimke.livery.client.ContractBinder
import ee.schimke.livery.protocol.InputSpec
import ee.schimke.livery.protocol.ValueType
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive

/** What came of [LiveData.show]. */
sealed interface LiveUpdate {
  /** The [changes] that made the last dataset this one; none when they say the same. */
  data class Shown(val changes: List<RcDataChange>) : LiveUpdate

  /** Refused by the contract, as any dataset is: the last valid one stays. */
  data class Invalid(val problems: List<BindingProblem>) : LiveUpdate
}

/**
 * One slot's dataset while it changes. The app gives a whole dataset each time its query answers
 * ([show]); this finds what changed, so a template redraws one row for a change of one row.
 *
 * The same gate as any other dataset: [ContractBinder]. Use it on the main thread, where the slot is.
 */
@Stable
class LiveData(val contract: LiveContract) {
  /** The last valid dataset; null until there is one. Compose observes it. */
  var current: JsonObject? by mutableStateOf(null)
    private set

  internal val sources = RcDataSources(formats = listOf(RcJson))
  private var feed: RcDataFeed? = null
  private var shown: JsonObject = JsonObject(emptyMap())
  private var rows: Map<String, List<RcRow>> = emptyMap()

  fun show(data: JsonObject): LiveUpdate {
    if (data == current) return LiveUpdate.Shown(emptyList())
    val bound = ContractBinder.bind(contract.contract, data)
    if (bound is BindResult.Invalid) return LiveUpdate.Invalid(bound.problems)
    val next = filled(data)
    val nextRows = contract.contract.lists.keys.associateWith { list ->
      val before = rows[list].orEmpty().associateBy { it.key }
      (next.getValue(list) as JsonArray).map { row(list, it as JsonObject, before) }
    }
    for ((list, found) in nextRows) {
      val twice = found.groupingBy { it.key }.eachCount().filterValues { it > 1 }.keys
      if (twice.isNotEmpty()) return LiveUpdate.Invalid(twice.map { BindingProblem(list, "two rows have the key $it") })
    }
    val last = feed
    val changes = if (last == null) emptyList() else changes(next, nextRows)
    val made =
      if (last == null) RcDataFeed(LiveContract.SOURCE, RcJson, RcJson.parse(next.toString()), keep = 1)
      else if (changes.isEmpty()) last
      else last.changed(changes)
    if (made !== last) made.since(last?.revision)?.let(sources::apply)
    feed = made
    shown = next
    rows = nextRows
    current = data
    return LiveUpdate.Shown(changes)
  }

  private fun changes(next: JsonObject, nextRows: Map<String, List<RcRow>>): List<RcDataChange> = buildList {
    for (name in contract.contract.inputs.keys) {
      val value = next.getValue(name)
      if (shown[name] != value) add(RcDataChange.Put(listOf(RcDataStep.Field(name)), value.toString().encodeToByteArray()))
    }
    for ((name, after) in nextRows) {
      addAll(rcRowChanges(listOf(RcDataStep.Field(name)), contract.key(name), rows[name].orEmpty(), after, RcJson))
    }
  }

  /** [data] with the contract's defaults, and every name it declares: what a template may read. */
  private fun filled(data: JsonObject): JsonObject {
    fun fill(specs: Map<String, InputSpec>, from: JsonObject) =
      specs.mapValues { (name, spec) -> from[name]?.takeUnless { it is JsonNull } ?: spec.default ?: JsonNull }
    return JsonObject(
      fill(contract.contract.inputs, data) +
        contract.contract.lists.mapValues { (name, list) ->
          JsonArray((data[name] as? JsonArray).orEmpty().map { JsonObject(fill(list.item, it as JsonObject)) })
        },
    )
  }

  /** The row [item] is; the one it was [before] when it says the same, which costs nothing to compare. */
  private fun row(list: String, item: JsonObject, before: Map<String, RcRow>): RcRow {
    val key = item.getValue(contract.keys.getValue(list)).jsonPrimitive.content
    val bytes = item.toString().encodeToByteArray()
    before[key]?.takeIf { it.bytes.contentEquals(bytes) }?.let { return it }
    val specs = contract.contract.lists.getValue(list).item
    return RcRow(key, bytes, item.entries.mapNotNull { (name, value) -> scalar(specs.getValue(name), value)?.let { RcDataStep.Field(name) to it } }.toMap())
  }

  /** [value] as one a change can carry alone; null for one that takes the row again (a long, nothing). */
  private fun scalar(spec: InputSpec, value: JsonElement): RcDataScalar? {
    val p = (value as? JsonPrimitive)?.takeUnless { it is JsonNull } ?: return null
    return when (spec.type) {
      ValueType.String, ValueType.Color, ValueType.Image -> RcDataScalar.Text(p.content)
      ValueType.Bool -> p.booleanOrNull?.let(RcDataScalar::Boolean)
      ValueType.Int -> p.content.toIntOrNull()?.let(RcDataScalar::Integer)
      ValueType.Float, ValueType.Long -> null
    }
  }
}
