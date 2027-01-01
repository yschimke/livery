package ee.schimke.livery.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import ee.schimke.livery.client.Bindings
import ee.schimke.livery.client.OptionalSlots
import ee.schimke.livery.client.SlotShown
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** What one optional slot of a screen shows ([rememberOptionalSlot]). */
@Stable
class OptionalSlotState internal constructor(internal val slots: OptionalSlots, val placement: String, params: Map<String, String>) {
  /** What the rules and the server say. */
  var shown: SlotShown by mutableStateOf(slots.now(placement, params) ?: SlotShown.Nothing)
    internal set

  /** What turned out to have no design, or data its design refuses: it takes no room until something changes. */
  internal var undrawable: SlotShown? by mutableStateOf(null)

  /** Whether there is nothing to draw, so a list adds no item and a column no space. */
  val isEmpty: Boolean get() = shown == SlotShown.Nothing || shown == undrawable
}

/**
 * Follows the optional slot [placement] while this is composed and its screen started: call it where the
 * screen is, not in the item of a list that is only added once there is something to show. On its first
 * frame it already knows a placement that shows nothing, and one the catalog itself fills
 * ([OptionalSlots.now]); it asks the server only where the rules say it may have something.
 */
@Composable
fun rememberOptionalSlot(slots: OptionalSlots, placement: String, params: Map<String, String> = emptyMap()): OptionalSlotState {
  val state = remember(slots, placement, params) { OptionalSlotState(slots, placement, params) }
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  LaunchedEffect(state, lifecycle) {
    // A new catalog may draw what the last one couldn't.
    launch { slots.repository.revision.collect { state.undrawable = null } }
    // Not repeatOnLifecycle: it needs Dispatchers.Main, which a desktop app or a test may not have.
    lifecycle.currentStateFlow.map { it.isAtLeast(Lifecycle.State.STARTED) }.distinctUntilChanged().collectLatest { started ->
      if (started) slots.follow(placement, params).collect { state.shown = it }
    }
  }
  return state
}

/**
 * Draws what [state] shows, and nothing, in no room, when it is empty. New data for the same card updates it in place.
 * [host]'s events must go through [OptionalSlots.events], or the rules' caps never count and `everySeconds` never applies.
 */
@Composable
fun LiveryOptionalSlot(state: OptionalSlotState, host: LiveryHost, modifier: Modifier = Modifier, theme: Bindings = Bindings.EMPTY) {
  if (state.isEmpty) return
  val shown = state.shown
  val id = when (shown) {
    SlotShown.Nothing -> return
    is SlotShown.Local -> shown.decision.decisionId
    is SlotShown.Answered -> shown.answer.id
  }
  LiverySlot(
    item = state.placement to id,
    data = shown to theme,
    host = host,
    modifier = modifier,
    fallback = { reason -> if (reason != null) SideEffect { state.undrawable = shown } },
    slotId = "optional:${state.placement}",
    planNow = { state.slots.planNow(state.placement, shown, theme) },
  ) { state.slots.plan(state.placement, shown, theme) }
}
