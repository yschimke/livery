package ee.schimke.livery.projection.cel

import ee.schimke.livery.projection.cel.Value.Err

/** The variables in scope: the activation's, then each comprehension's, innermost first. */
internal class Scope(private val name: String?, private val value: Value?, private val parent: Scope?, private val root: Map<String, Value>) {
  fun lookup(n: String): Value? {
    var s: Scope? = this
    while (s != null) {
      if (s.name == n) return s.value
      s = s.parent
    }
    return root[n]
  }

  fun with(n: String, v: Value) = Scope(n, v, this, root)

  companion object {
    fun of(root: Map<String, Value>) = Scope(null, null, null, root)
  }
}

/** Arity of every global function and method the subset has; a call to anything else fails to compile. */
internal object Functions {
  val global: Map<String, Set<Int>> = mapOf(
    "_==_" to setOf(2), "_!=_" to setOf(2), "_<_" to setOf(2), "_<=_" to setOf(2), "_>_" to setOf(2), "_>=_" to setOf(2),
    "@in" to setOf(2), "_+_" to setOf(2), "_-_" to setOf(2), "_*_" to setOf(2), "_/_" to setOf(2), "_%_" to setOf(2),
    "!_" to setOf(1), "-_" to setOf(1),
    "size" to setOf(1), "int" to setOf(1), "uint" to setOf(1), "double" to setOf(1), "string" to setOf(1),
    "bool" to setOf(1), "dyn" to setOf(1),
    "optional.of" to setOf(1), "optional.none" to setOf(0), "optional.ofNonZeroValue" to setOf(1),
  )

  /** Methods, by arity excluding the target. */
  val methods: Map<String, Set<Int>> = mapOf(
    "size" to setOf(0), "contains" to setOf(1), "startsWith" to setOf(1), "endsWith" to setOf(1),
    "charAt" to setOf(1), "indexOf" to setOf(1, 2), "lastIndexOf" to setOf(1, 2), "lowerAscii" to setOf(0),
    "upperAscii" to setOf(0), "replace" to setOf(2, 3), "split" to setOf(1, 2), "substring" to setOf(1, 2),
    "trim" to setOf(0), "join" to setOf(0, 1), "truncate" to setOf(1),
    "hasValue" to setOf(0), "value" to setOf(0), "orValue" to setOf(1), "or" to setOf(1),
  )
}

/** Fails to compile on names that aren't declared and calls the subset doesn't have. */
internal fun check(e: Expr, declared: Set<String>, bound: Set<String> = emptySet()) {
  fun fail(message: String): Nothing = throw CelSyntaxError(message, e.pos)
  when (e) {
    is Lit -> Unit
    is Ident -> if (e.name !in declared && e.name !in bound) fail("undeclared reference to '${e.name}'")
    is Select -> check(e.operand, declared, bound)
    is Index -> { check(e.operand, declared, bound); check(e.index, declared, bound) }
    is Call -> {
      if (e.target == null) {
        val arity = Functions.global[e.function] ?: fail("unknown function '${e.function}'")
        if (e.args.size !in arity) fail("'${e.function}' takes ${arity.joinToString(" or ")} argument(s)")
      } else {
        val arity = Functions.methods[e.function] ?: fail("unknown method '${e.function}'")
        if (e.args.size !in arity) fail("'.${e.function}' takes ${arity.joinToString(" or ")} argument(s)")
        check(e.target, declared, bound)
      }
      e.args.forEach { check(it, declared, bound) }
    }
    is ListLit -> e.elements.forEach { check(it, declared, bound) }
    is MapLit -> e.entries.forEach { check(it.key, declared, bound); check(it.value, declared, bound) }
    is Cond -> { check(e.condition, declared, bound); check(e.then, declared, bound); check(e.otherwise, declared, bound) }
    is And -> { check(e.left, declared, bound); check(e.right, declared, bound) }
    is Or -> { check(e.left, declared, bound); check(e.right, declared, bound) }
    is Comprehension -> {
      check(e.range, declared, bound)
      val inner = bound + e.variable
      e.predicate?.let { check(it, declared, inner) }
      e.transform?.let { check(it, declared, inner) }
    }
  }
}

/**
 * Evaluates the AST per CEL's semantics: errors are values, `&&` and `||` are commutative and absorb
 * errors when the other side decides, and every step counts against [CelLimits.maxSteps].
 */
internal class Interpreter(private val limits: CelLimits) {
  private var steps = 0L

  fun eval(e: Expr, scope: Scope): Value {
    if (++steps > limits.maxSteps) throw CelEvalException("evaluation exceeded ${limits.maxSteps} steps")
    return when (e) {
      is Lit -> e.value
      is Ident -> scope.lookup(e.name) ?: Err("no such attribute '${e.name}'")
      is Select -> select(e, scope)
      is Index -> index(e, scope)
      is Call -> call(e, scope)
      is ListLit -> list(e, scope)
      is MapLit -> map(e, scope)
      is Cond -> when (val c = eval(e.condition, scope)) {
        is Value.Bool -> if (c.v) eval(e.then, scope) else eval(e.otherwise, scope)
        is Err -> c
        else -> Err("no matching overload for '_?_:_' on ${typeName(c)}")
      }
      is And -> logic(e.left, e.right, scope, short = false)
      is Or -> logic(e.left, e.right, scope, short = true)
      is Comprehension -> comprehension(e, scope)
    }
  }

