package ee.schimke.livery.live

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ee.schimke.composeai.rcdata.RcDataChange
import ee.schimke.composeai.rcdata.RcDataFeed
import ee.schimke.composeai.rcdata.RcDataStep
import ee.schimke.composeai.rcdata.RcJson
import ee.schimke.composeai.rcdata.compose.RcDataSources
import ee.schimke.composeai.rcreactive.rcJsonChanges
import ee.schimke.livery.client.BindResult
import ee.schimke.livery.client.BindingProblem
import ee.schimke.livery.client.ContractBinder
import ee.schimke.livery.protocol.InputSpec
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

/** What came of [LiveData.show]. */
@ExperimentalLiveryLive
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
@ExperimentalLiveryLive
class LiveData(val contract: LiveContract) {
  /** The last valid dataset; null until there is one. Compose observes it. */
  var current: JsonObject? by mutableStateOf(null)
    private set

  internal val sources = RcDataSources(formats = listOf(RcJson))
  private var feed: RcDataFeed? = null
  private var shown: JsonObject = JsonObject(emptyMap())
  private val keys = contract.keys.keys.associate { listOf<RcDataStep>(RcDataStep.Field(it)) to contract.key(it) }

  fun show(data: JsonObject): LiveUpdate {
    if (data == current) return LiveUpdate.Shown(emptyList())
    val bound = ContractBinder.bind(contract.contract, data)
    if (bound is BindResult.Invalid) return LiveUpdate.Invalid(bound.problems)
    val next = filled(data)
    val problems = contract.keys.flatMap { (list, key) ->
      val rows = (next.getValue(list) as JsonArray).groupingBy { (it as JsonObject).getValue(key).jsonPrimitive.content }.eachCount()
      rows.filterValues { it > 1 }.keys.map { BindingProblem(list, "two rows have the key $it") }
    }
    if (problems.isNotEmpty()) return LiveUpdate.Invalid(problems)
    val last = feed
    val changes = if (last == null) emptyList() else rcJsonChanges(shown, next, keys)
    val made =
      if (last == null) RcDataFeed(LiveContract.SOURCE, RcJson, RcJson.parse(next.toString()), keep = 1)
      else if (changes.isEmpty()) last
      else last.changed(changes)
    if (made !== last) made.since(last?.revision)?.let(sources::apply)
    feed = made
    shown = next
    current = data
    return LiveUpdate.Shown(changes)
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
}
