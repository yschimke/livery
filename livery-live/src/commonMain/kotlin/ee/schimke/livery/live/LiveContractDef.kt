package ee.schimke.livery.live

import ee.schimke.composeai.rcdata.RcDataStep
import ee.schimke.composeai.rcdata.creation.RcDataNames
import ee.schimke.livery.protocol.ActionSpec
import ee.schimke.livery.protocol.ContractAction
import ee.schimke.livery.protocol.ContractDef
import ee.schimke.livery.protocol.ContractInput
import ee.schimke.livery.protocol.ContractList
import ee.schimke.livery.protocol.InputSpec
import ee.schimke.livery.protocol.ValueType
import kotlin.reflect.KClass
import kotlin.reflect.KProperty1
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/**
 * A live contract whose dataset is a [T], a class of the app's: the same class for the contract, the
 * data and the template. Each input is declared from a property of it, and each field of a list from
 * a property of its rows, so a name or a type that doesn't fit doesn't compile.
 *
 * ```kotlin
 * @Serializable data class Agenda(val title: String, val talks: List<Talk>)
 * @Serializable data class Talk(val id: String, val name: String, val starred: Boolean = false)
 *
 * object AgendaContract : LiveContractDef<Agenda>(Agenda.serializer(), "demo/agenda", major = 1) {
 *   val title = string(Agenda::title, maxLength = 80)
 *   val talks = list(Agenda::talks, key = Talk::id, max = 1_000) {
 *     string(Talk::id)
 *     string(Talk::name, maxLength = 40)
 *     bool(Talk::starred)
 *   }
 *   val star = action("star", "demo:star", arg = Talk::id)
 * }
 * ```
 *
 * The class says what is required: a property without a default that can't be null. Its defaults are
 * the contract's. So changing it follows the contract's rules.
 */
abstract class LiveContractDef<T : Any>(
  private val serializer: KSerializer<T>,
  id: String,
  major: Int,
  minor: Int = 0,
  title: String? = null,
) : ContractDef(id, major, minor, title) {
  private val properties = Properties(serializer.descriptor, leastOf(serializer))
  private val keys = LinkedHashMap<String, String>()
  private val rowKeys = HashMap<KClass<*>, KProperty1<*, *>>()

  /** The contract and its lists' keys. Read it once every input is declared. */
  val live: LiveContract by lazy {
    val declared = inputs.map { it.name } + lists.map { it.name }
    val left = properties.names - declared.toSet()
    require(left.isEmpty()) { "$ref doesn't declare $left of ${serializer.descriptor.serialName}" }
    LiveContract(toContract(), keys)
  }

  /** Each property under its own name, and each list's rows known by the key it was declared with. */
  internal val names: RcDataNames = object : RcDataNames {
    override fun step(property: KProperty1<*, *>): RcDataStep = RcDataStep.Field(property.name)

    override fun key(type: KClass<*>): KProperty1<*, *>? = rowKeys[type]
  }

  protected fun string(property: KProperty1<T, String?>, maxLength: Int? = null, description: String? = null, since: Int = 0): ContractInput =
    input(property, ValueType.String, description, since) { it.copy(maxLength = maxLength) }

  protected fun int(property: KProperty1<T, Int?>, min: Int? = null, max: Int? = null, description: String? = null, since: Int = 0): ContractInput =
    input(property, ValueType.Int, description, since) { it.copy(min = min?.toDouble(), max = max?.toDouble()) }

  protected fun float(property: KProperty1<T, Float?>, min: Float? = null, max: Float? = null, description: String? = null, since: Int = 0): ContractInput =
    input(property, ValueType.Float, description, since) { it.copy(min = min?.toDouble(), max = max?.toDouble()) }

  protected fun bool(property: KProperty1<T, Boolean?>, description: String? = null, since: Int = 0): ContractInput =
    input(property, ValueType.Bool, description, since) { it }

  /** The list [property] is, at most [max] long, each row told apart by its [key]. [fields] declares every property of a row. */
  protected inline fun <reified R : Any> list(
    property: KProperty1<T, List<R>>,
    key: KProperty1<R, String>,
    max: Int,
    description: String? = null,
    since: Int = 0,
    noinline fields: LiveFields<R>.() -> Unit,
  ): ContractList = declare(R::class, property, key, max, description, since, fields)

  /** An action whose one argument is a row's [arg]. */
  protected fun action(name: String, kind: String, arg: KProperty1<*, String?>, maxLength: Int? = null, description: String? = null, since: Int = 0): ContractAction =
    action(name, ActionSpec(kind, mapOf(arg.name to InputSpec(ValueType.String, required = true, maxLength = maxLength)), description, since))

  /** [value] as the dataset `ContractBinder` takes. A null is left out, as in any dataset. */
  fun data(value: T): JsonObject = JSON.encodeToJsonElement(serializer, value).withoutNulls().jsonObject

  @PublishedApi
  internal fun <R : Any> declare(
    type: KClass<R>,
    property: KProperty1<T, List<R>>,
    key: KProperty1<R, String>,
    max: Int,
    description: String?,
    since: Int,
    fields: LiveFields<R>.() -> Unit,
  ): ContractList {
    val before = rowKeys.put(type, key)
    require(before == null || before == key) { "$ref: ${type.simpleName} has two keys, ${before?.name} and ${key.name}" }
    val rows = properties.rows(property)
    return list(property.name, max, description, since) {
      LiveFields<R>(rows, this).apply(fields)
    }.also { list ->
      val left = rows.names - list.fields.map { it.name }.toSet()
      require(left.isEmpty()) { "$ref list ${list.name} doesn't declare $left of ${type.simpleName}" }
      keys[list.name] = key.name
    }
  }

  private fun input(property: KProperty1<T, *>, type: ValueType, description: String?, since: Int, limits: (InputSpec) -> InputSpec): ContractInput =
    input(property.name, limits(InputSpec(type, properties.required(property), properties.default(property), description = description, since = since)))
}