  /** `&&` when [short] is false, `||` when true: the value that decides wins over an error. */
  private fun logic(l: Expr, r: Expr, scope: Scope, short: Boolean): Value {
    val a = eval(l, scope)
    if (a is Value.Bool && a.v == short) return a
    val b = eval(r, scope)
    if (b is Value.Bool && b.v == short) return b
    if (a is Err) return a
    if (b is Err) return b
    if (a !is Value.Bool) return Err("no matching overload for '${if (short) "_||_" else "_&&_"}' on ${typeName(a)}")
    if (b !is Value.Bool) return Err("no matching overload for '${if (short) "_||_" else "_&&_"}' on ${typeName(b)}")
    return Value.Bool(!short)
  }

  private fun select(e: Select, scope: Scope): Value {
    val o = eval(e.operand, scope)
    if (o is Err) return o
    if (e.test) {
      return when (o) {
        is Value.Map -> Value.Bool(Value.Str(e.field) in o.v)
        else -> Err("has() on ${typeName(o)}")
      }
    }
    if (o is Value.Opt) {
      val inner = o.v ?: return Value.NONE
      // Once a chain is optional it stays optional: a later missing field is none, not an error.
      return when (val r = field(inner, e.field, optional = true)) {
        is Value.Opt, is Err -> r
        else -> Value.Opt(r)
      }
    }
    return field(o, e.field, e.optional)
  }

  private fun field(o: Value, name: String, optional: Boolean): Value = when (o) {
    is Value.Map -> {
      val v = o.v[Value.Str(name)]
      when {
        optional -> Value.Opt(v)
        v == null -> Err("no such key: '$name'")
        else -> v
      }
    }
    else -> Err("no such field '$name' on ${typeName(o)}")
  }

  private fun index(e: Index, scope: Scope): Value {
    val o = eval(e.operand, scope)
    if (o is Err) return o
    val i = eval(e.index, scope)
    if (i is Err) return i
    if (o is Value.Opt) {
      val inner = o.v ?: return Value.NONE
      return when (val r = at(inner, i, optional = true)) {
        is Value.Opt, is Err -> r
        else -> Value.Opt(r)
      }
    }
    return at(o, i, e.optional)
  }

  private fun at(o: Value, i: Value, optional: Boolean): Value = when (o) {
    is Value.Lst -> {
      // null: a double index that isn't a whole number.
      val n: Long? = when (i) {
        is Value.Int -> i.v
        is Value.Uint -> if (i.v > Long.MAX_VALUE.toULong()) -1 else i.v.toLong()
        is Value.Double -> if (i.v == kotlin.math.floor(i.v) && i.v.isFinite()) i.v.toLong() else null
        else -> return Err("no matching overload for '_[_]' with ${typeName(i)} index")
      }
      when {
        n == null -> Err("index ${display(i)} is not a whole number")
        n in 0 until o.v.size -> if (optional) Value.Opt(o.v[n.toInt()]) else o.v[n.toInt()]
        optional -> Value.NONE
        else -> Err("index out of range: $n")
      }
    }
    is Value.Map -> {
      val v = lookupKey(o, i)
      when {
        optional -> Value.Opt(v)
        v == null -> Err("no such key: ${display(i)}")
        else -> v
      }
    }
    else -> Err("no matching overload for '_[_]' on ${typeName(o)}")
  }

  /** Map keys compare numerically across int, uint and double, as CEL's heterogeneous equality does. */
  private fun lookupKey(m: Value.Map, k: Value): Value? {
    m.v[k]?.let { return it }
    if (k !is Value.Int && k !is Value.Uint && k !is Value.Double) return null
    return m.v.entries.firstOrNull { (key, _) -> equal(key, k) == Value.TRUE }?.value
  }

  private fun list(e: ListLit, scope: Scope): Value {
    val out = ArrayList<Value>(e.elements.size)
    val size = SizeBudget()
    e.elements.forEachIndexed { i, el ->
      val v = eval(el, scope)
      if (v is Err) return v
      val item = if (i in e.optional) {
        val o = v as? Value.Opt ?: return Err("an optional list element needs an optional value, not ${typeName(v)}")
        o.v
      } else v
      if (item != null) {
        size.add(item)?.let { return it }
        out += item
      }
    }
    return checkSize(Value.Lst(out))
  }

