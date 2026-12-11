package ee.schimke.livery.projection.cel

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonUnquotedLiteral
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull

/** CEL's values, as far as Livery supports them: JSON's, plus int/uint/double, optionals and errors. */
internal sealed interface Value {
  data class Int(val v: Long) : Value
  data class Uint(val v: ULong) : Value
  data class Double(val v: kotlin.Double) : Value
  data class Str(val v: String) : Value
  data class Bool(val v: Boolean) : Value
  data object Null : Value
  data class Lst(val v: List<Value>) : Value {
    /** See [expandedSize]; memoised, so a value shared many times is measured once. */
    val size: Long by lazy { v.fold(2L) { acc, item -> saturatingAdd(acc, expandedSize(item) + 1) } }
  }
  /** Keys are [Int], [Uint], [Str] or [Bool]; insertion ordered, so output is deterministic. */
  data class Map(val v: kotlin.collections.Map<Value, Value>) : Value {
    /** See [expandedSize]. */
    val size: Long by lazy {
      v.entries.fold(2L) { acc, (k, value) -> saturatingAdd(acc, saturatingAdd(expandedSize(k), expandedSize(value)) + 2) }
    }
  }
  /** An optional: [v] null is `optional.none()`. */
  data class Opt(val v: Value?) : Value
  /** An error, carried as a value so `&&`, `||` and the comprehensions can absorb it. */
  data class Err(val message: String) : Value

  companion object {
    val TRUE = Bool(true)
    val FALSE = Bool(false)
    val NONE = Opt(null)
  }
}

internal fun typeName(v: Value): String = when (v) {
  is Value.Int -> "int"
  is Value.Uint -> "uint"
  is Value.Double -> "double"
  is Value.Str -> "string"
  is Value.Bool -> "bool"
  Value.Null -> "null_type"
  is Value.Lst -> "list"
  is Value.Map -> "map"
  is Value.Opt -> "optional_type"
  is Value.Err -> "error"
}

/**
 * JSON in. A number written as a whole number that fits 64 bits is an int (AT Protocol and most JSON
 * APIs mean an integer by it); anything else is a double. CEL's protobuf mapping would make every
 * JSON number a double, which makes `value.count + 1` an error and indexes awkward.
 */
internal fun fromJson(e: JsonElement, maxDepth: Int = Int.MAX_VALUE): Value = when (e) {
  JsonNull -> Value.Null
  is JsonObject -> {
    if (maxDepth <= 0) throw CelEvalException("input nests too deeply")
    Value.Map(e.entries.associate { (k, v) -> Value.Str(k) to fromJson(v, maxDepth - 1) })
  }
  is JsonArray -> {
    if (maxDepth <= 0) throw CelEvalException("input nests too deeply")
    Value.Lst(e.map { fromJson(it, maxDepth - 1) })
  }
  is JsonPrimitive -> when {
    e.isString -> Value.Str(e.content)
    e.booleanOrNull != null -> Value.Bool(e.booleanOrNull!!)
    else -> {
      val c = e.content
      val whole = c.none { it == '.' || it == 'e' || it == 'E' }
      e.longOrNull?.takeIf { whole }?.let(Value::Int) ?: Value.Double(c.toDouble())
    }
  }
}

/**
 * Roughly the length of [v] written as JSON, counting a value as often as it appears: a list that
 * holds one value twice is twice its size. Sharing makes this grow far faster than the steps an
 * expression takes, so [CelLimits.maxValueSize] bounds it before anything walks the whole value.
 */
internal fun expandedSize(v: Value): Long = when (v) {
  is Value.Str -> v.v.length.toLong() + 2
  is Value.Lst -> v.size
  is Value.Map -> v.size
  is Value.Opt -> v.v?.let(::expandedSize) ?: 1
  else -> 8
}

private fun saturatingAdd(a: Long, b: Long): Long = if (a > Long.MAX_VALUE - b) Long.MAX_VALUE else a + b

/** JSON out; null for `optional.none()`, which a projection treats as "not given". */
@OptIn(ExperimentalSerializationApi::class)
internal fun toJson(v: Value): JsonElement? = when (v) {
  is Value.Int -> JsonPrimitive(v.v)
  // Exact: a uint above Long.MAX_VALUE goes out as its decimal literal, not through a double.
  is Value.Uint -> JsonUnquotedLiteral(v.v.toString())
  is Value.Double -> if (v.v.isFinite()) JsonPrimitive(v.v) else throw CelEvalException("${v.v} has no JSON form")
  is Value.Str -> JsonPrimitive(v.v)
  is Value.Bool -> JsonPrimitive(v.v)
  Value.Null -> JsonNull
  is Value.Lst -> JsonArray(v.v.map { toJson(it) ?: JsonNull })
  is Value.Map -> JsonObject(
    v.v.entries.associate { (k, value) ->
      val key = (k as? Value.Str)?.v ?: throw CelEvalException("a map with ${typeName(k)} keys has no JSON form")
      key to (toJson(value) ?: JsonNull)
    },
  )
  is Value.Opt -> v.v?.let(::toJson)
  is Value.Err -> throw CelEvalException(v.message)
}


internal class CelEvalException(message: String) : Exception(message)
