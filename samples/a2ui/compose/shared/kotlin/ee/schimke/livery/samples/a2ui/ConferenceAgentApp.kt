package ee.schimke.livery.samples.a2ui

import androidx.a2ui.compose.runtime.A2uiMessageParser
import androidx.a2ui.compose.ui.A2uiCatalog
import androidx.a2ui.model.processor.A2uiMessageProcessor
import androidx.a2ui.model.protocol.A2uiClientEventMessage
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.a2ui.A2uiSurface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import ee.schimke.livery.a2ui.compose.LiveryA2uiCompose
import ee.schimke.livery.a2ui.compose.LiveryA2uiHost
import ee.schimke.livery.client.Clock
import ee.schimke.livery.client.FileBlobStore
import ee.schimke.livery.client.FileKeyValueStore
import ee.schimke.livery.client.ImageResolver
import ee.schimke.livery.client.JavaCrypto
import ee.schimke.livery.client.KtorFetcher
import ee.schimke.livery.client.SlotPlanner
import ee.schimke.livery.client.StaticSource
import ee.schimke.livery.client.TemplateRepository
import ee.schimke.livery.client.TrustPolicy
import ee.schimke.livery.client.TrustedKey
import ee.schimke.livery.protocol.PlayerCapabilities
import ee.schimke.livery.protocol.Surfaces
import java.io.File
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.ByteString.Companion.decodeBase64

/** Livery templates as components of an A2UI surface, kept in [cacheDir] for the next start. */
@Composable
fun ConferenceAgentApp(cacheDir: File) {
  val log = remember { mutableStateListOf<String>() }
  var processor by remember { mutableStateOf<A2uiMessageProcessor?>(null) }

  LaunchedEffect(cacheDir) {
    val messages = Json.parseToJsonElement(readMessages()).jsonArray
    val agent = ScriptedAgent(messages)
    val parser = A2uiMessageParser()
    val started = messageProcessor(conferenceCatalog(cacheDir, log::add))
    launch { started.collectMessages() }
    launch {
      started.outboundEvents.collect { event ->
        if (event !is A2uiClientEventMessage) return@collect log.plusAssign(event.toString())
        log += "${event.type} ${event.context}"
        agent.answer(event)?.let { started.processMessage(parser.parse(it)) }
      }
    }
    messages.forEach { started.processMessage(parser.parse(it.toString())) }
    processor = started
  }

  MaterialTheme {
    Surface(Modifier.fillMaxSize()) {
      Column(Modifier.verticalScroll(rememberScrollState()).safeDrawingPadding().padding(16.dp).widthIn(max = 380.dp)) {
        val surfaces = processor?.activeSurfaces?.collectAsState()?.value.orEmpty()
        if (surfaces.isEmpty()) Text("Loading the catalog…")
        surfaces.forEach { A2uiSurface(surfaceModel = it) }
        Text("What the agent received", Modifier.padding(vertical = 16.dp), style = MaterialTheme.typography.titleLarge)
        if (log.isEmpty()) Text("Tap a card.")
        log.forEach { Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
      }
    }
  }
}

/** A2UI's basic components, plus one for each contract of Confetti's signed catalog. Nothing about its cards is in this app. */
private suspend fun conferenceCatalog(cacheDir: File, onProblem: (String) -> Unit): A2uiCatalog {
  val clock = Clock { System.currentTimeMillis() }
  val fetcher = KtorFetcher()
  val inApp = PlayerCapabilities(Surfaces.IN_APP, maxRcApiLevel = 7, profiles = setOf("androidx"))
  val key = TrustedKey("confetti", requireNotNull("q4tqwcXBW1Gy9NXBvF1Bn0Rxh+DVQozKE4TXoDnXQXc=".decodeBase64()))
  val repository = TemplateRepository(
    source = StaticSource("https://raw.githubusercontent.com/joreilly/Confetti/livery-templates/catalogs/confetti/"),
    fetcher = fetcher,
    crypto = JavaCrypto,
    trust = TrustPolicy.Signed(listOf(key)),
    blobs = FileBlobStore(cacheDir.resolve("blobs")),
    kv = FileKeyValueStore(cacheDir.resolve("state")),
    clock = clock,
    targets = listOf(inApp),
  )
  repository.refresh()

  val host = LiveryA2uiHost(
    repository = repository,
    planner = SlotPlanner(repository, {}, clock),
    capabilities = inApp,
    events = {},
    clock = clock,
    images = ImageResolver(repository, fetcher, JavaCrypto, directHosts = setOf("raw.githubusercontent.com")),
    fallback = { contract, reason -> LaunchedEffect(reason) { onProblem("problem in ${contract.id}: $reason") } },
  )
  return LiveryA2uiCompose.catalog(
    catalogId = "https://livery.coo.ee/samples/a2ui/catalog/v1",
    base = basicCatalog(),
    host = host,
    contracts = LiveryA2uiCompose.playableContracts(repository, inApp),
  )
}

/** The agent, here a script: its messages are `samples/a2ui/messages.json`, and it answers one event. */
private class ScriptedAgent(messages: JsonArray) {
  private val data = messages.firstNotNullOf { it.jsonObject["updateDataModel"] }.jsonObject.getValue("value")
  private val bookmarks = mutableMapOf<String, Boolean>()

  /** Only the data changes: the card on screen keeps playing and takes the new value. */
  fun answer(event: A2uiClientEventMessage): String? {
    if (event.type != "toggleBookmark") return null
    val path = event.context["path"] as String
    val value = !bookmarks.getOrPut(path) { data.at(path).jsonPrimitive.boolean }
    bookmarks[path] = value
    val update = mapOf("surfaceId" to JsonPrimitive(event.surfaceId), "path" to JsonPrimitive(path), "value" to JsonPrimitive(value))
    return JsonObject(mapOf("version" to JsonPrimitive("v0.9"), "updateDataModel" to JsonObject(update))).toString()
  }

  private fun JsonElement.at(path: String): JsonElement =
    path.removePrefix("/").split('/').fold(this) { at, key -> if (at is JsonArray) at[key.toInt()] else at.jsonObject.getValue(key) }
}

private fun readMessages(): String =
  requireNotNull(ScriptedAgent::class.java.getResourceAsStream("/messages.json")) { "no messages.json" }.use { it.readBytes().decodeToString() }
