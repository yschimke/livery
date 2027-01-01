package ee.schimke.livery.embed

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import ee.schimke.composeai.rcplayer.compose.RcPlayerTheme
import ee.schimke.livery.a2ui.A2uiPlanner
import ee.schimke.livery.a2ui.LiveryA2ui
import ee.schimke.livery.client.ActionGate
import ee.schimke.livery.client.ActionRouter
import ee.schimke.livery.client.PlanResult
import ee.schimke.livery.client.RenderPlan
import ee.schimke.livery.compose.CardFailurePolicy
import ee.schimke.livery.compose.LiveryHost
import ee.schimke.livery.compose.LiverySlot
import ee.schimke.livery.protocol.ActionKinds
import ee.schimke.livery.protocol.TemplateEvent
import kotlin.math.ceil
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * One card: what a native view draws, and what it says back. [update] takes an [EmbedRequest] as
 * JSON; a change to its data moves the values of the document already playing. [onMessage] gets
 * JSON, each with a `type`:
 * - `size` `{heightDp}`: the card's own height at the view's width, whenever it changes.
 * - `shown` `{design}`: this design is drawn.
 * - `fallback` `{reason, pending}`: nothing can draw. With `pending` a document is being fetched, and
 *   another message follows; otherwise show the app's own version, and tell the agent [reason].
 * - `action` `{route, …}`: a checked action. `route` is `agent` `{name, action, shadowed}` (the A2UI
 *   action the agent wired to the template's [name], with the template's arguments in its context), `set` `{input, value, agent?}`
 *   (write the value back) or `app` `{kind, action, args}`.
 */
class LiveryEmbedCard(val session: LiveryEmbedSession, private val onMessage: (String) -> Unit) {
  private var request by mutableStateOf<EmbedRequest?>(null)
  /** Raised when documents a plan waited for have arrived. */
  private var attempt by mutableIntStateOf(0)

  fun update(request: String) {
    val next = EmbedJson.decodeFromString(EmbedRequest.serializer(), request)
    require((next.contract == null) != (next.component == null)) { "a card needs a contract or a component, not both" }
    this.request = next
  }

