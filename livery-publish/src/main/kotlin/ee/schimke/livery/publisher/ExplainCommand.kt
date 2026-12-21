package ee.schimke.livery.publisher

import ee.schimke.livery.client.DecisionContext
import ee.schimke.livery.client.TemplateQuery
import ee.schimke.livery.protocol.PlayerCapabilities
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.*

internal fun explainCommand(args: List<String>): Int {
  require(args.isNotEmpty()) { "explain needs a catalog directory" }
  val flags = args.drop(1).chunked(2).map {
    require(it.size == 2 && it[0].startsWith("--") && !it[1].startsWith("--")) { "Expected --option value near ${it.first()}" }
    it[0] to it[1]
  }
  val options = flags.toMap().toMutableMap()
  fun option(key: String) = options.remove("--$key")
  val batch = option("scenarios")
  val scenarios = if (batch != null) {
    Json.decodeFromString(ListSerializer(Scenario.serializer()), File(batch).readText())
  } else {
    val facts = flags.filter { it.first == "--fact" }.associate { (_, fact) ->
      require(fact.indexOf('=') > 0) { "Expected --fact name=value" }
      fact.substringBefore('=') to fact.substringAfter('=')
    }
    option("fact")
    val caps = option("caps")?.let { Json.decodeFromString(PlayerCapabilities.serializer(), it) }
      ?: PlayerCapabilities("in-app", 7, setOf("androidx"))
    val query = TemplateQuery(
      contract = requireNotNull(option("contract")) { "--contract id@major is required" },
      caps = caps, widthDp = option("width")?.toInt(), heightDp = option("height")?.toInt(),
      designId = option("design"), variant = option("variant"), facts = facts,
    )
    val context = DecisionContext(
      nowEpochMs = option("now")?.let(Seasons::instant) ?: System.currentTimeMillis(),
      platform = option("platform") ?: "android", locale = option("locale") ?: "en",
      appVersion = option("app-version")?.toLong() ?: 1L, bucketingId = option("user") ?: "preview",
      segments = option("segments")?.split(',')?.toSet().orEmpty(),
    )
    listOf(Scenario(query, context, option("mode") ?: "light"))
  }
  require(options.isEmpty()) { "Unexpected options: ${options.keys}" }
  require(scenarios.isNotEmpty()) { "Empty scenario list" }
  val catalog = CatalogBuilder().build(File(args.first()), Layout.Static)
  val results = runBlocking { scenarios.map { catalog.explain(it) } }
  val output = if (batch != null) JsonArray(results) else results.single()
  println(Json { prettyPrint = true }.encodeToString(JsonElement.serializer(), output))
  return if (results.any { it["winner"] == JsonNull }) 1 else 0
}
