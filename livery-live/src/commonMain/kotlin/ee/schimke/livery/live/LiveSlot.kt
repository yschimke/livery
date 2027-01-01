package ee.schimke.livery.live

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import ee.schimke.composeai.rcdata.RcDataEvent
import ee.schimke.composeai.rcdata.RcDataScalar
import ee.schimke.composeai.rcdata.RcDataStep
import ee.schimke.composeai.rcdata.RcDataType
import ee.schimke.composeai.rcdata.compose.RcDataExtension
import ee.schimke.composeai.rcdata.read
import ee.schimke.composeai.rcplayer.compose.LocalRcImageLoader
import ee.schimke.composeai.rcplayer.compose.RcComposePlayer
import ee.schimke.composeai.rcplayer.compose.RcDisplay
import ee.schimke.composeai.rcplayer.compose.RcPlayerExtensions
import ee.schimke.composeai.rcplayer.compose.RcPreparedDocument
import ee.schimke.composeai.rcplayer.edit.forDisplay
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.runtime.RcPlayerEvent
import ee.schimke.livery.client.LoadedTemplate
import ee.schimke.livery.client.PlanResult
import ee.schimke.livery.client.SlotPlanner
import ee.schimke.livery.client.TemplateQuery
import ee.schimke.livery.compose.LiveryHost
import ee.schimke.livery.compose.LiveryPlayer
import ee.schimke.livery.compose.LiverySlot
import ee.schimke.livery.compose.PlayerRequest
import ee.schimke.livery.compose.TemplateAction
import ee.schimke.livery.compose.toTemplateAction
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlinx.serialization.json.JsonObject

/** The dataset the slot around a template keeps showing. */
internal val LocalLiveData = staticCompositionLocalOf<LiveData?> { null }

/**
 * A slot over [data] that changes. An app that can play a live template gets it, planned once: from
 * then on a new dataset goes to the document, not through planning. Every other app, and one whose
 * catalog has none, gets the contract's ordinary template and plans again for each dataset, as any
 * slot does. [LiveryHost.player] has to be a [LivePlayer].
 *
 * [fallback] is drawn while [data] has nothing to show, too.
 */
@Composable
@ExperimentalLiveryLive
fun LiveSlot(
  data: LiveData,
  query: TemplateQuery,
  planner: SlotPlanner,
  host: LiveryHost,
  modifier: Modifier = Modifier,
  slotId: String? = null,
  fallback: @Composable (reason: String?) -> Unit = {},
) {
  val now = data.current ?: return fallback(null)
  // The dataset the slot was last planned for, while what it drew follows the data by itself.
  var follows by remember(data, query, host) { mutableStateOf<JsonObject?>(null) }
  val key = follows ?: now
  CompositionLocalProvider(LocalLiveData provides data) {
    LiverySlot(key = key, host = host, modifier = modifier, fallback = fallback, slotId = slotId, identity = data) {
      val live = query.copy(tags = query.tags + LiveContract.TAG)
      val result = planner.forAppData(listOf(live, query), key)
      follows = key.takeIf { (result as? PlanResult.Ready)?.plan?.template?.entry?.isLive == true }
      result
    }
  }
}

/**
 * Plays live templates over their slot's [LiveData], and every other template as Livery's own
 * Compose player does. One for a [LiveryHost].
 */
@OptIn(ExperimentalAtomicApi::class)
@ExperimentalLiveryLive
class LivePlayer : LiveryPlayer {
  override val id: String = "cmp-live"
  // The documents are decoded with an extension's operations, which Livery's own cache can't yet.
  override val usesPreparedDocument: Boolean get() = false

  private val prepared = AtomicReference<Map<Pair<String, RcDisplay?>, RcPreparedDocument>>(emptyMap())

  override suspend fun prepare(template: LoadedTemplate, display: RcDisplay?) {
    preparedFor(template, display)
  }

  override fun isPrepared(template: LoadedTemplate): Boolean = prepared.load().keys.any { it.first == template.entry.sha256 }

  private fun preparedFor(template: LoadedTemplate, display: RcDisplay?): RcPreparedDocument {
    // A live document plays as published: what is safe to fold isn't known with rows still to come.
    val key = template.entry.sha256 to display.takeUnless { template.entry.isLive }
    prepared.load()[key]?.let { return it }
    val document =
      if (template.entry.isLive) LiveDocuments.decode(template.bytes)
      else RcDocumentCodec.decode(template.bytes.toByteArray()).let { d -> display?.let { d.forDisplay(it.density, it.fontScale) } ?: d }
    val made = RcPreparedDocument(document)
    while (true) {
      val held = prepared.load()
      held[key]?.let { return it }
      if (prepared.compareAndSet(held, (held + (key to made)).entries.toList().takeLast(MAX_PREPARED).associate { it.toPair() })) return made
    }
  }

  @Composable
  override fun Play(request: PlayerRequest) {
    val density = LocalDensity.current
    val display = RcDisplay(density.density, density.fontScale)
    val document = remember(this, request.template.entry.sha256, display) { preparedFor(request.template, display) }
    val latest by rememberUpdatedState(request)
    val data = LocalLiveData.current
    val extensions = remember(data, request.template.entry.isLive) {
      if (data == null || !request.template.entry.isLive) RcPlayerExtensions.None
      else RcPlayerExtensions(RcDataExtension(data.sources, tellsCreator = false) { event -> event.toTemplateAction(data.contract)?.let(latest.onAction) })
    }
    CompositionLocalProvider(LocalRcImageLoader provides request.imageLoader) {
      RcComposePlayer(
        prepared = document,
        extensions = extensions,
        modifier = request.modifier,
        theme = request.theme,
        namedValues = request.values,
        onEvent = { e: RcPlayerEvent ->
          if (e is RcPlayerEvent.PlaybackFailure) latest.onFailure(e.reason, e.cause)
          else e.toTemplateAction(latest.template.contract)?.let(latest.onAction)
        },
        typefaces = request.typefaces,
      )
    }
  }

  private companion object {
    const val MAX_PREPARED = 32
  }
}

/** The contract's action a row was called with, its arguments the row's fields of those names; null for any other event. */
internal fun RcDataEvent.toTemplateAction(contract: LiveContract): TemplateAction? {
  val event = this as? RcDataEvent.Action ?: return null
  val declared = contract.contract.actions[event.name]?.args.orEmpty().keys
  val args = declared.mapNotNull { name ->
    (event.data?.read(listOf(RcDataStep.Field(name)), RcDataType.Text) as? RcDataScalar.Text)?.let { name to it.value }
  }
  return TemplateAction(event.name, args.toMap())
}