  @Composable
  fun Content() {
    val asked = request ?: return
    if (session.closed) {
      LaunchedEffect(Unit) { say("fallback") { put("reason", "its session is closed"); put("pending", false) } }
      return
    }
    val dark = when (asked.colorScheme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    val host = remember(session, dark) { host(dark) }
    val theme = remember(asked.theme, dark) { (if (dark) DARK else LIGHT) + asked.theme.mapNotNull { (role, hex) -> argb(hex)?.let { role to it } } }
    // The view says how wide the card is. Its height is the card's own, which the view then takes,
    // unless the app asked for the card to fill it.
    BoxWithConstraints(if (asked.fillHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)) {
      // Not laid out yet: a plan for no width could pick another design for one frame.
      if (!constraints.hasBoundedWidth || constraints.maxWidth == 0) return@BoxWithConstraints
      val space = A2uiPlanner.Space(
        widthDp = maxWidth.value.toInt(),
        heightDp = if (asked.fillHeight && constraints.hasBoundedHeight) maxHeight.value.toInt() else null,
        themeArgb = theme,
        decisionId = asked.decisionId,
        theme = if (dark) "dark" else "light",
        facts = session.config.facts + asked.facts,
      )
      val pending = remember(asked) { mutableStateOf(false) }
      LaunchedEffect(pending.value) {
        if (pending.value) {
          session.planning { fetchPending() }
          pending.value = false
          attempt++
        }
      }
      // `actions` say where a tap goes, not what is drawn: read as each action fires (see [route]).
      val drawn = asked.copy(props = JsonObject(asked.props - LiveryA2ui.ACTIONS))
      val density = LocalDensity.current
      // A plan may run off the main thread (a screen's first frame waits for it), which a bridge's callbacks can't:
      // what it chose is said from here.
      var chosen by remember { mutableStateOf<Chosen?>(null) }
      LaunchedEffect(chosen) { chosen?.let { say("shown") { put("design", it.design) } } }
      Box(
        if (asked.fillHeight) Modifier.fillMaxSize()
        else Modifier.fillMaxWidth().heightIn(min = (chosen?.minHeightDp ?: 0).dp).onSizeChanged { size ->
          if (size.height > 0) say("size") { put("heightDp", ceil(size.height / density.density).toInt()) }
        },
        propagateMinConstraints = true,
      ) {
        LiverySlot(
          item = listOf(asked.contract, asked.component, asked.decisionId),
          data = listOf(drawn, space, attempt),
          host = host,
          fallback = { reason ->
            // `pending` is read in the effect: a plan off the main thread can set it after this composition began. An
            // effect that runs once the documents are here says nothing: the next plan has the answer.
            val planned = attempt
            if (reason != null) LaunchedEffect(reason, pending.value, planned) {
              if (attempt == planned) say("fallback") { put("reason", reason); put("pending", pending.value) }
            }
          },
          // A card like one already drawn has its first frame at once, and new data its next one.
          planNow = { session.contractNow(asked)?.let { session.planner.planNow(it, asked.props, space) }?.let(PlanResult::Ready) },
        ) {
          val planned = plan(asked, space)
          // Also when it drew, or can't yet: a query takes the automatic design, if there is one for its data, until
          // its answer is here.
          if (planned is A2uiPlanner.Planned.Waiting || session.planning { hasPending }) pending.value = true
          when (planned) {
            is A2uiPlanner.Planned.Ready -> {
              val entry = planned.plan.template.entry
              chosen = Chosen(entry.designId, entry.target.size.minHeightDp ?: 0)
              PlanResult.Ready(planned.plan)
            }
            is A2uiPlanner.Planned.Waiting -> PlanResult.Fallback(planned.reason)
            is A2uiPlanner.Planned.Refused -> PlanResult.Fallback(planned.reason)
          }
        }
      }
    }
  }

  /** One plan's design. Not compared by value: the same design after a fallback is news. */
  private class Chosen(val design: String, val minHeightDp: Int)

  private suspend fun plan(asked: EmbedRequest, space: A2uiPlanner.Space): A2uiPlanner.Planned {
    val contract = session.contract(asked)
      ?: return A2uiPlanner.Planned.Refused("the catalog has no ${asked.contract ?: asked.component}")
    return when (val p = session.planning { plan(contract, asked.props, space) }) {
      is A2uiPlanner.Planned.Refused -> p.copy(reason = "${asked.component ?: contract.ref}: ${p.reason}")
      else -> p
    }
  }

  private fun host(dark: Boolean): LiveryHost {
    // Every kind comes here once ActionRouter has checked the action against its contract.
    val handlers = object : AbstractMap<String, suspend (RenderPlan, String, Map<String, String>) -> Unit>() {
      override val entries: Set<Map.Entry<String, suspend (RenderPlan, String, Map<String, String>) -> Unit>> get() = emptySet()
      override fun get(key: String): suspend (RenderPlan, String, Map<String, String>) -> Unit = ::route
    }
    return LiveryHost(
      repository = session.repository,
      actions = ActionRouter(handlers, { url -> session.config.urlAllowlist.any(url::startsWith) }, session.events, session.clock),
      events = session.events,
      clock = session.clock,
      images = session.images,
      theme = if (dark) RcPlayerTheme.Dark else RcPlayerTheme.Light,
      resources = session.resources,
      // A document that stops drawing must not take down an app written in another language.
      failurePolicy = CardFailurePolicy.Fallback,
    )
  }

  private fun route(plan: RenderPlan, action: String, all: Map<String, String>) {
    val asked = request ?: return
    // The agent sees only the arguments the contract declares; the app's own handler gets them all.
    val args = ActionGate.check(plan.contract, action, all).args
    val spec = plan.contract.actions.getValue(action)
    val wired = (asked.props[LiveryA2ui.ACTIONS] as? JsonObject)?.get(action) as? JsonObject
    val agent = wired?.let {
      val payload = LiveryA2ui.eventPayload(it.mapValues { (_, v) -> v }, args)
      buildJsonObject {
        put("route", "agent"); put("name", action); put("action", LiveryA2ui.toJson(payload.action)); put("shadowed", JsonArray(payload.shadowed.map(::JsonPrimitive)))
      }
    }
    when {
      spec.kind == ActionKinds.SET -> send("action") {
        val input = spec.input!!
        put("route", "set"); put("input", input)
        put("value", LiveryA2ui.toJson(LiveryA2ui.writable(args[ActionGate.VALUE], plan.contract.inputs.getValue(input).type)))
        agent?.let { put("agent", it) }
      }
      agent != null -> send("action") { agent.forEach { (k, v) -> put(k, v) } }
      asked.contract != null || spec.kind in session.config.appKinds -> send("action") {
        put("route", "app"); put("kind", spec.kind); put("action", action); put("args", JsonObject(all.mapValues { JsonPrimitive(it.value) }))
      }
      spec.kind != ActionKinds.TRACK -> session.events.emit(
        TemplateEvent(
          TemplateEvent.Type.Error, session.clock.nowEpochMs(), decisionId = plan.decisionId, designId = plan.template.entry.designId,
          sha256 = plan.template.entry.sha256, action = action, detail = "no handler for ${spec.kind}",
        ),
      )
    }
  }

  private fun message(type: String, body: JsonObjectBuilder.() -> Unit) = buildJsonObject { put("type", type); body() }.toString()

  /** States are said once: a card that plans again for new data doesn't repeat what the view knows. */
  private val last = HashMap<String, String>()

  private fun say(type: String, body: JsonObjectBuilder.() -> Unit) {
    val text = message(type, body)
    if (last[type] == text) return
    last[type] = text
    // A card drawn again after a fallback, or the other way round, is news even if said before.
    if (type == "shown") last.remove("fallback") else if (type == "fallback") last.remove("shown")
    onMessage(text)
  }

  private fun send(type: String, body: JsonObjectBuilder.() -> Unit) = onMessage(message(type, body))

  private companion object {
    /** `#RRGGBB` or `#AARRGGBB` as ARGB. */
    fun argb(hex: String): Long? {
      val h = hex.removePrefix("#")
      val v = h.toLongOrNull(16) ?: return null
      return when (h.length) { 6 -> 0xFF000000L or v; 8 -> v; else -> null }
    }

    val LIGHT = mapOf(
      "primary" to 0xFF6750A4, "onPrimary" to 0xFFFFFFFF, "secondary" to 0xFF625B71, "onSecondary" to 0xFFFFFFFF,
      "surface" to 0xFFF3EDF7, "onSurface" to 0xFF1D1B20, "surfaceVariant" to 0xFFE7E0EC, "onSurfaceVariant" to 0xFF49454F,
      "background" to 0xFFFEF7FF, "onBackground" to 0xFF1D1B20, "error" to 0xFFB3261E, "onError" to 0xFFFFFFFF,
    )
    val DARK = mapOf(
      "primary" to 0xFFD0BCFF, "onPrimary" to 0xFF381E72, "secondary" to 0xFFCCC2DC, "onSecondary" to 0xFF332D41,
      "surface" to 0xFF211F26, "onSurface" to 0xFFE6E0E9, "surfaceVariant" to 0xFF49454F, "onSurfaceVariant" to 0xFFCAC4D0,
      "background" to 0xFF141218, "onBackground" to 0xFFE6E0E9, "error" to 0xFFF2B8B5, "onError" to 0xFF601410,
    )
  }
}

/** The card in a native view, which a host gives a session and a request at any time and in any order. */
internal class CardSlot(private val onMessage: (String) -> Unit) {
  var card by mutableStateOf<LiveryEmbedCard?>(null)
    private set

  /** Never throws: the caller is another language's runtime. */
  fun update(session: Int, request: String) {
    val open = LiveryEmbedSessions[session] ?: return refuse("session $session is not open")
    val next = card?.takeIf { it.session === open } ?: LiveryEmbedCard(open, onMessage)
    try {
      next.update(request)
    } catch (e: IllegalArgumentException) {
      return refuse(e.message ?: "not a request")
    }
    card = next
  }

  fun clear() { card = null }

  private fun refuse(reason: String) {
    card = null
    onMessage(buildJsonObject { put("type", "fallback"); put("reason", reason); put("pending", false) }.toString())
  }
}
