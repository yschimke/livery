@file:Suppress("RestrictedApi", "RestrictedApiAndroidX")

package ee.schimke.livery.widgets.wear

import android.app.PendingIntent
import android.content.Context
import android.os.Bundle
import android.util.Log
import androidx.glance.wear.GlanceWearWidget
import androidx.glance.wear.WearWidgetBrush
import androidx.glance.wear.WearWidgetData
import androidx.glance.wear.WearWidgetDocument
import androidx.glance.wear.core.ContainerInfo
import androidx.glance.wear.core.RendererVersion
import androidx.glance.wear.core.WearWidgetParams
import androidx.glance.wear.core.WearWidgetRawContent
import ee.schimke.composeai.rcplayer.edit.RcDisplay
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcOpcodes
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.composeai.rcwidget.RcWearContainerType
import ee.schimke.composeai.rcwidget.RcWearFrame
import ee.schimke.livery.client.CacheOnly
import ee.schimke.livery.client.EventSink
import ee.schimke.livery.client.PlanResult
import ee.schimke.livery.client.RenderPlan
import ee.schimke.livery.client.TemplateQuery
import ee.schimke.livery.client.ImageResolver
import ee.schimke.livery.instantiate.CachedImages
import ee.schimke.livery.instantiate.InstantiateResult
import ee.schimke.livery.instantiate.WidgetTap
import ee.schimke.livery.instantiate.WidgetTextImages
import ee.schimke.livery.instantiate.withTextImages
import ee.schimke.livery.protocol.PlayerCapabilities
import ee.schimke.livery.protocol.Surfaces
import ee.schimke.livery.protocol.Target
import ee.schimke.livery.protocol.TemplateEvent
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A widget's container on this watch, and the query its template is chosen with: the container
 * type is the template's `wear:small` / `wear:large` target, its size the size it fits.
 *
 * [frame] is the canvas the host draws the document over ([LiveryWearWidget.canvasOf]), the one
 * size the template is chosen for, laid out at and captured with. It is what the host reported,
 * except in API 37's compatibility tile.
 */
data class WearWidgetSlot(
  val instanceId: Int,
  val frame: RcWearFrame,
  val caps: PlayerCapabilities,
  /**
   * True when the widget asks again because the chosen design couldn't be drawn: [query] then
   * ignores its `designId`, so the plan falls back to the automatic design, never to nothing.
   */
  val automaticOnly: Boolean = false,
) {
  internal var namedDesign = false
    private set

  /** The query for this slot; [minor] is the contract minor the app implements (TemplateQuery.minor). */
  fun query(contract: String, designId: String? = null, minor: Int? = null): TemplateQuery {
    if (designId != null) namedDesign = true
    return TemplateQuery(contract, caps, widthDp = frame.widthDp.toInt(), heightDp = frame.heightDp.toInt(), designId = designId.takeUnless { automaticOnly }, minor = minor)
  }

  companion object {
    fun containerOf(type: RcWearContainerType): String = when (type) {
      RcWearContainerType.SMALL -> CONTAINER_SMALL
      RcWearContainerType.LARGE -> CONTAINER_LARGE
    }

    const val CONTAINER_SMALL: String = "wear:small"
    const val CONTAINER_LARGE: String = "wear:large"
  }
}

/**
 * A Glance Wear widget drawn from a Livery template.
 *
 * For each render the host asks for: [plan] chooses the template and data for the widget's
 * container (usually `SlotPlanner.forAppData` / `forDecision` with [WearWidgetSlot.query], over a
 * repository whose blobs the phone synced or an LTE watch fetched; never waiting on the network);
 * the template is instantiated for this container on this watch (values and images written in,
 * the container's padding, corners and fill from the host, density folded in, the Wear widget
 * profile's rewrites); and its taps become `PendingIntent`s from [tapIntent], one per distinct tap.
 *
 * A template that can't be drawn renders [fallback] instead, which is never nothing, and one the
 * watch's renderer is too old for renders [rendererUpdateNeeded].
 *
 * Subclass once per container type, and declare a `GlanceWearWidgetService` for each in the
 * manifest with a `wearwidget-provider` descriptor naming that type, as Glance Wear requires.
 */
abstract class LiveryWearWidget : GlanceWearWidget() {
  /** The template and data for this widget, or a fallback. */
  protected abstract suspend fun plan(context: Context, slot: WearWidgetSlot): PlanResult

  /**
   * The app's image resolver. A render draws only images already on the watch; one that lacks an
   * image draws [fallback], fetches it in the background, and asks the host to render again.
   */
  protected abstract fun images(context: Context): ImageResolver

