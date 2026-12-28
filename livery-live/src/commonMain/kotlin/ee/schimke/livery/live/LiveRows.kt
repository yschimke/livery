package ee.schimke.livery.live

import ee.schimke.livery.protocol.ContractInput
import ee.schimke.livery.protocol.ContractList
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialInfo
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.serializer

/** What a contract says of a field beyond what its Kotlin property does. */
@OptIn(ExperimentalSerializationApi::class)
@SerialInfo
@Target(AnnotationTarget.PROPERTY)
annotation class RowField(
  /** The most characters of a string; 0 for no limit. */
  val maxLength: Int = 0,
  val description: String = "",
)

/**
 * Declares the fields a [T] has, so that one class is the row for the contract, the data and the
 * template: `val talks = list("talks", max = 100) { fieldsOf<Talk>() }`.
 *
 * A property without a default that can't be null is required, and a default is the contract's. The
 * class is part of the published contract, so changing it follows the contract's rules.
 */
inline fun <reified T : Any> ContractList.Fields.fieldsOf(): Unit = fieldsOf(serializer<T>())

@OptIn(ExperimentalSerializationApi::class)
@PublishedApi
internal fun <T : Any> ContractList.Fields.fieldsOf(row: KSerializer<T>) {
  val descriptor = row.descriptor
  val fields = List(descriptor.elementsCount) { i ->
    val type = descriptor.getElementDescriptor(i)
    Field(
      name = descriptor.getElementName(i),
      kind = type.kind,
      required = !type.isNullable && !descriptor.isElementOptional(i),
      nullable = type.isNullable,
      limits = descriptor.getElementAnnotations(i).filterIsInstance<RowField>().firstOrNull() ?: RowField(),
    )
  }
  // A serializer doesn't say what its defaults are, but a row of nothing else shows them.
  val least = fields.filter { it.required || it.nullable }.associate { field ->
    field.name to if (field.nullable) JsonNull else when (field.kind) {
      PrimitiveKind.STRING -> JsonPrimitive("")
      PrimitiveKind.INT -> JsonPrimitive(0)
      else -> JsonPrimitive(false)
    }
  }
  val defaults = ROWS.encodeToJsonElement(row, ROWS.decodeFromJsonElement(row, JsonObject(least))).jsonObject
  for (field in fields) {
    val default = (defaults[field.name] as? JsonPrimitive)?.takeUnless { field.required || it is JsonNull }
    val description = field.limits.description.ifEmpty { null }
    when (field.kind) {
      PrimitiveKind.STRING -> string(field.name, field.required, field.limits.maxLength.takeIf { it > 0 }, default?.content, description)
      PrimitiveKind.INT -> int(field.name, field.required, default?.intOrNull, description = description)
      PrimitiveKind.BOOLEAN -> bool(field.name, field.required, default?.booleanOrNull, description)
      else -> throw IllegalArgumentException("${descriptor.serialName}.${field.name}: a row's field is a String, an Int or a Boolean")
    }
  }
}

/** [rows] as this list's value in `ContractDef.data`. */
inline fun <reified T : Any> ContractList.rows(rows: List<T>): List<Map<ContractInput, Any?>> = rows(serializer<T>(), rows)

@PublishedApi
internal fun <T : Any> ContractList.rows(row: KSerializer<T>, rows: List<T>): List<Map<ContractInput, Any?>> =
  rows.map { item ->
    ROWS.encodeToJsonElement(row, item).jsonObject.entries.filter { it.value !is JsonNull }.associate { (name, value) -> field(name) to value }
  }

@OptIn(ExperimentalSerializationApi::class)
private class Field(
  val name: String,
  val kind: SerialKind,
  val required: Boolean,
  val nullable: Boolean,
  val limits: RowField,
)

private val ROWS = Json { encodeDefaults = true }
