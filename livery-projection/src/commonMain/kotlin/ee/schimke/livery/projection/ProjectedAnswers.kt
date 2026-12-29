package ee.schimke.livery.projection

import ee.schimke.livery.client.AnswerReader
import ee.schimke.livery.client.ContractDataset
import ee.schimke.livery.client.OptionalSlots
import ee.schimke.livery.client.PlacementAnswer
import ee.schimke.livery.protocol.Manifest
import kotlinx.serialization.json.JsonObject

/**
 * Reads a server's answer for [OptionalSlots] with the catalog's projections (PROTOCOL.md §9): a kind of
 * card the app was released without draws as soon as its projection and design are published. [context]
 * is what the app adds beside the answer's value (why an action was refused, say).
 */
class ProjectedAnswers(
  private val projector: Projector = Projector(),
  private val context: (PlacementAnswer) -> JsonObject = { JsonObject(emptyMap()) },
) : AnswerReader {
  override fun read(manifest: Manifest, answer: PlacementAnswer): ContractDataset? =
    (projector.project(manifest, answer.kind, answer.value, context(answer)) as? ProjectionResult.Ok)
      ?.projected?.let { ContractDataset(it.contract.ref, it.data, it.facts) }
}
