@file:OptIn(ExperimentalTestApi::class)

package ee.schimke.livery.live

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import ee.schimke.composeai.rccreation.compose.action.valueChangeAction
import ee.schimke.composeai.rccreation.compose.layout.RemoteColumn
import ee.schimke.composeai.rccreation.compose.layout.RemoteComposable
import ee.schimke.composeai.rccreation.compose.layout.RemoteText
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.clickable
import ee.schimke.composeai.rccreation.compose.modifier.visibility
import ee.schimke.composeai.rccreation.compose.state.MutableRemoteInt
import ee.schimke.composeai.rccreation.compose.state.RemoteInt
import ee.schimke.composeai.rccreation.compose.state.ri
import ee.schimke.composeai.rccreation.compose.state.rs
import ee.schimke.composeai.rcdata.creation.RemoteData
import ee.schimke.composeai.rcdata.creation.RemoteForEach
import ee.schimke.composeai.rcdata.creation.getValue
import ee.schimke.composeai.rcdata.creation.value
import ee.schimke.livery.capture.CapturedTemplate
import ee.schimke.livery.capture.CatalogSource
import ee.schimke.livery.capture.cmp.LiveryCapture
import ee.schimke.livery.capture.cmp.LiveryValues
import ee.schimke.livery.client.ActionRouter
import ee.schimke.livery.client.Clock
import ee.schimke.livery.client.FetchResult
import ee.schimke.livery.client.Fetcher
import ee.schimke.livery.client.JavaCrypto
import ee.schimke.livery.client.MemoryBlobStore
import ee.schimke.livery.client.MemoryKeyValueStore
import ee.schimke.livery.client.SlotPlanner
import ee.schimke.livery.client.StaticSource
import ee.schimke.livery.protocol.TemplateEvent
import ee.schimke.livery.client.TemplateQuery
import ee.schimke.livery.client.TemplateRepository
import ee.schimke.livery.client.TrustPolicy
import ee.schimke.livery.compose.LiveryHost
import ee.schimke.livery.protocol.ContractDef
import ee.schimke.livery.protocol.Design
import ee.schimke.livery.protocol.InstallPolicy
import ee.schimke.livery.protocol.PlayerCapabilities
import ee.schimke.livery.protocol.Surfaces
import ee.schimke.livery.protocol.Target
import ee.schimke.livery.publisher.CatalogBuilder
import ee.schimke.livery.publisher.Layout
import java.nio.file.Files
import java.util.Collections
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import okio.FileSystem
import okio.Path.Companion.toOkioPath

/** A list a flat template can show three rows of, and a live one all of. */
internal object AgendaContract : ContractDef("demo/agenda", major = 1, title = "Agenda") {
  val title = string("title", required = true)
  val talks = list("talks", max = 1_000) { fieldsOf<Talk>() }
  val id = talks.field("id")
  val name = talks.field("name")
  val star = action("star", "demo:star", arg = "id")
}

internal val agenda = LiveContract(AgendaContract, AgendaContract.talks to AgendaContract.id)

@Serializable
internal data class Talk(val id: String, @RowField(maxLength = 40) val name: String, val starred: Boolean = false)

private val RemoteData<Talk>.name by Talk::name
private val RemoteData<Talk>.starred by Talk::starred

internal fun dataset(talks: List<Talk>, title: String = "Today"): JsonObject =
  with(AgendaContract) { data(mapOf(this.title to title, this.talks to this.talks.rows(talks))) }

/** The live design: each talk, a mark while it is starred, and how often this person tapped its name. */
@Composable
@RemoteComposable
internal fun LiveAgenda(v: LiveValues) {
  RemoteColumn {
    RemoteText(v.string(AgendaContract.title))
    RemoteForEach(v.list<Talk>(AgendaContract.talks)) { talk ->
      val taps = remember { MutableRemoteInt(0) }
      RemoteText(talk.name.value, RemoteModifier.clickable(valueChangeAction(taps, taps + 1)))
      RemoteText(talk.starred.value.select("on".rs, "off".rs), RemoteModifier.clickable(talk.action(AgendaContract.star)))
      RemoteText(taps.toRemoteString())
    }
  }
}

/** The same for every app: its first [rows] talks, each place its own named values. */
@Composable
@RemoteComposable
internal fun FlatAgenda(v: LiveryValues, rows: Int) {
  RemoteColumn {
    RemoteText(v.string(AgendaContract.title))
    for (i in 0 until rows) {
      RemoteText(
        v.string(AgendaContract.talks, i, AgendaContract.name),
        RemoteModifier.visibility(v.count(AgendaContract.talks).isGreaterThan(RemoteInt(i)).toRemoteInt()),
      )
    }
  }
}

