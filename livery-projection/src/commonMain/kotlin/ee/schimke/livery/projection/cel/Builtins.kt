package ee.schimke.livery.projection.cel

import ee.schimke.livery.projection.cel.Value.Err

/** Heterogeneous equality (CEL since 2022): numbers compare by value across int, uint and double; other types differ. */
internal fun equal(a: Value, b: Value): Value {
  if (a is Err) return a
  if (b is Err) return b
  val n = numericCompare(a, b)
  if (n != null) return Value.Bool(n == 0)
  return Value.Bool(
    when {
      a is Value.Lst && b is Value.Lst -> a.v.size == b.v.size && a.v.indices.all { equal(a.v[it], b.v[it]) == Value.TRUE }
      a is Value.Map && b is Value.Map -> a.v.size == b.v.size && run {
        // Keys by value, so 1 and 1u find each other, in one lookup each rather than a scan.
        val others = HashMap<Value, Value>(b.v.size * 2)
        for ((k, v) in b.v) others[mapKey(k)] = v
        a.v.all { (k, v) ->
          val other = others[mapKey(k)]
          other != null && equal(v, other) == Value.TRUE
        }
      }
      a is Value.Opt && b is Value.Opt -> when {
        a.v == null || b.v == null -> a.v == null && b.v == null
        else -> equal(a.v, b.v) == Value.TRUE
      }
      else -> a == b
    },
  )
}

/** A map key as a lookup key: numerically equal keys of any type become the same int or uint. */
internal fun mapKey(k: Value): Value = when {
  k is Value.Uint && k.v <= Long.MAX_VALUE.toULong() -> Value.Int(k.v.toLong())
  k is Value.Double && k.v == kotlin.math.floor(k.v) && k.v >= -TWO_63 && k.v < TWO_63 -> Value.Int(k.v.toLong())
  k is Value.Double && k.v == kotlin.math.floor(k.v) && k.v >= TWO_63 && k.v < 2 * TWO_63 -> Value.Uint(k.v.toULong())
  else -> k
}

/**
 * The order of two numbers of any numeric type, exact across int, uint and double; null when either
 * isn't a number; [Int.MIN_VALUE] when either is NaN (every comparison with NaN is false).
 */
internal fun numericCompare(a: Value, b: Value): Int? {
  if (!a.isNumber() || !b.isNumber()) return null
  return when {
    a is Value.Double && b is Value.Double -> when {
      a.v.isNaN() || b.v.isNaN() -> Int.MIN_VALUE
      a.v < b.v -> -1
      a.v > b.v -> 1
      else -> 0
    }
    a is Value.Double -> numericCompare(b, a)?.let { if (it == Int.MIN_VALUE) it else -it }
    b is Value.Double -> {
      val d = b.v
      if (d.isNaN()) return Int.MIN_VALUE
      when (a) {
        is Value.Int -> when {
          d >= TWO_63 -> -1
          d < -TWO_63 -> 1
          else -> a.v.compareTo(d.toLong()).takeIf { it != 0 } ?: fraction(d, d.toLong().toDouble())
        }
        is Value.Uint -> when {
          d < 0 -> 1
          d >= TWO_64 -> -1
          else -> a.v.compareTo(d.toULong()).takeIf { it != 0 } ?: fraction(d, d.toULong().toDouble())
        }
        else -> null
      }
    }
    a is Value.Int && b is Value.Int -> a.v.compareTo(b.v)
    a is Value.Uint && b is Value.Uint -> a.v.compareTo(b.v)
    a is Value.Int && b is Value.Uint -> if (a.v < 0) -1 else a.v.toULong().compareTo(b.v)
    a is Value.Uint && b is Value.Int -> if (b.v < 0) 1 else a.v.compareTo(b.v.toULong())
    else -> null
  }
}

/** When the whole parts are equal: the integer is below [d] if [d] has a positive fraction. */
private fun fraction(d: Double, truncated: Double): Int = when {
  d > truncated -> -1
  d < truncated -> 1
  else -> 0
}

private const val TWO_63 = 9.223372036854775807E18
private const val TWO_64 = 1.8446744073709552E19

private fun Value.isNumber() = this is Value.Int || this is Value.Uint || this is Value.Double

internal fun addExact(x: Long, y: Long): Long {
  val r = x + y
  if (((x xor r) and (y xor r)) < 0) throw ArithmeticException("int overflow")
  return r
}

internal fun subtractExact(x: Long, y: Long): Long {
  val r = x - y
  if (((x xor y) and (x xor r)) < 0) throw ArithmeticException("int overflow")
  return r
}

