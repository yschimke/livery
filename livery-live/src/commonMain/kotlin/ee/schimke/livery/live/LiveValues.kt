package ee.schimke.livery.live

import androidx.compose.runtime.Composable
import ee.schimke.composeai.rccreation.compose.action.RemoteAction
import ee.schimke.composeai.rccreation.compose.layout.RemoteComposable
import ee.schimke.composeai.rccreation.compose.state.RemoteBoolean
import ee.schimke.composeai.rccreation.compose.state.RemoteFloat
import ee.schimke.composeai.rccreation.compose.state.RemoteInt
import ee.schimke.composeai.rccreation.compose.state.RemoteString
import ee.schimke.composeai.rcdata.RcDataStep
import ee.schimke.composeai.rcdata.RcJson
import ee.schimke.composeai.rcdata.creation.RcDataNames
import ee.schimke.composeai.rcdata.creation.RemoteData
import ee.schimke.composeai.rcdata.creation.RemoteForEach
import ee.schimke.composeai.rcdata.creation.hostAction
import ee.schimke.composeai.rcdata.creation.rememberDataSource
import ee.schimke.composeai.rcdata.creation.size
import ee.schimke.composeai.rcdata.creation.value
import ee.schimke.livery.capture.cmp.LiveryValues
import ee.schimke.livery.protocol.ContractAction
import ee.schimke.livery.protocol.ContractInput
import ee.schimke.livery.protocol.ContractList
import ee.schimke.livery.protocol.InputSpec
import ee.schimke.livery.protocol.ValueType
import kotlin.reflect.KClass
import kotlin.reflect.KProperty1
import kotlinx.serialization.json.JsonPrimitive

/**
 * What a live template reads, checked against its [contract] while it is captured, as
 * [LiveryValues] checks a flat one: a list is repeated by the document itself, however many rows the
 * data has, and a row's action carries the row.
 *
 * [host] is for what isn't the app's data: the `theme.*` colours, and actions no row is part of.
 */
class LiveValues internal constructor(val contract: LiveContract, private val data: RemoteData<Any>) {
  val host: LiveryValues = LiveryValues(contract.contract)
  private val root = LivePart(contract.contract.inputs, data, "")

  fun string(input: ContractInput): RemoteString = root.string(own(input))
  fun int(input: ContractInput): RemoteInt = root.int(own(input))
  fun float(input: ContractInput): RemoteFloat = root.float(own(input))
  fun bool(input: ContractInput): RemoteBoolean = root.bool(own(input))

  /** How many rows [list] has. */
  fun count(list: ContractList): RemoteInt = rows(list).size

  /** Lays out [content] for each row of [list]. What it remembers is each row's own, by the list's key. */
  @Composable
  @RemoteComposable
  fun forEach(list: ContractList, content: @RemoteComposable @Composable (row: LiveRow) -> Unit) {
    val spec = contract.contract.lists.getValue(list.name)
    RemoteForEach(rows(list)) { item -> content(LiveRow(contract, list, item, LivePart(spec.item, item, "${list.name}."))) }
  }

  private fun rows(list: ContractList): RemoteData<List<Row>> {
    require(list.contract.ref == contract.contract.ref) { "$list is not of ${contract.contract.ref}" }
    return data.at(path(list.name))
  }

  private fun own(input: ContractInput): ContractInput = input.also {
    require(it.contract.ref == contract.contract.ref) { "$it is not of ${contract.contract.ref}" }
  }

  companion object {
    /** The live values of [contract], for the composable that is the template. */
    @Composable
    fun of(contract: LiveContract): LiveValues {
      require(contract.keys.values.distinct().size <= 1) { "${contract.contract.ref}: its lists have different keys, which a template can't say yet" }
      return LiveValues(contract, rememberDataSource(LiveContract.SOURCE, RcJson, KeyedRows(contract.keys.values.firstOrNull().orEmpty())))
    }
  }
}

/** One row of a list, while the template is captured. */
class LiveRow internal constructor(
  private val contract: LiveContract,
  private val list: ContractList,
  private val item: RemoteData<Row>,
  private val part: LivePart,
) {
  fun string(field: ContractInput): RemoteString = part.string(own(field))
  fun int(field: ContractInput): RemoteInt = part.int(own(field))
  fun float(field: ContractInput): RemoteFloat = part.float(own(field))
  fun bool(field: ContractInput): RemoteBoolean = part.bool(own(field))

  /**
   * The contract's [action] on this row: each argument it declares is the row's field of that name.
   * The row reaches the app whole, so nothing is put together, or escaped, in the document.
   */
  fun action(action: ContractAction): RemoteAction {
    require(action.contract.ref == contract.contract.ref) { "$action is not of ${contract.contract.ref}" }
    val missing = action.spec.args.filter { (name, arg) -> arg.required && name !in list.spec.item }.keys
    require(missing.isEmpty()) { "${action.name} needs $missing, which a row of ${list.name} doesn't have" }
    return hostAction(action.name, item)
  }

  private fun own(field: ContractInput): ContractInput = field.also { list.field(it.name) }
}

/** A row of a list. Never made: a [RemoteData]'s type, and the property that stands for its key. */
internal class Row private constructor(val key: String)

/** Rows known by their field [key]; equal when it is the same one, as a remembered source needs. */
private data class KeyedRows(private val key: String) : RcDataNames {
  override fun step(property: KProperty1<*, *>): RcDataStep = RcDataStep.Field(key)

  override fun key(type: KClass<*>): KProperty1<*, *>? = (Row::key).takeIf { type == Row::class && key.isNotEmpty() }
}

/** The values [specs] declare, in one object of the data. */
internal class LivePart(private val specs: Map<String, InputSpec>, private val data: RemoteData<Any>, private val at: String) {
  fun string(input: ContractInput): RemoteString =
    data.at<String>(path(checked(input, ValueType.String, ValueType.Long).name)).asText((input.spec.default as? JsonPrimitive)?.content.orEmpty())

  fun int(input: ContractInput): RemoteInt = data.at<Int>(path(checked(input, ValueType.Int).name)).value

  fun float(input: ContractInput): RemoteFloat = data.at<Float>(path(checked(input, ValueType.Float).name)).value

  fun bool(input: ContractInput): RemoteBoolean = data.at<Boolean>(path(checked(input, ValueType.Bool).name)).value

  private fun checked(input: ContractInput, vararg types: ValueType): ContractInput {
    val spec = requireNotNull(specs[input.name]) { "no $at${input.name}" }
    require(spec.type in types) { "$at${input.name} is ${spec.type}, not ${types.joinToString(" or ")}" }
    return input
  }
}

private fun path(name: String): String = ".[${JsonPrimitive(name)}]"
