package ee.schimke.livery.live

import ee.schimke.composeai.rcdata.RcDataStep
import ee.schimke.livery.protocol.Contract
import ee.schimke.livery.protocol.ContractDef
import ee.schimke.livery.protocol.ContractInput
import ee.schimke.livery.protocol.ContractList
import ee.schimke.livery.protocol.ValueType

/**
 * A [contract] whose dataset a template reads as structured data, with the field that tells a row of
 * each of its lists from the others: what keeps a row's component, and what was tapped in it, with
 * the row when the list around it changes.
 *
 * [keys] is by list name. It is beside the contract, not in it, while this is a prototype: a
 * `ListSpec.key` would be a change of the protocol (docs/LIVE_DATA.md).
 */
class LiveContract(val contract: Contract, val keys: Map<String, String>) {
  constructor(def: ContractDef, vararg keys: Pair<ContractList, ContractInput>) :
    this(def.toContract(), keys.associate { (list, key) -> list.name to key.name })

  init {
    for (name in contract.lists.keys) require(name in keys) { "${contract.ref}: the list $name has no key" }
    for ((name, key) in keys) {
      val spec = requireNotNull(contract.lists[name]?.item?.get(key)) { "${contract.ref} has no $name.$key" }
      require(spec.type == ValueType.String && spec.required) { "${contract.ref}: the key $name.$key is a required string" }
    }
  }

  internal fun key(list: String): RcDataStep.Field = RcDataStep.Field(keys.getValue(list))

  companion object {
    /** The one source a live template reads: the contract's dataset, as JSON. */
    const val SOURCE: String = "livery"

    /** What a live template's `Target.profiles` name, and an app that can play one its capabilities. */
    const val PROFILE: String = "structured-data"

    /**
     * The tag a live template carries, and a slot asks for first. Selection has no preference between
     * two templates of one design that differ only by profile, so the slot's queries say it.
     */
    val TAG: Pair<String, String> = "data" to "live"
  }
}
