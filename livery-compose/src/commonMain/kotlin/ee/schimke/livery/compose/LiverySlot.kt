package ee.schimke.livery.compose

import androidx.compose.runtime.DisposableEffect
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Mutex
import ee.schimke.livery.protocol.TemplateEvent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalDensity
import ee.schimke.composeai.rcplayer.compose.RcDisplay
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import ee.schimke.livery.client.CrashGuard
import ee.schimke.livery.client.DesignSummary
import ee.schimke.composeai.rcplayer.compose.RcPreparation
import ee.schimke.livery.client.PlanResult
import ee.schimke.livery.client.TemplateRepository

/**
 * A slot whose content Livery decides: [plan] is one of `SlotPlanner.forAppData`, `forDecision`
 * or `forFeedItem`, re-run whenever [key] changes (new data, a new decision, another item, a
 * chosen design: everything [plan] reads from the app) and whenever the repository's
 * [TemplateRepository.revision] does (a refreshed catalog, an install). While
 * it runs, and when it falls back, the slot draws [fallback]: the app's native version, or nothing.
 *
 * With a [slotId] that names this slot on the host (`home.top`, `home-feed`), the slot remembers
 * its answer per [key] in [LiveryHost.resources]: when it comes back (scrolled away and back, a
 * screen reopened), or after [LiveryResources.prepareSlot] with the same id and key, it draws that
 * answer on its first frame instead of [fallback], and replans behind it. Without one it starts
 * from [fallback] every time.
 *
 * A new answer replaces what the slot shows only once its template is ready to draw
 * ([LiveryResources.readyToDraw]: prepared off the main thread, fonts loaded), so the template
 * draws complete on the frame it appears and composition never prepares it.
 */
