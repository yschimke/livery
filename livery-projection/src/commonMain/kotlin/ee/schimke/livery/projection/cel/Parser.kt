package ee.schimke.livery.projection.cel

internal sealed interface Expr { val pos: Int }

internal data class Lit(val value: Value, override val pos: Int) : Expr
internal data class Ident(val name: String, override val pos: Int) : Expr
/** `operand.field`; [optional] for `.?field`; [test] for `has(operand.field)`. */
internal data class Select(val operand: Expr, val field: String, val optional: Boolean, val test: Boolean, override val pos: Int) : Expr
/** `operand[index]`; [optional] for `[?index]`. */
internal data class Index(val operand: Expr, val index: Expr, val optional: Boolean, override val pos: Int) : Expr
/** A global function (`size(x)`, `optional.of(x)`) when [target] is null, else a method. */
internal data class Call(val target: Expr?, val function: String, val args: List<Expr>, override val pos: Int) : Expr
internal data class ListLit(val elements: List<Expr>, val optional: Set<Int>, override val pos: Int) : Expr
internal data class MapEntry(val key: Expr, val value: Expr, val optional: Boolean)
internal data class MapLit(val entries: List<MapEntry>, override val pos: Int) : Expr
internal data class Cond(val condition: Expr, val then: Expr, val otherwise: Expr, override val pos: Int) : Expr
internal data class And(val left: Expr, val right: Expr, override val pos: Int) : Expr
internal data class Or(val left: Expr, val right: Expr, override val pos: Int) : Expr

/** The comprehension macros: `all`, `exists`, `exists_one`, `map` (with an optional filter) and `filter`. */
internal enum class Macro { ALL, EXISTS, EXISTS_ONE, MAP, FILTER }

internal data class Comprehension(
  val macro: Macro,
  val range: Expr,
  val variable: String,
  /** The predicate of all/exists/exists_one/filter, or map's filter. */
  val predicate: Expr?,
  /** map's transform. */
  val transform: Expr?,
  override val pos: Int,
) : Expr

/**
 * A recursive-descent parser for the CEL grammar (langdef.md), without message construction or
 * bytes. Macros are expanded here, as CEL's own parsers do. [limits] bounds the source's size and
 * nesting, so a hostile expression can't exhaust the stack.
 */
internal class Parser(src: String, private val limits: CelLimits) {
  // Before lexing: an oversized expression is refused without tokenising any of it.
  private val tokens = run {
    if (src.length > limits.maxSourceLength) throw CelSyntaxError("expression is longer than ${limits.maxSourceLength} characters", 0)
    Lexer(src).tokens()
  }
  private var p = 0
  private var depth = 0
  private var nodes = 0

  fun parse(): Expr {
    val e = expr()
    if (peek().type != T.EOF) fail("unexpected '${peek().text}'")
    return e
  }

  private fun peek() = tokens[p]
  private fun advance() = tokens[p++]
  private fun at(type: T) = tokens[p].type == type
  private fun accept(type: T): Boolean = if (at(type)) { p++; true } else false
  private fun expect(type: T, what: String): Token = if (at(type)) advance() else fail("expected $what")
  private fun fail(message: String, at: Int = peek().pos): Nothing = throw CelSyntaxError(message, at)

  private inline fun <R> nested(block: () -> R): R {
    if (++depth > limits.maxNesting) fail("expression nests deeper than ${limits.maxNesting}")
    try { return block() } finally { depth-- }
  }

  private fun <E : Expr> node(e: E): E {
    if (++nodes > limits.maxNodes) fail("expression has more than ${limits.maxNodes} nodes", e.pos)
    return e
  }

  private fun expr(): Expr = nested {
    val c = or()
    if (at(T.QUESTION)) {
      val pos = advance().pos
      val then = or()
      expect(T.COLON, "':'")
      val otherwise = expr()
      node(Cond(c, then, otherwise, pos))
    } else c
  }

  private fun or(): Expr {
    var l = and()
    while (at(T.OR)) { val pos = advance().pos; l = node(Or(l, and(), pos)) }
    return l
  }

  private fun and(): Expr {
    var l = relation()
    while (at(T.AND)) { val pos = advance().pos; l = node(And(l, relation(), pos)) }
    return l
  }

  private val relops = mapOf(T.EQ to "_==_", T.NE to "_!=_", T.LT to "_<_", T.LE to "_<=_", T.GT to "_>_", T.GE to "_>=_", T.IN to "@in")

  private fun relation(): Expr {
    var l = addition()
    while (peek().type in relops) {
      val t = advance()
      l = node(Call(null, relops.getValue(t.type), listOf(l, addition()), t.pos))
    }
    return l
  }

  private fun addition(): Expr {
    var l = multiplication()
    while (at(T.PLUS) || at(T.MINUS)) {
      val t = advance()
      l = node(Call(null, if (t.type == T.PLUS) "_+_" else "_-_", listOf(l, multiplication()), t.pos))
    }
    return l
  }

  private fun multiplication(): Expr {
    var l = unary()
    while (at(T.STAR) || at(T.SLASH) || at(T.PERCENT)) {
      val t = advance()
      val fn = when (t.type) { T.STAR -> "_*_"; T.SLASH -> "_/_"; else -> "_%_" }
      l = node(Call(null, fn, listOf(l, unary()), t.pos))
    }
    return l
  }