  /**
   * The `PendingIntent` a tap sends: usually a broadcast or an activity in the app that runs
   * [tap]'s contract action ([ee.schimke.livery.client.ActionRouter]) with its arguments. Each
   * needs its own request code or data so the system keeps them apart; [index] is unique per
   * widget render.
   */
  protected abstract fun tapIntent(context: Context, instanceId: Int, index: Int, tap: WidgetTap): PendingIntent

  /** What to draw when no template can be (no blob yet, bad data, a template the host can't play). */
  protected abstract fun fallback(context: Context, slot: WearWidgetSlot, reason: String): WearWidgetData

  /**
   * What to draw when the watch's renderer is too old for the widget: a line asking to update it.
   * The renderer comes from the Play Store, so this is for a watch that hasn't updated yet, or
   * hasn't restarted since. It is drawn for a template with operations the renderer doesn't list,
   * and for a [fallback] Glance Wear won't capture for this renderer, which would otherwise crash
   * the app. An override must keep to the operations every renderer has
   * (`RendererVersion.SAFE_FALLBACK_SUPPORTED_OPERATIONS`), plain text and boxes among them.
   */
  protected open fun rendererUpdateNeeded(context: Context, slot: WearWidgetSlot): WearWidgetData = RendererUpdatePrompt.widget(context, slot.frame)

  /**
   * What this host plays: Glance Wear's profile, a baked dark theme (a widget can't take the app's
   * live theme), and this [container]. Override to raise the level for a known watch. Its
   * `maxBytes` bounds the *template*, which may hold every state's branch; the host is handed only
   * the instantiated document, held to [documentMaxBytes].
   */
  protected open fun capabilities(context: Context, container: String): PlayerCapabilities =
    PlayerCapabilities(
      Surfaces.WEAR_WIDGET, maxRcApiLevel = 7, profiles = setOf(PROFILE), livePush = false,
      themes = setOf(Target.baked(dark = true)), container = container, maxBytes = DEFAULT_TEMPLATE_MAX_BYTES,
    )

  /** The largest document the host is handed, after the values are written in. */
  protected open val documentMaxBytes: Long = DEFAULT_MAX_BYTES

  /** The container's fill for this widget (a state tint), or null for the template's own. */
  protected open fun containerArgb(context: Context, slot: WearWidgetSlot): Int? = null

  /**
   * Static text to draw as images once the values are written in, for what the watch's text
   * renderer can't show: a catalog's own font, by default. Null, as here, leaves every text to the watch.
   *
   * ```
   * override suspend fun textImages(context: Context, slot: WearWidgetSlot, plan: RenderPlan) =
   *   WidgetTextImages(RcComposeTextRasterizer(context, resources.typefaces(plan.template)))
   * ```
   *
   * Runs as [plan] does, without waiting on the network: a font not on the watch yet is fetched
   * after this render. A text whose font can't be had stays text, and so does all of it when the
   * result would pass [documentMaxBytes] or this throws.
   */
  protected open suspend fun textImages(context: Context, slot: WearWidgetSlot, plan: RenderPlan): WidgetTextImages? = null

  protected open val events: EventSink = EventSink { }

  override suspend fun provideWidgetData(context: Context, params: WearWidgetParams): WearWidgetData {
    val canvas = params.onCanvas()
    val data = provideOnCanvas(context, canvas)
    if (canvas === params) return data
    // Glance Wear captures with the params the host sent; what was planned for the canvas, the
    // app's fallback too, is captured at the canvas.
    return object : WearWidgetData {
      override suspend fun captureRawContent(context: Context, params: WearWidgetParams, isPreview: Boolean): WearWidgetRawContent =
        data.captureRawContent(context, canvas, isPreview)
    }
  }

  private suspend fun provideOnCanvas(context: Context, params: WearWidgetParams): WearWidgetData {
    val frame = frameOf(params)
    val slot = WearWidgetSlot(params.instanceId.id, frame, capabilities(context, WearWidgetSlot.containerOf(frame.type)))
    // Planning downloads nothing here (CacheOnly): a template not on the watch yet is fetched
    // after this render, like a missing image at capture.
    val cacheOnly = CacheOnly()
    val plan = try {
      withContext(cacheOnly) { plan(context, slot) }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.w(TAG, "widget ${slot.instanceId}: plan failed", e)
      return fallbackData(context, slot, e.message ?: "plan failed")
    }
    // Fetched whether or not the plan found something to draw: an older cached or bundled version
    // may play now while the newer one it skipped is still owed.
    if (cacheOnly.misses > 0) retryAfter(context, params) { cacheOnly.fetchMissed() }
    return when (plan) {
      is PlanResult.Fallback -> fallbackData(context, slot, plan.reason)
      is PlanResult.Ready -> TemplateData(slot, plan.plan)
    }
  }

