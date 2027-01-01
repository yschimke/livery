package ee.schimke.livery.live.capture

import androidx.compose.runtime.Composable
import ee.schimke.composeai.rccreation.compose.action.RemoteAction
import ee.schimke.composeai.rcdata.RcDataStep
import ee.schimke.composeai.rcdata.RcJson
import ee.schimke.composeai.rcdata.creation.RcDataNames
import ee.schimke.composeai.rcdata.creation.RemoteData
import ee.schimke.composeai.rcdata.creation.hostAction
import ee.schimke.composeai.rcdata.creation.rememberDataSource
import ee.schimke.livery.capture.cmp.LiveryValues
import ee.schimke.livery.live.ExperimentalLiveryLive
import ee.schimke.livery.live.LiveContract
import ee.schimke.livery.live.LiveContractDef
import ee.schimke.livery.protocol.ContractAction
import kotlin.reflect.KClass
import kotlin.reflect.KProperty1

/**
 * What a live template reads. [data] is the dataset, as rc-players' structured data of the contract's
 * own class: `val RemoteData<Agenda>.title by Agenda::title` names a part of it, and
 * `RemoteForEach(v.data.talks) { talk -> … }` lays out a list's rows, known by the contract's key.
 * What a template reads is checked against the contract when it is captured ([LiveTemplates.problems]).
 *
 * [host] is for what isn't the app's data: the `theme.*` colours, and actions no row is part of.
 */
@ExperimentalLiveryLive
class LiveValues<T : Any> internal constructor(val data: RemoteData<T>, val host: LiveryValues) {
  companion object {
    /** The live values of [contract], for the composable that is the template. */
    @Composable
    fun <T : Any> of(contract: LiveContractDef<T>): LiveValues<T> =
      LiveValues(rememberDataSource(LiveContract.SOURCE, RcJson, names(contract)), LiveryValues(contract.live.contract))
  }
}

/**
 * The contract's [action] on this row: each argument it declares is the row's field of that name. The
 * row reaches the app whole, so nothing is put together, or escaped, in the document.
 */
@ExperimentalLiveryLive
fun RemoteData<*>.action(action: ContractAction): RemoteAction = hostAction(action.name, this)

/** Each property under its own name, and each list's rows known by the key the contract declares. */
private fun names(contract: LiveContractDef<*>): RcDataNames = object : RcDataNames {
  override fun step(property: KProperty1<*, *>): RcDataStep = RcDataStep.Field(property.name)

  override fun key(type: KClass<*>): KProperty1<*, *>? = contract.key(type)
}