internal fun multiplyExact(x: Long, y: Long): Long {
  if (x == 0L || y == 0L) return 0L
  val r = x * y
  if ((x == -1L && y == Long.MIN_VALUE) || (y == -1L && x == Long.MIN_VALUE) || r / y != x) throw ArithmeticException("int overflow")
  return r
}

internal object Builtins {
  private fun noOverload(fn: String, vararg args: Value) = Err("no matching overload for '$fn' applied to (${args.joinToString { typeName(it) }})")

  fun global(fn: String, a: List<Value>): Value = when (fn) {
    "_==_" -> equal(a[0], a[1])
    "_!=_" -> (equal(a[0], a[1]) as? Value.Bool)?.let { Value.Bool(!it.v) } ?: equal(a[0], a[1])
    "_<_", "_<=_", "_>_", "_>=_" -> compare(fn, a[0], a[1])
    "@in" -> when (val c = a[1]) {
      is Value.Lst -> Value.Bool(c.v.any { equal(a[0], it) == Value.TRUE })
      is Value.Map -> Value.Bool(c.v.keys.any { equal(a[0], it) == Value.TRUE })
      else -> noOverload("@in", a[0], c)
    }
    "_+_" -> add(a[0], a[1])
    "_-_" -> arith(fn, a[0], a[1], ::subtractExact, { x, y -> if (y > x) null else x - y }, Double::minus)
    "_*_" -> arith(fn, a[0], a[1], ::multiplyExact, { x, y -> if (x != 0uL && (x * y) / x != y) null else x * y }, Double::times)
    "_/_" -> when {
      (a[1] as? Value.Int)?.v == 0L || (a[1] as? Value.Uint)?.v == 0uL -> Err("division by zero")
      a[0] is Value.Int && (a[0] as Value.Int).v == Long.MIN_VALUE && (a[1] as? Value.Int)?.v == -1L -> Err("int overflow")
      else -> arith(fn, a[0], a[1], { x, y -> x / y }, { x, y -> x / y }, Double::div)
    }
    "_%_" -> when {
      a[0] is Value.Double || a[1] is Value.Double -> noOverload(fn, a[0], a[1])
      (a[1] as? Value.Int)?.v == 0L || (a[1] as? Value.Uint)?.v == 0uL -> Err("modulus by zero")
      a[0] is Value.Int && (a[0] as Value.Int).v == Long.MIN_VALUE && (a[1] as? Value.Int)?.v == -1L -> Value.Int(0)
      else -> arith(fn, a[0], a[1], { x, y -> x % y }, { x, y -> x % y }, Double::rem)
    }
    "!_" -> (a[0] as? Value.Bool)?.let { Value.Bool(!it.v) } ?: noOverload(fn, a[0])
    "-_" -> when (val x = a[0]) {
      is Value.Int -> if (x.v == Long.MIN_VALUE) Err("int overflow") else Value.Int(-x.v)
      is Value.Double -> Value.Double(-x.v)
      else -> noOverload(fn, x)
    }
    "size" -> size(a[0])
    "int" -> toInt(a[0])
    "uint" -> toUint(a[0])
    "double" -> toDouble(a[0])
    "string" -> toStr(a[0])
    "bool" -> when (val x = a[0]) {
      is Value.Bool -> x
      is Value.Str -> when (x.v) {
        "true", "TRUE", "True", "t", "1" -> Value.TRUE
        "false", "FALSE", "False", "f", "0" -> Value.FALSE
        else -> Err("cannot convert '${x.v}' to bool")
      }
      else -> noOverload(fn, x)
    }
    "dyn" -> a[0]
    "optional.of" -> Value.Opt(a[0])
    "optional.none" -> Value.NONE
    "optional.ofNonZeroValue" -> Value.Opt(a[0].takeUnless(::isZero))
    else -> Err("unknown function '$fn'")
  }

  private fun isZero(v: Value): Boolean = when (v) {
    is Value.Int -> v.v == 0L
    is Value.Uint -> v.v == 0uL
    is Value.Double -> v.v == 0.0
    is Value.Str -> v.v.isEmpty()
    is Value.Bool -> !v.v
    Value.Null -> true
    is Value.Lst -> v.v.isEmpty()
    is Value.Map -> v.v.isEmpty()
    is Value.Opt -> v.v == null
    is Err -> false
  }

