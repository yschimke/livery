package ee.schimke.livery.live

import androidx.compose.runtime.Composable
import ee.schimke.composeai.rccreation.compose.capture.RemoteCreationDisplayInfo
import ee.schimke.composeai.rccreation.compose.capture.RemoteDensity
import ee.schimke.composeai.rccreation.compose.capture.captureCommonRemoteDocument
import ee.schimke.composeai.rccreation.common.RcPlatformProfiles
import ee.schimke.composeai.rcdata.RcDataFlattener
import ee.schimke.composeai.rcdata.RcDataForEach
import ee.schimke.composeai.rcdata.RcDataHostAction
import ee.schimke.composeai.rcdata.RcDataRef
import ee.schimke.composeai.rcdata.RcDataSource
import ee.schimke.composeai.rcdata.RcDataStep
import ee.schimke.composeai.rcdata.RcDataType
import ee.schimke.composeai.rcdata.RcDataValue
import ee.schimke.composeai.rcdata.RcDataWrite
import ee.schimke.composeai.rcdata.RcJson
import ee.schimke.composeai.rcdata.RcStructuredData
import ee.schimke.composeai.rcplayer.edit.withoutDefaultAnimations
import ee.schimke.composeai.rcplayer.protocol.RcDocument
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcWireExtensions
import ee.schimke.livery.capture.CapturedTemplate
import ee.schimke.livery.instantiate.TemplateInspector
import ee.schimke.livery.protocol.Contract
import ee.schimke.livery.protocol.Target
import ee.schimke.livery.protocol.TemplateEntry
import ee.schimke.livery.protocol.ValueType
import ee.schimke.livery.publisher.CatalogBuilder
import ee.schimke.livery.publisher.TemplateProcessor
import kotlinx.serialization.json.JsonObject
import okio.ByteString
import okio.ByteString.Companion.toByteString

/** Whether this is a live template: one only an app with [LiveContract.PROFILE] is given. */
val TemplateEntry.isLive: Boolean get() = LiveContract.PROFILE in target.profiles

/** The build's half: capturing a live template, checking it, and drawing it without its data's operations. */
object LiveTemplates {
  private val WIRE = RcWireExtensions(RcStructuredData)

  /**
   * Captures [content] as `LiveryCapture` does, for players that read structured data. The sidecar's
   * reads are the inputs and lists the document reads; one that breaks the contract isn't captured.
   */
  suspend fun <T : Any> capture(
    contract: LiveContractDef<T>,
    target: Target,
    widthDp: Int,
    heightDp: Int,
    source: Map<String, String> = emptyMap(),
    content: @Composable (LiveValues<T>) -> Unit,
  ): CapturedTemplate {
    require(LiveContract.PROFILE in target.profiles) { "a live template's target has the ${LiveContract.PROFILE} profile" }
    val bytes = captureCommonRemoteDocument(
      creationDisplayInfo = RemoteCreationDisplayInfo(widthDp, heightDp, 160),
      remoteDensity = RemoteDensity.Host,
      profile = RcPlatformProfiles.ANDROIDX.withVendorExtensions(),
      content = { content(LiveValues.of(contract)) },
    ).toByteString()
    val facts = facts(bytes)
    problems(facts, contract.live.contract).takeIf { it.isNotEmpty() }?.let { error("the capture breaks ${contract.ref}: ${it.joinToString("; ")}") }
    return CapturedTemplate(bytes, target, facts.reads.sorted(), facts.emits.sorted(), mapOf("tool" to "live-capture") + source)
  }

  /**
   * The publisher's hooks for a catalog that has live templates. Its own read a document without
   * these operations, which drops them without a word: the default processor would write the document
   * back without its rows, and the default check would pass it.
   */
  fun catalogBuilder(): CatalogBuilder =
    CatalogBuilder(
      inspect = { bytes, spec, contract ->
        if (LiveContract.PROFILE in spec.target.profiles) contract?.let { problems(bytes, it) }.orEmpty()
        else CatalogBuilder.INSPECT(bytes, spec, contract)
      },
      processors = listOf(
        TemplateProcessor { bytes, spec, config ->
          if (LiveContract.PROFILE !in spec.target.profiles) TemplateProcessor.WithoutDefaultAnimations.process(bytes, spec, config)
          else if (spec.defaultAnimations ?: config.defaultAnimations) bytes
          else RcDocumentCodec.encode(decode(bytes).withoutDefaultAnimations()).toByteString()
        },
      ),
    )

  /** What a live document reads and emits: [paths] of the data, the [lists] it repeats, and the named values and actions beside it. */
  internal class Facts(
    val paths: Set<String>,
    private val lists: Set<String>,
    /** The types each path is read as. */
    val types: Map<String, Set<RcDataType>>,
    /** What each action that carries a part of the data is given: the path of the part. */
    val carried: Set<Pair<String, String>>,
    val named: Set<String>,
    val emits: Set<String>,
    val problems: List<String>,
  ) {
    /** As a sidecar declares them: a list once, by its name's count, which every client knows. */
    val reads: Set<String> get() = named + paths.map { if (it in lists || "[]" in it) it.substringBefore("[]") + ".count" else it }.filter { it.isNotEmpty() }
  }

