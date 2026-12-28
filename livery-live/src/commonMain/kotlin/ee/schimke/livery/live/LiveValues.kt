package ee.schimke.livery.live

import androidx.compose.runtime.Composable
import ee.schimke.composeai.rccreation.compose.action.RemoteAction
import ee.schimke.composeai.rcdata.RcJson
import ee.schimke.composeai.rcdata.creation.RemoteData
import ee.schimke.composeai.rcdata.creation.hostAction
import ee.schimke.composeai.rcdata.creation.rememberDataSource
import ee.schimke.livery.capture.cmp.LiveryValues
import ee.schimke.livery.protocol.ContractAction

/**
 * What a live template reads. [data] is the dataset, as rc-players' structured data of the contract's
 * own class: `val RemoteData<Agenda>.title by Agenda::title` names a part of it, and
 * `RemoteForEach(v.data.talks) { talk -> … }` lays out a list's rows, known by the contract's key.
 * What a template reads is checked against the contract when it is captured ([LiveTemplates.problems]).
 *
 * [host] is for what isn't the app's data: the `theme.*` colours, and actions no row is part of.
 */
class LiveValues<T : Any> internal constructor(val data: RemoteData<T>, val host: LiveryValues) {
  companion object {
    /** The live values of [contract], for the composable that is the template. */
    @Composable
    fun <T : Any> of(contract: LiveContractDef<T>): LiveValues<T> =
      LiveValues(rememberDataSource(LiveContract.SOURCE, RcJson, contract.names), LiveryValues(contract.live.contract))
  }
}

/**
 * The contract's [action] on this row: each argument it declares is the row's field of that name. The
 * row reaches the app whole, so nothing is put together, or escaped, in the document.
 */
fun RemoteData<*>.action(action: ContractAction): RemoteAction = hostAction(action.name, this)