  private fun compare(fn: String, x: Value, y: Value): Value {
    val c: Int = numericCompare(x, y) ?: when {
      x is Value.Str && y is Value.Str -> compareCodePoints(x.v, y.v)
      x is Value.Bool && y is Value.Bool -> x.v.compareTo(y.v)
      else -> return noOverload(fn, x, y)
    }
    if (c == Int.MIN_VALUE) return Value.FALSE
    return Value.Bool(
      when (fn) {
        "_<_" -> c < 0
        "_<=_" -> c <= 0
        "_>_" -> c > 0
        else -> c >= 0
      },
    )
  }

  private fun compareCodePoints(a: String, b: String): Int {
    val x = codePoints(a)
    val y = codePoints(b)
    for (i in 0 until minOf(x.size, y.size)) if (x[i] != y[i]) return x[i].compareTo(y[i])
    return x.size.compareTo(y.size)
  }

  private fun add(x: Value, y: Value): Value = when {
    x is Value.Str && y is Value.Str -> Value.Str(x.v + y.v)
    x is Value.Lst && y is Value.Lst -> Value.Lst(x.v + y.v)
    else -> arith("_+_", x, y, ::addExact, { a, b -> (a + b).takeIf { it >= a } }, Double::plus)
  }

  private inline fun arith(
    fn: String,
    x: Value,
    y: Value,
    ints: (Long, Long) -> Long,
    uints: (ULong, ULong) -> ULong?,
    doubles: (Double, Double) -> Double,
  ): Value = when {
    x is Value.Int && y is Value.Int -> try { Value.Int(ints(x.v, y.v)) } catch (_: ArithmeticException) { Err("int overflow") }
    x is Value.Uint && y is Value.Uint -> uints(x.v, y.v)?.let(Value::Uint) ?: Err("uint overflow")
    x is Value.Double && y is Value.Double -> Value.Double(doubles(x.v, y.v))
    else -> noOverload(fn, x, y)
  }

  private fun size(x: Value): Value = when (x) {
    is Value.Str -> Value.Int(codePoints(x.v).size.toLong())
    is Value.Lst -> Value.Int(x.v.size.toLong())
    is Value.Map -> Value.Int(x.v.size.toLong())
    else -> noOverload("size", x)
  }

  private fun toInt(x: Value): Value = when (x) {
    is Value.Int -> x
    is Value.Uint -> if (x.v > Long.MAX_VALUE.toULong()) Err("int overflow") else Value.Int(x.v.toLong())
    // Both ends are errors, -2^63 included, as in cel-spec's double_int_min_range and cel-go.
    is Value.Double -> if (!x.v.isFinite() || x.v <= -9.223372036854776E18 || x.v >= 9.223372036854776E18) Err("int overflow") else Value.Int(x.v.toLong())
    is Value.Str -> x.v.toLongOrNull()?.let(Value::Int) ?: Err("cannot convert '${x.v}' to int")
    else -> noOverload("int", x)
  }

  private fun toUint(x: Value): Value = when (x) {
    is Value.Uint -> x
    is Value.Int -> if (x.v < 0) Err("uint overflow") else Value.Uint(x.v.toULong())
    is Value.Double -> if (!x.v.isFinite() || x.v < 0 || x.v >= 1.8446744073709552E19) Err("uint overflow") else Value.Uint(x.v.toULong())
    is Value.Str -> x.v.toULongOrNull()?.let(Value::Uint) ?: Err("cannot convert '${x.v}' to uint")
    else -> noOverload("uint", x)
  }

  private fun toDouble(x: Value): Value = when (x) {
    is Value.Double -> x
    is Value.Int -> Value.Double(x.v.toDouble())
    is Value.Uint -> Value.Double(x.v.toDouble())
    is Value.Str -> x.v.toDoubleOrNull()?.let(Value::Double) ?: Err("cannot convert '${x.v}' to double")
    else -> noOverload("double", x)
  }

  private fun toStr(x: Value): Value = when (x) {
    is Value.Str -> x
    is Value.Int -> Value.Str(x.v.toString())
    is Value.Uint -> Value.Str(x.v.toString())
    is Value.Double -> Value.Str(formatDouble(x.v))
    is Value.Bool -> Value.Str(x.v.toString())
    else -> noOverload("string", x)
  }

  /** Shortest round-trip form, as CEL implementations print it: 1.0 is "1", 1.5 is "1.5". */
  private fun formatDouble(d: Double): String = when {
    d.isNaN() -> "NaN"
    d.isInfinite() -> if (d > 0) "+Inf" else "-Inf"
    // Whole numbers print as ints only where a Long holds them exactly; beyond, toLong() saturates.
    d == kotlin.math.floor(d) && kotlin.math.abs(d) < 9.223372036854775807E18 -> d.toLong().toString()
    else -> d.toString()
  }

