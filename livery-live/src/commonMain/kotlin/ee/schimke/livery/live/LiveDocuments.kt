package ee.schimke.livery.live

import ee.schimke.composeai.rcdata.RcDataFlattener
import ee.schimke.composeai.rcdata.RcJson
import ee.schimke.composeai.rcdata.RcStructuredData
import ee.schimke.composeai.rcplayer.protocol.RcDocument
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcWireExtensions
import ee.schimke.livery.protocol.TemplateEntry
import kotlinx.serialization.json.JsonObject
import okio.ByteString
import okio.ByteString.Companion.toByteString

/** Whether this is a live template: one only an app with [LiveContract.PROFILE] is given. */
@ExperimentalLiveryLive
val TemplateEntry.isLive: Boolean get() = LiveContract.PROFILE in target.profiles

/** A live template's document, outside a [LiveSlot]. */
@ExperimentalLiveryLive
object LiveDocuments {
  private val WIRE = RcWireExtensions(RcStructuredData)

  /**
   * [bytes] with [data] written into it: a plain document any player draws, for a review's picture or
   * a surface that has no structured data (a widget). It shows this data only.
   */
  fun flatten(bytes: ByteString, data: JsonObject): ByteString {
    val root = RcJson.parse(data.toString())
    return RcDocumentCodec.encode(RcDataFlattener { root }.flatten(decode(bytes))).toByteString()
  }

  /** [bytes] with the operations that read its data, which the codec alone passes over. */
  fun decode(bytes: ByteString): RcDocument = RcDocumentCodec.decode(bytes.toByteArray(), WIRE)
}