  private fun unary(): Expr = nested {
    when {
      at(T.BANG) -> { val pos = advance().pos; node(Call(null, "!_", listOf(unary()), pos)) }
      at(T.MINUS) -> {
        val pos = advance().pos
        // A minus on an int literal is part of the literal, so the smallest int parses.
        if (at(T.INT)) {
          val t = tokens[p]
          val after = tokens[p + 1].type
          if (after != T.DOT && after != T.DOT_QUESTION && after != T.LBRACKET && after != T.LBRACKET_QUESTION) {
            p++
            @Suppress("UNCHECKED_CAST") val literal = t.value as Pair<String, Int>
            val (digits, radix) = literal
            val v = "-$digits".toLongOrNull(radix) ?: fail("int literal out of range", t.pos)
            return@nested node(Lit(Value.Int(v), pos))
          }
        }
        node(Call(null, "-_", listOf(unary()), pos))
      }
      else -> member()
    }
  }

  private fun member(): Expr {
    var e = primary()
    while (true) {
      e = when {
        at(T.DOT) || at(T.DOT_QUESTION) -> {
          val optional = advance().type == T.DOT_QUESTION
          val name = expect(T.IDENT, "a field name")
          if (!optional && at(T.LPAREN)) {
            advance()
            val args = exprList(T.RPAREN)
            method(e, name.text, args, name.pos)
          } else node(Select(e, name.text, optional, test = false, pos = name.pos))
        }
        at(T.LBRACKET) || at(T.LBRACKET_QUESTION) -> {
          val t = advance()
          val index = expr()
          expect(T.RBRACKET, "']'")
          node(Index(e, index, t.type == T.LBRACKET_QUESTION, t.pos))
        }
        else -> return e
      }
    }
  }

  private fun method(target: Expr, name: String, args: List<Expr>, pos: Int): Expr {
    val macro = when (name) {
      "all" -> Macro.ALL
      "exists" -> Macro.EXISTS
      "exists_one" -> Macro.EXISTS_ONE
      "map" -> Macro.MAP
      "filter" -> Macro.FILTER
      else -> null
    } ?: return node(Call(target, name, args, pos))
    val variable = (args.firstOrNull() as? Ident)?.name ?: fail("$name needs a variable name as its first argument", pos)
    val arity = if (macro == Macro.MAP) setOf(2, 3) else setOf(2)
    if (args.size !in arity) fail("$name takes ${arity.joinToString(" or ")} arguments", pos)
    return node(
      when {
        macro == Macro.MAP && args.size == 3 -> Comprehension(macro, target, variable, args[1], args[2], pos)
        macro == Macro.MAP -> Comprehension(macro, target, variable, null, args[1], pos)
        else -> Comprehension(macro, target, variable, args[1], null, pos)
      },
    )
  }

  private fun exprList(close: T): List<Expr> {
    val out = mutableListOf<Expr>()
    if (accept(close)) return out
    do { out += expr() } while (accept(T.COMMA) && !at(close))
    expect(close, "'${if (close == T.RPAREN) ")" else "]"}'")
    return out
  }

  private fun primary(): Expr = nested {
    val t = advance()
    when (t.type) {
      T.INT -> {
        @Suppress("UNCHECKED_CAST") val literal = t.value as Pair<String, Int>
        val (digits, radix) = literal
        node(Lit(Value.Int(digits.toLongOrNull(radix) ?: fail("int literal out of range", t.pos)), t.pos))
      }
      T.UINT -> node(Lit(Value.Uint(t.value as ULong), t.pos))
      T.DOUBLE -> node(Lit(Value.Double(t.value as Double), t.pos))
      T.STRING -> node(Lit(Value.Str(t.value as String), t.pos))
      T.TRUE -> node(Lit(Value.Bool(true), t.pos))
      T.FALSE -> node(Lit(Value.Bool(false), t.pos))
      T.NULL -> node(Lit(Value.Null, t.pos))
      T.LPAREN -> { val e = expr(); expect(T.RPAREN, "')'"); e }
      // `[?` here is a list whose first element is optional, not an index.
      T.LBRACKET, T.LBRACKET_QUESTION -> {
        val elements = mutableListOf<Expr>()
        val optional = mutableSetOf<Int>()
        var firstOptional = t.type == T.LBRACKET_QUESTION
        if (firstOptional || !accept(T.RBRACKET)) {
          do {
            if (at(T.RBRACKET)) break
            if (firstOptional || accept(T.QUESTION)) optional += elements.size
            firstOptional = false
            elements += expr()
          } while (accept(T.COMMA))
          expect(T.RBRACKET, "']'")
        }
        node(ListLit(elements, optional, t.pos))
      }
      T.LBRACE -> {
        val entries = mutableListOf<MapEntry>()
        if (!accept(T.RBRACE)) {
          do {
            if (at(T.RBRACE)) break
            val optional = accept(T.QUESTION)
            val k = expr()
            expect(T.COLON, "':'")
            entries += MapEntry(k, expr(), optional)
          } while (accept(T.COMMA))
          expect(T.RBRACE, "'}'")
        }
        node(MapLit(entries, t.pos))
      }
      T.DOT -> fail("leading-dot names are not supported", t.pos)
      T.IDENT -> {
        if (at(T.LPAREN)) {
          advance()
          val args = exprList(T.RPAREN)
          if (t.text == "has") {
            val s = args.singleOrNull() as? Select
            if (s == null || s.optional) fail("has() takes a field selection, as in has(a.b)", t.pos)
            node(s.copy(test = true))
          } else node(Call(null, t.text, args, t.pos))
        } else if (t.text == "optional" && at(T.DOT)) {
          // optional.of(x), optional.none(), optional.ofNonZeroValue(x): namespaced functions.
          advance()
          val name = expect(T.IDENT, "a function name")
          expect(T.LPAREN, "'('")
          node(Call(null, "optional.${name.text}", exprList(T.RPAREN), name.pos))
        } else node(Ident(t.text, t.pos))
      }
      else -> fail(if (t.type == T.EOF) "unexpected end of expression" else "unexpected '${t.text}'", t.pos)
    }
  }
}