  /** The app's [fallback], or [rendererUpdateNeeded] when the watch's renderer is too old for that as well. */
  private fun fallbackData(context: Context, slot: WearWidgetSlot, reason: String): WearWidgetData {
    val data = fallback(context, slot, reason)
    return object : WearWidgetData {
      override suspend fun captureRawContent(context: Context, params: WearWidgetParams, isPreview: Boolean): WearWidgetRawContent = try {
        data.captureRawContent(context, params, isPreview)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        // Glance Wear throws for an operation the renderer doesn't list. If the newest renderer's
        // list is no help, the fallback itself is at fault, and the app should hear of it.
        if (runCatching { data.captureRawContent(context, params.withRenderer(RendererVersion.MAX_RENDERER_VERSION), isPreview) }.isFailure) throw e
        Log.w(TAG, "widget ${slot.instanceId}: the renderer is too old for the fallback", e)
        rendererUpdateNeeded(context, slot).captureRawContent(context, params, isPreview)
      }
    }
  }

  /**
   * The instantiated template. Instantiation runs at capture, where Glance Wear hands over the
   * frame it records for this widget; any failure there still draws [fallback].
   */
  private inner class TemplateData(private val slot: WearWidgetSlot, private val plan: RenderPlan) : WearWidgetData {
    override suspend fun captureRawContent(context: Context, params: WearWidgetParams, isPreview: Boolean): WearWidgetRawContent {
      // Glance Wear's own capture of an empty container: its header (canvas, density, profile)
      // and extras are exactly what this widget's document carries.
      val empty = WearWidgetDocument(WearWidgetBrush.Companion) {}.captureRawContent(context, params, isPreview)
      val header = RcDocumentCodec.decode(empty.rcDocument, RcWireLimits()).header
      val resources = context.resources
      val display = RcDisplay(resources.displayMetrics.density, resources.configuration.fontScale)
      var rendererTooOld = false
      suspend fun instantiate(p: RenderPlan): InstantiateResult {
        val images = CachedImages(images(context))
        val r = images.instantiator.instantiateForWear(
          p.template.bytes, p.bindings, slot.frame, display,
          header = header, containerArgb = containerArgb(context, slot), maxBytes = documentMaxBytes,
        )
        // An image not on the watch yet: fetch it after this render, then draw the template.
        if (r is InstantiateResult.Failed && !isPreview && images.misses.isNotEmpty()) retryAfter(context, params) { images.fetchMissed() }
        val unlisted = (r as? InstantiateResult.Ok)?.let { unlisted(it, params.rendererVersion) }.orEmpty()
        rendererTooOld = unlisted.isNotEmpty()
        return if (rendererTooOld) InstantiateResult.Failed("the watch's renderer ${params.rendererVersion.let { "${it.major}.${it.minor}.${it.revision}" }} lacks operations $unlisted") else r
      }
      var result = instantiate(plan)
      var drawn = plan
      val planTooOld = rendererTooOld
      // A design the app chose that can't be drawn falls back to the automatic design, never to
      // nothing. A decision's or feed item's template stays exact.
      if (result is InstantiateResult.Failed && plan.decision == null && plan.feedItem == null && slot.namedDesign) {
        val automatic = runCatching { withContext(CacheOnly()) { plan(context, slot.copy(automaticOnly = true)) } }.getOrNull()
        if (automatic is PlanResult.Ready) {
          val retried = instantiate(automatic.plan)
          if (retried is InstantiateResult.Ok) { result = retried; drawn = automatic.plan }
        }
      }
      val ok = when (result) {
        is InstantiateResult.Failed -> {
          Log.w(TAG, "widget ${slot.instanceId}: ${result.reason}")
          events.emit(event(TemplateEvent.Type.Fallback, result.reason))
          val instead = if (planTooOld) rendererUpdateNeeded(context, slot) else fallbackData(context, slot, result.reason)
          return instead.captureRawContent(context, params, isPreview)
        }
        is InstantiateResult.Ok -> withTextImages(context, params, result, drawn, display)
      }
      val extras = Bundle(empty.extras)
      if (ok.taps.isNotEmpty()) {
        val intents = Bundle()
        ok.taps.forEachIndexed { i, tap -> intents.putParcelable(i.toString(), tapIntent(context, slot.instanceId, i, tap)) }
        extras.putBundle(PENDING_INTENTS, intents)
      }
      // No Impression: handing the host a document isn't drawing it, and the host doesn't say
      // when the widget is on screen (PROTOCOL.md §8).
      return WearWidgetRawContent(ok.bytes.toByteArray(), extras, empty.widgetTitle)
    }

    /** [ok] with the texts [textImages] asks for drawn, or [ok] itself. */
    private suspend fun withTextImages(context: Context, params: WearWidgetParams, ok: InstantiateResult.Ok, plan: RenderPlan, display: RcDisplay): InstantiateResult.Ok = try {
      val cacheOnly = CacheOnly()
      val texts = withContext(cacheOnly) { textImages(context, slot, plan) }
      if (cacheOnly.misses > 0) retryAfter(context, params) { cacheOnly.fetchMissed() }
      if (texts == null) ok else withContext(Dispatchers.Default) { ok.withTextImages(texts, slot.frame, display, documentMaxBytes) }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.w(TAG, "widget ${slot.instanceId}: its text stays text", e)
      ok
    }

    private fun event(type: TemplateEvent.Type, detail: String?) = TemplateEvent(
      type, System.currentTimeMillis(), plan.decision?.placement, plan.decisionId,
      plan.feedItem?.id, plan.template.entry.designId, plan.template.entry.sha256, detail = detail, experiments = plan.experiments,
    )
  }

