package ee.schimke.livery.web

import okio.ByteString
import ee.schimke.livery.web.core.LiveryWeb
import ee.schimke.livery.client.Decider
import ee.schimke.livery.client.DecisionContext
import ee.schimke.livery.client.RedirectingFetcher
import ee.schimke.livery.a2ui.A2uiComponentSpec
import ee.schimke.livery.a2ui.A2uiPlanner
import ee.schimke.livery.a2ui.LiveryA2ui
import ee.schimke.livery.client.ActionGate
import ee.schimke.livery.client.Clock
import ee.schimke.livery.client.EventSink
import ee.schimke.livery.client.SlotPlanner
import ee.schimke.livery.client.TemplateRepository
import ee.schimke.livery.client.ImageResolver
import ee.schimke.livery.instantiate.DocumentAdmission
import ee.schimke.livery.instantiate.TemplateInstantiator
import ee.schimke.livery.protocol.Contract
import ee.schimke.livery.protocol.PlayerCapabilities
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Livery components in an A2UI surface on a host that plays document bytes: a browser's Remote
 * Compose player (docs/A2UI.md "The web"). The same pipeline as `livery-a2ui-compose`, without
 * Compose: a component's resolved properties become a dataset, the planner selects and binds a
 * template (or [DocumentAdmission] admits the agent's own document), and the page plays it with the
 * bound values as the document's named values. A data-model change is a new [render] with the same
 * [Rendered.Ready.documentKey]: the page pushes the changed values into the document already
 * playing, as `LiveryTemplate` does on Compose, and never reloads it. Only what a web player can't
 * set on a playing document is written into it ([TemplateInstantiator]): the bound images (drawn
 * from `livery:value/<input>`) and `long` values; a change to one of those is a new document.
 *
 * Rendering never waits on the network: [render] uses only images already on the device, and
 * answers [Rendered.Waiting] when one is missing; [fetchImages] fetches them, off the render path,
 * and the page renders again (as widget hosts do with `CachedImages`).
 *
 * A document's host action comes back through [action]: [ActionGate] checks it, then it goes to
 * the agent when it wired it, writes an input back for a `set`, or goes to the page's own handler
 * for its kind ([appKinds]).
 */
class LiveryA2uiWeb(
  val repository: TemplateRepository,
  private val planner: SlotPlanner,
  val capabilities: PlayerCapabilities,
  private val events: EventSink,
  private val clock: Clock,
  /** Images for templates that draw them; null draws none (a template that needs one waits forever). */
  private val images: ImageResolver? = null,
  private val documents: DocumentAdmission? = null,
  private val urlAllowlist: (String) -> Boolean = { false },
  /** Action kinds the page handles itself (`navigate`, `dismiss`, `app:…`) when the agent didn't wire them. */
  private val appKinds: Set<String> = emptySet(),
  /** Signed document fetcher and optional app-configured catalog host policy. */
  fetcher: RedirectingFetcher? = null,
  documentHosts: ((String) -> Boolean)? = null,
  documentFetcher: RedirectingFetcher? = fetcher,
  private val decider: Decider? = null,
  private val decisionContext: (() -> DecisionContext)? = null,
) {
  /** The size and theme a render is for. */
  /**
   * The space A2UI gives the component, and [decisionId]: what its events carry, by convention
   * `a2ui:<surfaceId>/<componentId>` (docs/A2UI.md), so analytics can tell agent-placed templates
   * from the app's own. [separateImages]: the page's player takes images beside the document.
   */
  data class Space(val widthDp: Int? = null, val heightDp: Int? = null, val density: Float = 2f, val themeArgb: Map<String, Long> = emptyMap(), val decisionId: String? = null, val theme: String? = null, val separateImages: Boolean = false)

  sealed interface Rendered {
    /**
     * Play [document] with [values] (its named values: strings, numbers, booleans as 1 or 0, colours
     * as `#AARRGGBB`); pass [id] to [action] and [shown]. While [documentKey] is the one already
     * playing, only the values changed: set them, don't load the document again. [heightDp] is
     * the template's own height (docs/A2UI.md, the height rule): what to draw it at when the page
     * gives the component none.
     */
    data class Ready(
      val id: Int,
      val document: ByteString,
      val documentKey: String,
      val values: Map<String, JsonElement>,
      val designId: String,
      val sha256: String,
      val heightDp: Int? = null,
      /** A query is still loading; draw this automatic design, then call fetchPending and render again. */
      val pending: Boolean = false,
      /** Impression identity: a server decision can change while [documentKey] stays the same. */
      val presentationKey: String = documentKey,
      val minHeightDp: Int? = null,
      /** With [Space.separateImages], each URL [document] draws an image from and that image's SHA-256, for [image]. */
      val images: Map<String, String> = emptyMap(),
    ) : Rendered

    /** Draw the page's fallback, and tell the agent [reason]. */
    data class Fallback(val reason: String, val pending: Boolean = false) : Rendered

    /** An image isn't on the device yet ([reason]): call [fetchImages], then render again. Not the agent's problem. */
    data class Waiting(val reason: String, val pending: Boolean = false) : Rendered
  }

  /** Where a template's host action goes. */
  sealed interface Routed {
    /** Dispatch [action], the agent's A2UI action with the template's checked arguments in its context. */
    data class Agent(val action: JsonObject, val shadowed: List<String>) : Routed

    /**
     * Write [value] to [input]'s data-model binding (null: the value doesn't fit the input), then
     * dispatch [agent] if the agent wired the action too.
     */
    data class Set(val input: String, val value: JsonElement, val agent: Agent?) : Routed

    /** The page's own handler for [kind], with every argument the template sent. */
    data class App(val kind: String, val action: String, val args: Map<String, String>) : Routed

    /** Not passed on: undeclared, malformed, a URL outside the allowlist, or no handler ([reason]). */
    data class Dropped(val reason: String) : Routed
  }

  private val agent = A2uiPlanner(repository, planner, capabilities, clock, documents, documentHosts, documentFetcher, decider, decisionContext)

  /** Fetches queued documents/decisions off the render path; render again after completion. */
  suspend fun fetchPending(): Boolean = agent.fetchPending()

  private val core = LiveryWeb(repository, planner, capabilities, events, clock, images, urlAllowlist, appKinds)
  private val wiringByRender = mutableMapOf<Int, Map<String, JsonObject>>()
  private fun Space.core() = LiveryWeb.Space(widthDp, heightDp, density, themeArgb, decisionId, theme, separateImages)

  /**
   * The contracts worth advertising: one per major, those the repository can resolve a template for
   * now, from disk alone (as `LiveryA2uiCompose.playableContracts`).
   */
  suspend fun playable(): List<Contract> = agent.playable()

  /** The A2UI components of [playable]: what the page registers in its catalog. */
  suspend fun components(): List<A2uiComponentSpec> = playable().map { LiveryA2ui.component(it) }

  /**
   * Renders the component [name] with its resolved [props]: the agent inputs and lists as A2UI
   * resolved them, `design`, `variant`, `template` as given, and `actions` as the agent's raw
   * A2UI actions (by contract action name).
   */
  suspend fun render(name: String, props: JsonObject, space: Space = Space()): Rendered {
    val contract = playable().firstOrNull { LiveryA2ui.componentName(it) == name }
      ?: return Rendered.Fallback("no playable contract for $name")
    val wiring = (props[LiveryA2ui.ACTIONS] as? JsonObject).orEmpty().mapNotNull { (k, v) -> (v as? JsonObject)?.let { k to it } }.toMap()
    val plan = when (val p = agent.plan(contract, props, A2uiPlanner.Space(space.widthDp, space.heightDp, space.themeArgb, space.decisionId, space.theme))) {
      is A2uiPlanner.Planned.Ready -> p.plan
      is A2uiPlanner.Planned.Waiting -> return Rendered.Waiting(p.reason, pending = true)
      is A2uiPlanner.Planned.Refused -> return Rendered.Fallback("$name (${contract.ref}): ${p.reason}", agent.hasPending)
    }
    return when (val r = core.prepare(plan, space.core(), wiring.keys)) {
      is LiveryWeb.Rendered.Ready -> {
        wiringByRender[r.id] = wiring
        // A new server decision is a new presentation even when it reuses the same document.
        val presentationKey = JsonArray(listOf(JsonPrimitive(r.documentKey), plan.decision?.let { JsonPrimitive(it.decisionId) } ?: JsonNull)).toString()
        Rendered.Ready(r.id, r.document, r.documentKey, r.values, r.designId, r.sha256, r.heightDp,
          agent.hasPending, presentationKey, minHeightDp = plan.template.entry.target.size.minHeightDp, images = r.images)
      }
      is LiveryWeb.Rendered.Waiting -> Rendered.Waiting(r.reason, agent.hasPending)
      is LiveryWeb.Rendered.Fallback -> Rendered.Fallback(r.reason, agent.hasPending)
    }
  }

  /** The bytes of an image render [id] draws ([Rendered.Ready.images]), until it is released. */
  fun image(id: Int, sha256: String): ByteString? = core.image(id, sha256)

  /** Fetches named documents, decisions and images off the render path. */
  suspend fun fetchImages(): Boolean {
    val pending = agent.hasPending
    val documentsOk = if (pending) fetchPending() else true
    val hadImages = core.hasPendingImages
    val imagesOk = if (hadImages) core.fetchImages() else true
    return (pending || hadImages) && documentsOk && imagesOk
  }

  fun shown(id: Int) = core.shown(id)
  fun release(id: Int) { core.release(id); wiringByRender.remove(id) }
  fun close() {
    core.close(); wiringByRender.clear(); agent.close()
  }

  suspend fun action(id: Int, name: String, valueType: String, value: String?): Routed {
    val wiring = wiringByRender[id].orEmpty()
    return when (val r = core.action(id, name, valueType, value)) {
      is LiveryWeb.Routed.Set -> Routed.Set(r.input, r.value, wiring[name]?.let { agent(it, r.checked) })
      is LiveryWeb.Routed.App -> wiring[name]?.let { agent(it, r.checked) } ?: Routed.App(r.kind, r.action, r.args)
      is LiveryWeb.Routed.Dropped -> Routed.Dropped(r.reason)
    }
  }

  private fun agent(action: JsonObject, args: Map<String, String>): Routed.Agent {
    val payload = LiveryA2ui.eventPayload(action.mapValues { it.value }, args)
    return Routed.Agent(LiveryA2ui.toJson(payload.action) as JsonObject, payload.shadowed.toList())
  }

  companion object {
    /** `https://host[:port]/…`'s host, lowercased. */
    fun hostOf(url: String): String? =
      Regex("^https://([^/:?#@]+)(:[0-9]+)?([/?#]|$)").find(url)?.groupValues?.get(1)?.lowercase()
  }
}