@Composable
fun LiverySlot(
  key: Any?,
  host: LiveryHost,
  modifier: Modifier = Modifier,
  /**
   * Drawn while the slot plans (`reason` null) and when it falls back (the reason). By default the
   * host's [LiveryHost.placeholder] while it plans, and nothing when it falls back.
   */
  fallback: @Composable (reason: String?) -> Unit = { reason ->
    if (reason == null) host.placeholder(LiveryPlaceholder(LocalLiverySlotId.current))
  },
  slotId: String? = null,
  /**
   * Which card this slot shows, when [key] also carries its data. While the identity is the same, new data (a changed
   * [key]) keeps the card the slot drew until the new answer is ready, and the player keeps its state: only what changed
   * animates, with no placeholder in between. A different identity is another card: the slot draws [fallback] while it
   * plans, and the player starts fresh, so document-local state (a selection, an input) never carries from one card to
   * the next. Defaults to [key]: every key is its own card, which is right when it names the item. A slot whose key carries
   * its data is better written `LiverySlot(item, data, …)`, which says which part is which.
   */
  identity: Any? = key,
  /**
   * The same plan from memory, when the app can: `SlotPlanner.forAppDataNow`. A slot whose [key] changes (new data) with it draws
   * the new answer in the composition that has the new data, in that frame, when it returns a plan whose template is ready to draw
   * (fonts and document in memory, as for every card after the first of its template); null, or a template not ready yet, plans
   * the usual way, a frame later. It runs in composition, so it must not suspend or read from disk.
   */
  planNow: (() -> PlanResult?)? = null,
  plan: suspend () -> PlanResult,
) {
  // A refreshed catalog or an install can change the answer, so the slot replans on either.
  val revision by host.repository.revision.collectAsState()
  // The display the template is prepared for, recorded so a host's warm-up prepares the same one.
  val display = rememberLiveryDisplay()
  SideEffect { host.resources.display = display }
  // The crash guard's claims this slot's plans took, for this key and revision: released when the slot
  // leaves or plans again (another key or revision), whether or not their cards drew, so a plan that
  // was superseded while it ran, and claims after, holds nothing.
  val claims = remember(key, host, slotId, revision) { DrawClaims() }
  DisposableEffect(claims) {
    onDispose { host.resources.firstFrameScope.launch { claims.leave { host.resources.releaseDraw(it) } } }
  }
  // Plans, and readies the answer's template to draw: what the slot waits for before it shows it.
  suspend fun planned(): PlanResult = plan().let { planned ->
    if (planned !is PlanResult.Ready) return@let planned
    val template = planned.plan.template
    // A template whose card took an earlier process down while it drew: reported once, and the app's
    // fallback drawn until a catalog replaces it (CrashGuard).
    if (host.resources.newlyQuarantined(template)) {
      val p = planned.plan
      host.events.emit(
        TemplateEvent(
          TemplateEvent.Type.Error, host.clock.nowEpochMs(), p.decision?.placement, p.decisionId, p.feedItem?.id,
          template.entry.designId, template.entry.sha256,
          detail = "${CrashGuard.CRASH_DETAIL_PREFIX} the app ended while its card drew; the fallback draws until the catalog changes it",
          experiments = p.experiments,
        ),
      )
    }
    // Readied as the host prepares: in the background on its context, or (a host that prepares in
    // composition) only its fonts, the document left for the card's own first composition.
    when (val preparation = host.preparation) {
      is RcPreparation.Background -> host.resources.readyToDraw(template, display, preparation.context)
      else -> runCatching { host.resources.typefaces(template) }
    }
    // A template whose bytes the player cannot play draws the app's fallback, never nothing.
    if (host.resources.cannotPlay(template)) return@let PlanResult.Fallback("${template.entry.designId} cannot be played")
    // About to draw: recorded first, so a card that takes the process down is not drawn again on the next launch. A plan
    // can finish after its slot has left (first-frame planning runs on in the background), so the slot holds the claim
    // and releases it when it leaves: a card that never drew is never suspected.
    // Not cancellable: a slot that leaves while the marker is written still holds, and so releases, its claim.
    withContext(NonCancellable) {
      if (host.resources.armDraw(template)) claims.claimed(template.entry.sha256) { host.resources.releaseDraw(it) }
    }
    planned
  }
  // A slot that already had an answer at this revision (scrolled back, reopened) draws it at once
  // rather than its fallback for a frame; it still replans, and a new answer replaces it. One with
  // none, before the screen's first frame, plans off the main thread and waits for it here, within
  // the host's first-frame budget, so the first frame has its card rather than its fallback.
  // A window that has drawn already (other content first, then this slot) is past its first frame.
  if (windowHasDrawn()) host.resources.firstFrameDrawn = true
  // What this slot last drew, kept across [key] changes while it is the same [identity]: new data for a slot that has an answer
  // draws that answer until the new one is ready, never the placeholder for the time it takes to plan (a flicker on every
  // update). Another identity is another card, and starts from the fallback.
  val lastDrawn = remember(host, slotId) { LastDrawn() }
  val first = remember(key, host, slotId) {
    val last = slotId?.let { host.resources.lastPlan(it, key, revision) }
    // New data planned from memory, drawn in this composition when its template is ready to draw.
    val now = if (last == null) planNow?.invoke()?.takeIf { it is PlanResult.Ready && host.resources.isReadyToDraw(it.plan.template, display) } else null
    val early = if (last == null && now == null) host.resources.beforeFirstFrame(host.firstFrameBudgetMillis) { planned() } else null
    val answer = last ?: now ?: early?.let { host.resources.awaitBeforeFirstFrame(host.firstFrameBudgetMillis, it) } ?: lastDrawn.ready?.takeIf { lastDrawn.identity == identity }
    FirstAnswer(mutableStateOf(answer), early, revision)
  }
  val state = first.state
  LaunchedEffect(state, revision) {
    // The plan started for the first frame, when it is for this revision, rather than a second one.
    val result = first.early?.takeIf { first.revision == revision }?.await() ?: planned()
    slotId?.let { host.resources.keepPlan(it, key, revision, result) }
    state.value = result
  }
  MarkFirstFrameDrawn(host.resources)
  val result = state.value
  // A fallback drawn means the card is gone: a later key must not bring it back.
  if (result is PlanResult.Ready) SideEffect { lastDrawn.ready = result; lastDrawn.identity = identity } else if (result is PlanResult.Fallback) SideEffect { lastDrawn.ready = null }
  // The slot's id reaches what it draws: the placeholder, its template's.
  // A template that finds it cannot play as it composes (a host that prepares in composition) says
  // so here, and the slot draws the app's fallback: for this answer, and for this key when it is
  // shown again at this revision.
  val markCannotPlay by rememberUpdatedState { reason: String ->
    val fallback = PlanResult.Fallback(reason)
    slotId?.let { host.resources.keepPlan(it, key, revision, fallback) }
    state.value = fallback
  }
  // One instance for the slot's life: the local is static, so a new value on every data change (a
  // new key is a new answer state) recomposed everything under it, the whole player tree with it.
  val cannotPlay = remember { { reason: String -> markCannotPlay(reason) } }
  androidx.compose.runtime.CompositionLocalProvider(LocalLiverySlotId provides slotId, LocalLiveryCannotPlay provides cannotPlay) {
    when (val r = result) {
      null -> fallback(null)
      is PlanResult.Fallback -> fallback(r.reason)
      // Keyed by identity: another card gets a fresh composition, so no player state carries over.
      is PlanResult.Ready -> androidx.compose.runtime.key(identity) { LiveryTemplate(r.plan, host, modifier) }
    }
  }
}

/**
 * The key a slot with an [item] and its [data] plans, remembers and prepares under: what [LiveryPrepareAhead]'s `key` gives
 * for the same item and data, so what is prepared ahead is what scrolls in.
 */