  /** Runs [fetch] off this render, and asks the host to render [params]' widget again when it got something. */
  private fun retryAfter(context: Context, params: WearWidgetParams, fetch: suspend () -> Boolean) {
    val app = context.applicationContext
    scope.launch {
      if (runCatching { fetch() }.getOrDefault(false)) runCatching { triggerUpdate(app, params.instanceId) }
    }
  }

  companion object {
    /**
     * The extras key under which Glance Wear's host finds a widget's `PendingIntent`s, by index
     * (Glance Wear's internal `WearWidgetCapture.PENDING_INTENT_KEY`).
     */
    const val PENDING_INTENTS: String = "pending_intents"

    /** The profile a Wear widget template targets. */
    const val PROFILE: String = "glance-wear"

    /** A Wear widget document's comfortable size. */
    const val DEFAULT_MAX_BYTES: Long = 100_000

    /** A template, before instantiation: room for a branch per state. */
    const val DEFAULT_TEMPLATE_MAX_BYTES: Long = 500_000

    /**
     * What a renderer plays without listing it. Core text: the renderer Wear OS 7 shipped with
     * (1.6.1), which lists nothing, draws it (seen on an emulator).
     */
    private val UNLISTED_BUT_PLAYED = setOf(RcOpcodes.CORE_TEXT)

    /** The operations of [document] that [renderer] would refuse, and draw nothing for. An empty list is no limit, as Glance Wear takes it. */
    private fun unlisted(document: InstantiateResult.Ok, renderer: RendererVersion): List<Int> =
      if (renderer.supportedOperations.isEmpty()) emptyList() else RcDocumentCodec.decode(document.bytes.toByteArray(), RcWireLimits()).operations.map { it.opcode }.distinct()
        .filter { it !in renderer.supportedOperations && it !in UNLISTED_BUT_PLAYED }

    private const val TAG = "LiveryWearWidget"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /**
     * The canvas the host draws [params]' document over. A widget container's is what it reports,
     * its padding inside it. API 37's compatibility tile reports the rectangle inside the padding
     * and paints the document over the whole tile: seen on a 240 dp round watch as 165.6 × 114.2272 dp
     * with 8 dp a side, drawn over 181.6 × 130.2272 dp. [params] are the host's own: give this
     * a canvas already and a tile is widened twice.
     */
    fun canvasOf(params: WearWidgetParams): RcWearFrame = frameOf(params.onCanvas())

    private fun WearWidgetParams.withRenderer(renderer: RendererVersion) = WearWidgetParams(
      instanceId, containerType, widthDp, heightDp, horizontalPaddingDp, verticalPaddingDp, cornerRadiusDp, renderer,
    )

    /** The one place a reported size becomes the canvas's; [this] when they are the same. */
    private fun WearWidgetParams.onCanvas(): WearWidgetParams {
      if (containerType != ContainerInfo.CONTAINER_TYPE_TILE_COMPAT) return this
      val reported = frameOf(this)
      return WearWidgetParams(
        instanceId, containerType, reported.outerWidthDp, reported.outerHeightDp,
        horizontalPaddingDp, verticalPaddingDp, cornerRadiusDp, rendererVersion,
      )
    }

    /** The host's frame for [params], as it reports it and rc-widget-core reads it; [canvasOf] is what it draws over. */
    fun frameOf(params: WearWidgetParams): RcWearFrame = RcWearFrame(
      type = RcWearContainerType.ofGlance(params.containerType) ?: RcWearContainerType.LARGE,
      widthDp = params.widthDp,
      heightDp = params.heightDp,
      horizontalPaddingDp = params.horizontalPaddingDp,
      verticalPaddingDp = params.verticalPaddingDp,
      cornerRadiusDp = params.cornerRadiusDp,
    )
  }
}