/** The fields of a list's rows, each declared from a property of [R]. */
class LiveFields<R : Any> internal constructor(private val properties: Properties, private val fields: ContractList.Fields) {
  fun string(property: KProperty1<R, String?>, maxLength: Int? = null, description: String? = null) =
    fields.string(property.name, properties.required(property), maxLength, properties.default(property)?.content, description)

  fun int(property: KProperty1<R, Int?>, min: Int? = null, max: Int? = null, description: String? = null) =
    fields.int(property.name, properties.required(property), properties.default(property)?.content?.toInt(), min, max, description)

  fun bool(property: KProperty1<R, Boolean?>, description: String? = null) =
    fields.bool(property.name, properties.required(property), properties.default(property)?.content?.toBooleanStrict(), description)
}

/** The field declared from [property]: `contract.talks.field(Talk::name).fit(name)`. */
fun ContractList.field(property: KProperty1<*, *>): ContractInput = field(property.name)

/** What a class's serializer says of its properties; [least] is one with nothing but what it has to have. */
@OptIn(ExperimentalSerializationApi::class)
internal class Properties(private val descriptor: SerialDescriptor, private val least: JsonObject) {
  val names: List<String> = List(descriptor.elementsCount, descriptor::getElementName)

  fun required(property: KProperty1<*, *>): Boolean {
    val i = index(property)
    return !descriptor.isElementOptional(i) && !descriptor.getElementDescriptor(i).isNullable
  }

  fun default(property: KProperty1<*, *>): JsonPrimitive? =
    (least[property.name] as? JsonPrimitive)?.takeUnless { it is JsonNull || required(property) }

  fun rows(property: KProperty1<*, *>): Properties =
    Properties(descriptor.getElementDescriptor(index(property)).getElementDescriptor(0), least.getValue(property.name).jsonArray.single().jsonObject)

  private fun index(property: KProperty1<*, *>): Int =
    names.indexOf(property.name).also {
      require(it >= 0) { "${descriptor.serialName}: ${property.name} isn't serialized under its own name, which a template reads it by" }
    }
}

/** A [T] of only what it has to have, with one such row in each list: a serializer doesn't say what its defaults are, but this shows them. */
private fun <T : Any> leastOf(serializer: KSerializer<T>): JsonObject =
  JSON.encodeToJsonElement(serializer, JSON.decodeFromJsonElement(serializer, leastOf(serializer.descriptor))).jsonObject

@OptIn(ExperimentalSerializationApi::class)
private fun leastOf(descriptor: SerialDescriptor): JsonElement =
  when (descriptor.kind) {
    StructureKind.CLASS ->
      JsonObject(
        buildMap {
          for (i in 0 until descriptor.elementsCount) {
            val part = descriptor.getElementDescriptor(i)
            if (part.kind == StructureKind.LIST) put(descriptor.getElementName(i), leastOf(part))
            else if (!descriptor.isElementOptional(i)) put(descriptor.getElementName(i), if (part.isNullable) JsonNull else leastOf(part))
          }
        }
      )
    StructureKind.LIST -> JsonArray(listOf(leastOf(descriptor.getElementDescriptor(0))))
    PrimitiveKind.STRING -> JsonPrimitive("")
    PrimitiveKind.BOOLEAN -> JsonPrimitive(false)
    PrimitiveKind.INT, PrimitiveKind.FLOAT -> JsonPrimitive(0)
    else -> throw IllegalArgumentException("${descriptor.serialName} can't be in a live contract: it takes a String, an Int, a Float, a Boolean or a list of rows")
  }

private fun JsonElement.withoutNulls(): JsonElement =
  when (this) {
    is JsonObject -> JsonObject(filterValues { it !is JsonNull }.mapValues { it.value.withoutNulls() })
    is JsonArray -> JsonArray(map { it.withoutNulls() })
    else -> this
  }

private val JSON = Json { encodeDefaults = true }