data class LiverySlotKey(val item: Any?, val data: Any?)

/**
 * A [LiverySlot] for a card whose data changes: [item] says which card it is (an id), [data] is what it shows now (a
 * version, a payload, the data itself: anything that changes when what [plan] reads changes). New [data] for the same [item]
 * keeps the card on screen until the new answer is ready and updates it in place, with its player's state: only what changed
 * animates, and no placeholder appears in between. Another [item] is another card: the slot draws [fallback] while it plans
 * and the player starts fresh, so nothing a person did in one card (a selection, some input) carries to the next.
 *
 * With a [slotId] the slot remembers each (item, data)'s answer, and [LiveryResources.prepareSlot] / [LiveryPrepareAhead] prepare
 * it under [LiverySlotKey] of the same two.
 */
@Composable
fun LiverySlot(
  item: Any?,
  data: Any?,
  host: LiveryHost,
  modifier: Modifier = Modifier,
  fallback: @Composable (reason: String?) -> Unit = { reason ->
    if (reason == null) host.placeholder(LiveryPlaceholder(LocalLiverySlotId.current))
  },
  slotId: String? = null,
  /** The same plan from memory (`SlotPlanner.forAppDataNow`): new [data] for the [item] draws in the frame it arrives in. See [LiverySlot]. */
  planNow: (() -> PlanResult?)? = null,
  plan: suspend () -> PlanResult,
) = LiverySlot(LiverySlotKey(item, data), host, modifier, fallback, slotId, item, planNow, plan)

/**
 * The designs a picker offers for [contract], refreshed with the catalog and after an install or
 * uninstall ([TemplateRepository.revision]), or when [key] changes.
 */
@Composable
fun rememberDesigns(repository: TemplateRepository, contract: String, key: Any? = null): List<DesignSummary> {
  val revision by repository.revision.collectAsState()
  val designs by produceState(emptyList<DesignSummary>(), repository, contract, key, revision) { value = repository.designs(contract) }
  return designs
}

/**
 * A plain design list: title, author, whether it is installed, and its first preview drawn by
 * [preview] (the app's image loader for `PreviewRef.url`). Apps with their own design system draw
 * [rememberDesigns] themselves; this is the minimal default.
 */
@Composable
fun DesignPicker(
  designs: List<DesignSummary>,
  onChoose: (DesignSummary) -> Unit,
  modifier: Modifier = Modifier,
  preview: @Composable (DesignSummary) -> Unit = {},
) {
  Column(modifier) {
    for (d in designs) {
      Row(Modifier.clickable { onChoose(d) }) {
        preview(d)
        BasicText(
          buildString {
            append(d.design.title)
            d.design.author?.let { append(" · ").append(it) }
            append(if (d.installed) " · installed" else " · ${d.downloadBytes / 1024} KB")
          },
        )
      }
    }
  }
}

/**
 * The display this composition draws on, as the player prepares a template for it: what to hand
 * [LiveryResources.warm] or [LiveryResources.preload] so the template they prepare is the one a
 * slot here looks up.
 */
@Composable
fun rememberLiveryDisplay(): RcDisplay {
  val density = LocalDensity.current
  return remember(density.density, density.fontScale) { RcDisplay(density.density, density.fontScale) }
}

/** The last answer a slot drew that had a template in it. */
private class LastDrawn {
  var ready: PlanResult.Ready? = null
  var identity: Any? = null
}

/** A slot's answer, and the plan its first frame started (and may have waited for) at [revision]. */
private class FirstAnswer(
  val state: androidx.compose.runtime.MutableState<PlanResult?>,
  val early: kotlinx.coroutines.Deferred<PlanResult>?,
  val revision: Long,
)

/**
 * The [CrashGuard] claims a slot's plans took ([LiveryResources.armDraw]). A claim taken after the
 * slot left (a plan that finished in the background) is released at once; the rest when it leaves.
 * Releasing a claim whose card drew is harmless: drawing already cleared the hash.
 */
internal class DrawClaims {
  private val mutex = Mutex()
  private var alive = true
  private val held = ArrayList<String>()

  /** [claimed] without suspending, for a claim taken in composition: false if this is busy or has left. */
  fun claimedNow(sha256: String): Boolean {
    if (!mutex.tryLock()) return false
    try {
      return alive && held.add(sha256)
    } finally {
      mutex.unlock()
    }
  }

  suspend fun claimed(sha256: String, release: suspend (String) -> Unit) {
    val kept = mutex.withLock { if (alive) held.add(sha256) else false }
    if (!kept) release(sha256)
  }

  suspend fun leave(release: suspend (String) -> Unit) {
    val all = mutex.withLock {
      alive = false
      held.toList().also { held.clear() }
    }
    all.forEach { release(it) }
  }
}