  /**
   * [maxLength] bounds the strings `replace` and `join` build: they check it before they grow, as
   * checking the finished result would already have allocated it.
   */
  fun method(t: Value, fn: String, a: List<Value>, maxLength: Int = Int.MAX_VALUE): Value {
    val tooLong = { Err("string longer than $maxLength") }
    // Optionals first: they apply to any optional, whatever it holds.
    if (t is Value.Opt) {
      return when (fn) {
        "hasValue" -> Value.Bool(t.v != null)
        "value" -> t.v ?: Err("optional.none() has no value")
        "orValue" -> t.v ?: a[0]
        "or" -> if (t.v != null) t else a[0] as? Value.Opt ?: noOverload("or", t, a[0])
        else -> noOverload(fn, t, *a.toTypedArray())
      }
    }
    if (fn == "size") return size(t)
    if (fn == "join") {
      val l = t as? Value.Lst ?: return noOverload(fn, t)
      val sep = if (a.isEmpty()) "" else (a[0] as? Value.Str)?.v ?: return noOverload(fn, t, a[0])
      val parts = l.v.map { (it as? Value.Str)?.v ?: return Err("join needs a list of strings, found ${typeName(it)}") }
      val size = parts.sumOf { it.length.toLong() } + sep.length.toLong() * maxOf(parts.size - 1, 0)
      if (size > maxLength) return tooLong()
      return Value.Str(parts.joinToString(sep))
    }
    val s = (t as? Value.Str)?.v ?: return noOverload(fn, t, *a.toTypedArray())
    fun str(i: Int): String? = (a.getOrNull(i) as? Value.Str)?.v
    fun int(i: Int): Long? = (a.getOrNull(i) as? Value.Int)?.v
    val bad = { noOverload(fn, t, *a.toTypedArray()) }
    return when (fn) {
      "contains" -> str(0)?.let { Value.Bool(Search(chars(it)).indexIn(chars(s), 0) >= 0) } ?: bad()
      "startsWith" -> str(0)?.let { Value.Bool(s.startsWith(it)) } ?: bad()
      "endsWith" -> str(0)?.let { Value.Bool(s.endsWith(it)) } ?: bad()
      "lowerAscii" -> Value.Str(s.map { if (it in 'A'..'Z') it + 32 else it }.joinToString(""))
      "upperAscii" -> Value.Str(s.map { if (it in 'a'..'z') it - 32 else it }.joinToString(""))
      "trim" -> Value.Str(s.trim { it.isWhitespace() })
      "charAt" -> {
        val cps = codePoints(s)
        val i = int(0) ?: return bad()
        when (i) {
          in 0 until cps.size -> Value.Str(fromCodePoints(cps, i.toInt(), i.toInt() + 1))
          cps.size.toLong() -> Value.Str("")
          else -> Err("index out of range: $i")
        }
      }
      "indexOf", "lastIndexOf" -> {
        val needle = str(0) ?: return bad()
        val cps = codePoints(s)
        val n = codePoints(needle)
        val last = fn == "lastIndexOf"
        val from = if (a.size > 1) int(1) ?: return bad() else if (last) cps.size.toLong() else 0L
        if (from < 0 || from > cps.size) return Err("index out of range: $from")
        if (!last) return Value.Int(Search(n).indexIn(cps, from.toInt()).toLong())
        // The last match at or before from is the first match of the reversed needle in the
        // reversed string, at or after the mirrored position.
        val latest = minOf(from.toInt(), cps.size - n.size)
        if (latest < 0) return Value.Int(-1)
        val r = Search(n.reversedArray()).indexIn(cps.reversedArray(), cps.size - n.size - latest)
        Value.Int(if (r < 0) -1L else (cps.size - n.size - r).toLong())
      }
      "replace" -> {
        val from = str(0) ?: return bad()
        val to = str(1) ?: return bad()
        val limit = if (a.size > 2) int(2) ?: return bad() else -1L
        if (limit == 0L) return Value.Str(s)
        val sb = StringBuilder()
        var done = 0L
        if (from.isEmpty()) {
          // Between code points, and at both ends: size + 1 places at most.
          val cps = codePoints(s)
          for (i in 0..cps.size) {
            if (limit < 0 || done < limit) {
              if (sb.length.toLong() + to.length > maxLength) return tooLong()
              sb.append(to)
              done++
            }
            if (i < cps.size) {
              if (sb.length.toLong() + (if (cps[i] > 0xFFFF) 2 else 1) > maxLength) return tooLong()
              appendCodePoint(sb, cps[i])
            }
          }
          return Value.Str(sb.toString())
        }
        var i = 0
        val search = Search(chars(from))
        val hay = chars(s)
        while (limit < 0 || done < limit) {
          val j = search.indexIn(hay, i)
          if (j < 0) break
          if (sb.length.toLong() + (j - i) + to.length > maxLength) return tooLong()
          sb.append(s, i, j).append(to)
          i = j + from.length
          done++
        }
        if (sb.length.toLong() + (s.length - i) > maxLength) return tooLong()
        sb.append(s, i, s.length)
        Value.Str(sb.toString())
      }
      "split" -> {
        val sep = str(0) ?: return bad()
        val limit = if (a.size > 1) int(1) ?: return bad() else -1L
        when {
          limit == 0L -> Value.Lst(emptyList())
          sep.isEmpty() -> {
            val cps = codePoints(s)
            val parts = cps.indices.map { fromCodePoints(cps, it, it + 1) }
            Value.Lst(
              if (limit > 0 && parts.size > limit) parts.take(limit.toInt() - 1).map(Value::Str) + Value.Str(fromCodePoints(cps, limit.toInt() - 1, cps.size))
              else parts.map(Value::Str),
            )
          }
          else -> {
            val search = Search(chars(sep))
            val hay = chars(s)
            val parts = ArrayList<Value>()
            var i = 0
            while (limit < 0 || parts.size < limit - 1) {
              val j = search.indexIn(hay, i)
              if (j < 0) break
              parts += Value.Str(s.substring(i, j))
              i = j + sep.length
            }
            parts += Value.Str(s.substring(i))
            Value.Lst(parts)
          }
        }
      }
      "substring" -> {
        val cps = codePoints(s)
        val start = int(0) ?: return bad()
        val end = if (a.size > 1) int(1) ?: return bad() else cps.size.toLong()
        when {
          start < 0 || start > cps.size -> Err("index out of range: $start")
          end < start || end > cps.size -> Err("index out of range: $end")
          else -> Value.Str(fromCodePoints(cps, start.toInt(), end.toInt()))
        }
      }
      // Livery's own: at most n UTF-16 code units, as a contract's maxLength counts them, never
      // splitting a character in two.
      "truncate" -> {
        val n = int(0) ?: return bad()
        if (n < 0) return Err("truncate needs a length of 0 or more")
        if (s.length <= n) return Value.Str(s)
        var end = n.toInt()
        if (end > 0 && s[end - 1].isHighSurrogate()) end--
        Value.Str(s.substring(0, end))
      }
      else -> bad()
    }
  }
}