internal val flatTarget = Target(Surfaces.IN_APP, 7, listOf("androidx"))
internal val liveTarget = flatTarget.copy(profiles = listOf("androidx", LiveContract.PROFILE))

internal val liveTemplate: CapturedTemplate by lazy { runBlocking { LiveTemplates.capture(agenda, liveTarget, 360, 640) { LiveAgenda(it) } } }

internal fun flatTemplate(rows: Int): CapturedTemplate = runBlocking { LiveryCapture.capture(flatTarget, 360, 640) { FlatAgenda(LiveryValues(AgendaContract), rows) } }

private val catalogs = HashMap<Int, CatalogBuilder.Output>()

/** A catalog with one design in both forms, as `livery build` makes it; the flat one has [rows] places. */
internal fun catalog(rows: Int = 3): CatalogBuilder.Output = synchronized(catalogs) {
  catalogs.getOrPut(rows) {
    val dir = Files.createTempDirectory("live-catalog").toFile()
    CatalogSource(dir).apply {
      writeCatalog("demo")
      writeContract(AgendaContract)
      writeDesign(Design("agenda", AgendaContract.ref, "Agenda", install = InstallPolicy.Always), mapOf("flat" to flatTemplate(rows)))
      writeDesign(Design("agenda-live", AgendaContract.ref, "Agenda, live", install = InstallPolicy.Always, tags = mapOf(LiveContract.TAG)), mapOf("live" to liveTemplate))
    }
    LiveTemplates.catalogBuilder().build(FileSystem.SYSTEM, dir.toOkioPath(), Layout.Static, serial = 1).also { dir.deleteRecursively() }
  }
}

/** An app over [catalog]: one that can play a live template, unless it is [old]. */
internal class App(old: Boolean = false, rows: Int = 3) {
  private val clock = Clock { 1_000L }
  private val built = catalog(rows)
  private val caps = PlayerCapabilities(Surfaces.IN_APP, maxRcApiLevel = 7, profiles = setOf("androidx") + if (old) emptySet() else setOf(LiveContract.PROFILE))
  val events: MutableList<TemplateEvent> = Collections.synchronizedList(ArrayList())
  val starred: MutableList<Map<String, String>> = Collections.synchronizedList(ArrayList())
  var onStar: suspend (String) -> Unit = {}
  val repository = TemplateRepository(
    StaticSource("https://catalog.invalid/"),
    Fetcher { _, _ -> FetchResult.Failed(503, "offline") },
    JavaCrypto,
    TrustPolicy.AllowUnsigned,
    MemoryBlobStore(),
    MemoryKeyValueStore(),
    clock,
    listOf(caps),
    TemplateRepository.Bundled(built.manifest) { sha -> built.files.entries.firstOrNull { it.key.contains(sha) }?.value },
  )
  val planner = SlotPlanner(repository, { events += it }, clock)
  val query = TemplateQuery(AgendaContract.ref, caps)
  val host = LiveryHost(
    repository = repository,
    actions = ActionRouter(mapOf("demo:star" to { _, _, args -> starred += args; onStar(args.getValue("id")) }), { false }, { events += it }, clock),
    events = { events += it },
    clock = clock,
    player = LivePlayer(),
  )
  val data = LiveData(agenda)

  fun play(block: ComposeUiTest.() -> Unit) = runSkikoComposeUiTest(Size(720f, 1280f), Density(2f)) {
    setContent { LiveSlot(data, query, planner, host, Modifier.fillMaxWidth()) { reason -> reason?.let { androidx.compose.foundation.text.BasicText("fallback: $it") } } }
    block()
  }
}

/** What the screen reads, from the top: a flattened layout's own texts are not in reading order. */
internal fun ComposeUiTest.texts(): List<String> =
  onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes()
    .sortedBy { it.boundsInRoot.top }
    .map { node -> node.config[SemanticsProperties.Text].joinToString("") }.filter { it.isNotEmpty() }

internal fun ComposeUiTest.shows(vararg texts: String) {
  runCatching { waitUntil(timeoutMillis = 5_000) { texts() == texts.toList() } }
  assertEquals(texts.toList(), texts())
}

/** Taps the [index]th thing that can be tapped: a talk's name, then its star. */
internal fun ComposeUiTest.tap(index: Int) {
  val node = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).fetchSemanticsNodes().sortedBy { it.boundsInRoot.top }[index]
  runOnUiThread { node.config[SemanticsActions.OnClick].action!!.invoke() }
}
