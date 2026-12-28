package ee.schimke.livery.live

import androidx.compose.runtime.Composable
import ee.schimke.composeai.rccreation.compose.action.RemoteAction
import ee.schimke.composeai.rccreation.compose.state.RemoteBoolean
import ee.schimke.composeai.rccreation.compose.state.RemoteFloat
import ee.schimke.composeai.rccreation.compose.state.RemoteInt
import ee.schimke.composeai.rccreation.compose.state.RemoteString
import ee.schimke.composeai.rcdata.RcDataStep
import ee.schimke.composeai.rcdata.RcJson
import ee.schimke.composeai.rcdata.creation.RcDataNames
import ee.schimke.composeai.rcdata.creation.RemoteData
import ee.schimke.composeai.rcdata.creation.hostAction
import ee.schimke.composeai.rcdata.creation.rememberDataSource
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
 * [LiveryValues] checks a flat one. A [list] is structured data: the document itself repeats it,
 * however many rows the data has, and a row's action carries the row.
 *
 * [host] is for what isn't the app's data: the `theme.*` colours, and actions no row is part of.
 */
class LiveValues internal constructor(val contract: LiveContract, private val data: RemoteData<Any>) {
  val host: LiveryValues = LiveryValues(contract.contract)
  private val root = LivePart(contract.contract.inputs, data)

  fun string(input: ContractInput): RemoteString = root.string(own(input))
  fun int(input: ContractInput): RemoteInt = root.int(own(input))
  fun float(input: ContractInput): RemoteFloat = root.float(own(input))
  fun bool(input: ContractInput): RemoteBoolean = root.bool(own(input))

  /**
   * The rows of [list], as the `T` a row is: `RemoteForEach(v.list<Talk>(c.talks)) { talk -> … }` lays
   * out each of them, `talk[Talk::name].value` is a field, and [action] sends the row to the app. The
   * list's key is the contract's, so the loop is given none.
   *
   * A property is the contract's field of its own name. What a template reads is checked when it is
   * captured, its types too ([LiveTemplates.problems]).
   */
  fun <T : Any> list(list: ContractList): RemoteData<List<T>> {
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

/**
 * The contract's [action] on this row: each argument it declares is the row's field of that name. The
 * row reaches the app whole, so nothing is put together, or escaped, in the document.
 */
fun RemoteData<*>.action(action: ContractAction): RemoteAction = hostAction(action.name, this)

/** Stands for a list's key, which the contract names and a row's class may not have. */
private class Row(val key: String)

/** Rows known by their field [key]; equal when it is the same one, as a remembered source needs. */
private data class KeyedRows(private val key: String) : RcDataNames {
  override fun step(property: KProperty1<*, *>): RcDataStep = RcDataStep.Field(if (property == Row::key) key else property.name)

  override fun key(type: KClass<*>): KProperty1<*, *>? = (Row::key).takeIf { key.isNotEmpty() }
}

/** The inputs [specs] declare, in the data. */
internal class LivePart(private val specs: Map<String, InputSpec>, private val data: RemoteData<Any>) {
  fun string(input: ContractInput): RemoteString =
    data.at<String>(path(checked(input, ValueType.String, ValueType.Long).name)).asText((input.spec.default as? JsonPrimitive)?.content.orEmpty())

  fun int(input: ContractInput): RemoteInt = data.at<Int>(path(checked(input, ValueType.Int).name)).value

  fun float(input: ContractInput): RemoteFloat = data.at<Float>(path(checked(input, ValueType.Float).name)).value

  fun bool(input: ContractInput): RemoteBoolean = data.at<Boolean>(path(checked(input, ValueType.Bool).name)).value

  private fun checked(input: ContractInput, vararg types: ValueType): ContractInput {
    val spec = requireNotNull(specs[input.name]) { "no ${input.name}" }
    require(spec.type in types) { "${input.name} is ${spec.type}, not ${types.joinToString(" or ")}" }
    return input
  }
}

private fun path(name: String): String = ".[${JsonPrimitive(name)}]"