  private fun map(e: MapLit, scope: Scope): Value {
    val out = LinkedHashMap<Value, Value>()
    val size = SizeBudget()
    // Duplicates by value, as lookup and equality see keys: 1 and 1u are the same key.
    val seen = HashSet<Value>()
    for (entry in e.entries) {
      val k = eval(entry.key, scope)
      if (k is Err) return k
      if (k !is Value.Str && k !is Value.Int && k !is Value.Uint && k !is Value.Bool) return Err("unsupported map key type ${typeName(k)}")
      val v = eval(entry.value, scope)
      if (v is Err) return v
      if (!seen.add(mapKey(k))) return Err("duplicate map key ${display(k)}")
      val value = if (entry.optional) {
        val o = v as? Value.Opt ?: return Err("an optional map entry needs an optional value, not ${typeName(v)}")
        o.v
      } else v
      if (value != null) {
        size.add(k)?.let { return it }
        size.add(value)?.let { return it }
        out[k] = value
      }
    }
    return checkSize(Value.Map(out))
  }

  private fun comprehension(e: Comprehension, scope: Scope): Value {
    val range = eval(e.range, scope)
    if (range is Err) return range
    val items: List<Value> = when (range) {
      is Value.Lst -> range.v
      is Value.Map -> range.v.keys.toList()
      else -> return Err("cannot iterate over ${typeName(range)}")
    }
    fun step() { if (++steps > limits.maxSteps) throw CelEvalException("evaluation exceeded ${limits.maxSteps} steps") }
    when (e.macro) {
      Macro.ALL, Macro.EXISTS -> {
        val decisive = e.macro == Macro.EXISTS
        var err: Err? = null
        for (item in items) {
          step()
          when (val r = eval(e.predicate!!, scope.with(e.variable, item))) {
            is Value.Bool -> if (r.v == decisive) return r
            is Err -> if (err == null) err = r
            else -> if (err == null) err = Err("predicate is ${typeName(r)}, not bool")
          }
        }
        return err ?: Value.Bool(!decisive)
      }
      Macro.EXISTS_ONE -> {
        var count = 0
        for (item in items) {
          step()
          when (val r = eval(e.predicate!!, scope.with(e.variable, item))) {
            is Value.Bool -> if (r.v) count++
            is Err -> return r
            else -> return Err("predicate is ${typeName(r)}, not bool")
          }
        }
        return Value.Bool(count == 1)
      }
      Macro.FILTER, Macro.MAP -> {
        val out = ArrayList<Value>()
        val size = SizeBudget()
        for (item in items) {
          step()
          val s = scope.with(e.variable, item)
          if (e.predicate != null) {
            when (val keep = eval(e.predicate, s)) {
              is Value.Bool -> if (!keep.v) continue
              is Err -> return keep
              else -> return Err("predicate is ${typeName(keep)}, not bool")
            }
          }
          val v = if (e.macro == Macro.MAP) eval(e.transform!!, s) else item
          if (v is Err) return v
          size.add(v)?.let { return it }
          out += v
        }
        return checkSize(Value.Lst(out))
      }
    }
  }

  /**
   * The expanded size of a list or map being built, checked as each element goes in, so a result
   * past [CelLimits.maxValueSize] stops there rather than being held whole and then refused.
   */
  private inner class SizeBudget {
    private var total = 2L

    fun add(v: Value): Err? {
      total += expandedSize(v) + 2
      return if (total > limits.maxValueSize) Err("value larger than ${limits.maxValueSize}") else null
    }
  }

  /** The expression's result, held to the same limits as what it builds, input it returns as is included. */
  fun result(v: Value): Value = if (v is Value.Opt && v.v != null) checkSize(v.v).let { if (it is Err) it else v } else checkSize(v)

  private fun checkSize(v: Value): Value = when {
    v is Value.Lst && v.v.size > limits.maxListSize -> Err("list longer than ${limits.maxListSize}")
    v is Value.Map && v.v.size > limits.maxListSize -> Err("map larger than ${limits.maxListSize}")
    v is Value.Str && v.v.length > limits.maxStringLength -> Err("string longer than ${limits.maxStringLength}")
    (v is Value.Lst || v is Value.Map || v is Value.Opt) && expandedSize(v) > limits.maxValueSize ->
      Err("value larger than ${limits.maxValueSize}")
    else -> v
  }

  private fun call(e: Call, scope: Scope): Value {
    val target = e.target?.let { eval(it, scope) }
    if (target is Err) return target
    // orValue and or short-circuit: an optional that has a value never evaluates its fallback.
    if (target is Value.Opt && target.v != null && (e.function == "orValue" || e.function == "or")) {
      return if (e.function == "orValue") target.v else target
    }
    val args = ArrayList<Value>(e.args.size)
    for (a in e.args) {
      val v = eval(a, scope)
      if (v is Err) return v
      args += v
    }
    return checkSize(if (target == null) Builtins.global(e.function, args) else Builtins.method(target, e.function, args, limits.maxStringLength))
  }
}

internal fun display(v: Value): String = when (v) {
  is Value.Str -> "'${v.v}'"
  is Value.Int -> v.v.toString()
  is Value.Uint -> "${v.v}u"
  is Value.Double -> v.v.toString()
  is Value.Bool -> v.v.toString()
  else -> typeName(v)
}