internal fun codePoints(s: String): IntArray {
  val out = IntArray(s.length)
  var n = 0
  var i = 0
  while (i < s.length) {
    val c = s[i]
    if (c.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate()) {
      out[n++] = ((c.code - 0xD800) shl 10) + (s[i + 1].code - 0xDC00) + 0x10000
      i += 2
    } else {
      out[n++] = c.code
      i++
    }
  }
  return out.copyOf(n)
}

/** UTF-16 code units, for searching. */
internal fun chars(s: String): IntArray = IntArray(s.length) { s[it].code }

/**
 * Knuth–Morris–Pratt: finds [needle] in time linear in the text and the needle, so a long,
 * repetitive string from the network can't make a search quadratic, as a naive one can.
 */
internal class Search(private val needle: IntArray) {
  private val fallback = IntArray(needle.size).also { f ->
    var k = 0
    for (i in 1 until needle.size) {
      while (k > 0 && needle[i] != needle[k]) k = f[k - 1]
      if (needle[i] == needle[k]) k++
      f[i] = k
    }
  }

  /** The first index at or after [from] where the needle starts in [text], or -1. */
  fun indexIn(text: IntArray, from: Int): Int {
    if (from > text.size) return -1
    if (needle.isEmpty()) return from
    var k = 0
    for (i in from until text.size) {
      while (k > 0 && text[i] != needle[k]) k = fallback[k - 1]
      if (text[i] == needle[k]) k++
      if (k == needle.size) return i - needle.size + 1
    }
    return -1
  }
}

internal fun fromCodePoints(cps: IntArray, from: Int, to: Int): String {
  val sb = StringBuilder()
  for (i in from until to) appendCodePoint(sb, cps[i])
  return sb.toString()
}