  internal fun facts(bytes: ByteString): Facts {
    val document = decode(bytes)
    val problems = mutableListOf<String>()
    // Where each part is, with [] for whichever row of a list.
    val at = HashMap<Int, String>()
    val paths = LinkedHashSet<String>()
    val lists = LinkedHashSet<String>()
    val types = LinkedHashMap<String, MutableSet<RcDataType>>()
    val carried = LinkedHashSet<Pair<String, String>>()
    val emits = LinkedHashSet<String>()
    fun path(id: Int): String? = at[id].also { if (it == null) problems += "reads a part nothing declares" }
    for (operation in document.operations) when (operation) {
      is RcDataSource -> {
        if (operation.name != LiveContract.SOURCE || operation.format != RcJson.id) problems += "reads the source ${operation.name} (${operation.format})"
        at[operation.id] = ""
      }
      is RcDataRef -> path(operation.parentId)?.let { parent ->
        at[operation.id] = operation.steps.fold(parent) { path, step ->
          when (step) {
            is RcDataStep.Field -> if (path.isEmpty()) step.name else "$path.${step.name}"
            else -> "$path[]"
          }
        }
      }
      is RcDataForEach -> path(operation.listId)?.let { list ->
        at[operation.itemId] = "$list[]"
        paths += list
        lists += list
        (operation.key.singleOrNull() as? RcDataStep.Field)?.let { paths += "$list[].${it.name}" }
      }
      is RcDataValue -> path(operation.refId)?.let {
        paths += it
        types.getOrPut(it, ::LinkedHashSet) += operation.type
      }
      is RcDataHostAction -> path(operation.refId)?.let {
        emits += operation.name
        carried += operation.name to it
      }
      is RcDataWrite -> problems += "writes to the app's data: it must ask for the change with an action"
      else -> Unit
    }
    val flat = requireNotNull(TemplateInspector.facts(flatten(document, JsonObject(emptyMap())))) { "not a Remote Compose document" }
    return Facts(paths, lists, types, carried, flat.declaredReads, emits + flat.emits.filterNot { it.startsWith("do ") }, problems)
  }

  /** What of [bytes] [contract] doesn't declare; the check a publisher would make. */
  fun problems(bytes: ByteString, contract: Contract): List<String> = problems(facts(bytes), contract)

  private fun problems(facts: Facts, contract: Contract): List<String> = buildList {
    addAll(facts.problems)
    val declared = contract.inputs.keys + contract.lists.flatMap { (name, list) -> list.item.keys.map { "$name[].$it" } + name }
    (facts.paths - declared).sorted().forEach { add("reads $it, which isn't in ${contract.ref}") }
    for ((path, read) in facts.types) {
      val type = contract.typeAt(path) ?: continue
      read.filterNot { it.reads(type) }.forEach { add("reads $path as ${it.name}, which is ${type.name} in ${contract.ref}") }
    }
    (facts.emits - contract.actions.keys).sorted().forEach { add("emits $it, which isn't an action of ${contract.ref}") }
    for ((name, path) in facts.carried) {
      val given = if (path.isEmpty()) contract.inputs.keys else contract.lists[path.removeSuffix("[]")]?.item?.keys.orEmpty()
      val missing = contract.actions[name]?.args.orEmpty().filter { (arg, spec) -> spec.required && arg !in given }.keys
      if (missing.isNotEmpty()) add("$name needs $missing, which ${path.ifEmpty { "the data" }} doesn't have")
    }
  }

  private fun Contract.typeAt(path: String): ValueType? =
    if ("[]." in path) lists[path.substringBefore("[]")]?.item?.get(path.substringAfter("[]."))?.type else inputs[path]?.type

  /** Whether a part of [type] can be read as this. Any scalar is text, a long only that. */
  private fun RcDataType.reads(type: ValueType): Boolean = when (this) {
    RcDataType.Text, RcDataType.Presence -> true
    RcDataType.Integer -> type == ValueType.Int
    RcDataType.Float -> type == ValueType.Float || type == ValueType.Int
    RcDataType.Boolean -> type == ValueType.Bool
    RcDataType.Count -> false
  }

  /**
   * [bytes] with [data] written into it: a plain document any player draws, for a review's picture or
   * a surface that has no structured data (a widget). It shows this data only.
   */
  fun flatten(bytes: ByteString, data: JsonObject): ByteString = flatten(decode(bytes), data)

  private fun flatten(document: RcDocument, data: JsonObject): ByteString {
    val root = RcJson.parse(data.toString())
    return RcDocumentCodec.encode(RcDataFlattener { root }.flatten(document)).toByteString()
  }

  internal fun decode(bytes: ByteString): RcDocument = RcDocumentCodec.decode(bytes.toByteArray(), WIRE)
}
