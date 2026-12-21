package ee.schimke.livery.publisher

import ee.schimke.livery.client.*
import ee.schimke.livery.protocol.*
import ee.schimke.livery.protocol.Target
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okio.ByteString

/** One offline slot on a fresh install. The query and decision context use the client's wire types. */
@Serializable
data class Scenario(val query: TemplateQuery, val context: DecisionContext, val mode: String = "light")

/** Run the real planner over the local build, with no remote decisions or network access. */
suspend fun CatalogBuilder.Output.explain(scenario: Scenario): JsonObject {
  val (query, context, mode) = scenario
  require(mode == "light" || mode == "dark") { "mode must be light or dark" }
  require(manifest.contracts.any { it.ref == query.contract }) { "Unknown contract ${query.contract}" }
  val clock = Clock { context.nowEpochMs }
  val repository = TemplateRepository(
    BundledSource("local"), { _, _ -> error("Offline catalog") },
    object : Crypto {
      override suspend fun verifyEd25519(publicKey: ByteString, message: ByteString, signature: ByteString) =
        error("Local build has no signature")
    },
    TrustPolicy.AllowUnsigned, MemoryBlobStore(), MemoryKeyValueStore(), clock, listOf(query.caps),
    TemplateRepository.Bundled(manifest) { hash -> files["blobs/$hash.rc"] },
  )
  val experiments = Experiments({ manifest }, { context })
  val planner = SlotPlanner(repository, EventSink {}, clock, experiments)
  val selected = planner.prepareAppData(listOf(query))?.entry
  val usual = repository.resolve(query)?.entry
  val arm = if (query.designId == null) experiments.designFor(query.contract) else null
  val themeArm = experiments.themeFor()
  val theme = repository.resolveTheme(mode, themeArm?.theme, query.facts)
  val requested = query.designId ?: arm?.designId
  val requestedVariant = arm?.variant ?: query.variant
  val fallback = when {
    selected == null -> "No playable template"
    requested != null && requested != selected.designId -> "Requested design $requested unavailable"
    requested == null && requestedVariant != null && manifest.design(selected.designId)?.variant != requestedVariant ->
      "Variant $requestedVariant unavailable for this audience and player"
    else -> null
  }
  return buildJsonObject {
    put("contract", query.contract)
    put("nowEpochMs", context.nowEpochMs)
    put("winner", selected?.designId)
    put("sha256", selected?.sha256)
    put("withoutExperiments", usual?.designId)
    put("designExperiment", arm?.experiment)
    put("themeExperiment", themeArm?.experiment)
    put("fallback", fallback)
    put("theme", theme?.pack?.id)
    put("requestedTheme", themeArm?.theme)
    putJsonObject("assignments") {
      for (experiment in manifest.experiments) {
        LocalBucketing.assignNow(experiment, context)?.let { put(experiment.id, it) }
      }
    }
    putJsonArray("candidates") {
      for (entry in manifest.templates.filter { it.contract == query.contract }) {
        val design = manifest.design(entry.designId)
        val reason = when {
          entry == selected -> "selected"
          design == null || design.revoked || entry.revoked -> "missing or revoked"
          !TemplateSelector.eligible(manifest, entry, query) -> when {
            entry.bytes > query.caps.maxBytes -> "document exceeds byte limit"
            !query.caps.features.containsAll(entry.features) -> "unsupported features"
            !entry.target.themeFits(query.caps, query.theme) -> "incompatible player theme"
            entry.target.surface != query.caps.surface -> "requires surface ${entry.target.surface}"
            entry.target.rcApiLevel > query.caps.maxRcApiLevel -> "requires RC level ${entry.target.rcApiLevel}"
            !query.caps.profiles.containsAll(entry.target.profiles) -> "missing profiles ${entry.target.profiles - query.caps.profiles}"
            entry.target.container != query.caps.container -> "incompatible container"
            !entry.target.size.covers(query.widthDp, query.heightDp) -> "outside size range"
            entry.requiresMinor > (query.minor ?: Int.MAX_VALUE) -> "requires contract minor ${entry.requiresMinor}"
            else -> "tag mismatch"
          }
          design.id != query.designId && design.install != InstallPolicy.Always -> "not installed"
          design.id != requested && !design.automatic && design.variant != arm?.variant -> "requires explicit selection"
          design.id != requested && design.audience.isNotEmpty() && design.audienceRank(query.facts) == null -> "audience mismatch"
          else -> "lower selection priority"
        }
        addJsonObject {
          put("design", entry.designId)
          put("sha256", entry.sha256)
          put("target", Json.encodeToJsonElement(Target.serializer(), entry.target))
          put("reason", reason)
        }
      }
    }
  }
}
