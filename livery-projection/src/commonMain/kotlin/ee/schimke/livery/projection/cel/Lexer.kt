package ee.schimke.livery.projection.cel

internal enum class T {
  INT, UINT, DOUBLE, STRING, BYTES, IDENT, TRUE, FALSE, NULL,
  OR, AND, EQ, NE, LT, LE, GT, GE, IN,
  PLUS, MINUS, STAR, SLASH, PERCENT, BANG, QUESTION, COLON,
  DOT, DOT_QUESTION, COMMA, LBRACKET, LBRACKET_QUESTION, RBRACKET, LPAREN, RPAREN, LBRACE, RBRACE,
  EOF,
}

internal class Token(val type: T, val text: String, val pos: Int, val value: Any? = null)

/** CEL's reserved words: not identifiers, and not usable as field names after a dot either. */
private val RESERVED = setOf(
  "as", "break", "const", "continue", "else", "for", "function", "if", "import", "let", "loop",
  "package", "namespace", "return", "var", "void", "while",
)

/** Tokens per the CEL language definition's lexis (github.com/google/cel-spec, langdef.md). */
internal class Lexer(private val src: String) {
  private var i = 0

  fun tokens(): List<Token> {
    val out = mutableListOf<Token>()
    while (true) {
      val t = next()
      out += t
      if (t.type == T.EOF) return out
    }
  }

  private fun fail(message: String, at: Int = i): Nothing = throw CelSyntaxError(message, at)

  private fun peek(o: Int = 0): Char = if (i + o < src.length) src[i + o] else '\u0000'

  private fun skipSpaceAndComments() {
    while (i < src.length) {
      val c = src[i]
      when {
        c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\u000C' -> i++
        c == '/' && peek(1) == '/' -> { while (i < src.length && src[i] != '\n') i++ }
        else -> return
      }
    }
  }

  private fun next(): Token {
    skipSpaceAndComments()
    if (i >= src.length) return Token(T.EOF, "", i)
    val start = i
    val c = src[i]
    fun op(type: T, len: Int): Token { i += len; return Token(type, src.substring(start, i), start) }
    return when {
      c.isLetter() || c == '_' -> identOrString(start)
      c.isDigit() || (c == '.' && peek(1).isDigit()) -> number(start)
      c == '"' || c == '\'' -> Token(T.STRING, "", start, string(raw = false))
      c == '|' && peek(1) == '|' -> op(T.OR, 2)
      c == '&' && peek(1) == '&' -> op(T.AND, 2)
      c == '=' && peek(1) == '=' -> op(T.EQ, 2)
      c == '!' && peek(1) == '=' -> op(T.NE, 2)
      c == '<' && peek(1) == '=' -> op(T.LE, 2)
      c == '>' && peek(1) == '=' -> op(T.GE, 2)
      c == '<' -> op(T.LT, 1)
      c == '>' -> op(T.GT, 1)
      c == '+' -> op(T.PLUS, 1)
      c == '-' -> op(T.MINUS, 1)
      c == '*' -> op(T.STAR, 1)
      c == '/' -> op(T.SLASH, 1)
      c == '%' -> op(T.PERCENT, 1)
      c == '!' -> op(T.BANG, 1)
      c == '?' -> op(T.QUESTION, 1)
      c == ':' -> op(T.COLON, 1)
      c == '.' && peek(1) == '?' -> op(T.DOT_QUESTION, 2)
      c == '.' -> op(T.DOT, 1)
      c == ',' -> op(T.COMMA, 1)
      c == '[' && peek(1) == '?' -> op(T.LBRACKET_QUESTION, 2)
      c == '[' -> op(T.LBRACKET, 1)
      c == ']' -> op(T.RBRACKET, 1)
      c == '(' -> op(T.LPAREN, 1)
      c == ')' -> op(T.RPAREN, 1)
      c == '{' -> op(T.LBRACE, 1)
      c == '}' -> op(T.RBRACE, 1)
      else -> fail("unexpected character '$c'")
    }
  }

  private fun identOrString(start: Int): Token {
    // String prefixes: r/R raw, b/B bytes, and their combinations.
    val c0 = src[i].lowercaseChar()
    val c1 = peek(1)
    if ((c0 == 'r' || c0 == 'b') && (c1 == '"' || c1 == '\'')) {
      i++
      return if (c0 == 'r') Token(T.STRING, "", start, string(raw = true)) else fail("bytes literals are not supported", start)
    }
    if ((c0 == 'r' || c0 == 'b') && (c1.lowercaseChar() == 'r' || c1.lowercaseChar() == 'b') && c1.lowercaseChar() != c0 && (peek(2) == '"' || peek(2) == '\'')) {
      fail("bytes literals are not supported", start)
    }
    while (i < src.length && (src[i].isLetterOrDigit() || src[i] == '_')) i++
    val text = src.substring(start, i)
    return when (text) {
      "true" -> Token(T.TRUE, text, start)
      "false" -> Token(T.FALSE, text, start)
      "null" -> Token(T.NULL, text, start)
      "in" -> Token(T.IN, text, start)
      in RESERVED -> fail("'$text' is reserved", start)
      else -> Token(T.IDENT, text, start)
    }
  }

  private fun number(start: Int): Token {
    if (src[i] == '0' && (peek(1) == 'x' || peek(1) == 'X')) {
      i += 2
      val digitsStart = i
      while (i < src.length && src[i].isHexDigit()) i++
      if (i == digitsStart) fail("bad hex literal", start)
      val digits = src.substring(digitsStart, i)
      return intToken(start, digits, 16)
    }
    while (i < src.length && src[i].isDigit()) i++
    var isDouble = false
    if (peek() == '.' && peek(1).isDigit()) {
      isDouble = true
      i++
      while (i < src.length && src[i].isDigit()) i++
    }
    if (peek() == 'e' || peek() == 'E') {
      val save = i
      i++
      if (peek() == '+' || peek() == '-') i++
      if (!peek().isDigit()) { i = save } else {
        isDouble = true
        while (i < src.length && src[i].isDigit()) i++
      }
    }
    val text = src.substring(start, i)
    if (isDouble) {
      val d = text.toDoubleOrNull() ?: fail("bad number '$text'", start)
      return Token(T.DOUBLE, text, start, d)
    }
    return intToken(start, text, 10)
  }

  private fun intToken(start: Int, digits: String, radix: Int): Token {
    if (peek() == 'u' || peek() == 'U') {
      i++
      val v = digits.toULongOrNull(radix) ?: fail("uint literal out of range", start)
      return Token(T.UINT, src.substring(start, i), start, v)
    }
    // Kept as text: -9223372036854775808 is only in range once the parser applies its minus.
    return Token(T.INT, src.substring(start, i), start, digits to radix)
  }

  private fun Char.isHexDigit() = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

  private fun string(raw: Boolean): String {
    val q = src[i]
    val triple = peek(1) == q && peek(2) == q
    val start = i
    i += if (triple) 3 else 1
    val sb = StringBuilder()
    while (true) {
      if (i >= src.length) fail("unterminated string", start)
      val c = src[i]
      if (triple) {
        if (c == q && peek(1) == q && peek(2) == q) { i += 3; return sb.toString() }
      } else {
        if (c == q) { i++; return sb.toString() }
        if (c == '\n' || c == '\r') fail("newline in string", i)
      }
      if (c == '\\' && !raw) { i++; escape(sb) } else { sb.append(c); i++ }
    }
  }

  private fun escape(sb: StringBuilder) {
    val c = peek()
    i++
    when (c) {
      'a' -> sb.append('\u0007'); 'b' -> sb.append('\b'); 'f' -> sb.append('\u000C')
      'n' -> sb.append('\n'); 'r' -> sb.append('\r'); 't' -> sb.append('\t'); 'v' -> sb.append('\u000B')
      '\\' -> sb.append('\\'); '\'' -> sb.append('\''); '"' -> sb.append('"'); '`' -> sb.append('`'); '?' -> sb.append('?')
      'x', 'X' -> codePoint(sb, 2)
      'u' -> codePoint(sb, 4)
      'U' -> codePoint(sb, 8)
      in '0'..'3' -> {
        val digits = "$c${peek()}${peek(1)}"
        if (!digits.all { it in '0'..'7' }) fail("bad octal escape")
        i += 2
        sb.append(digits.toInt(8).toChar())
      }
      else -> fail("bad escape '\\$c'", i - 1)
    }
  }

  private fun codePoint(sb: StringBuilder, n: Int) {
    if (i + n > src.length) fail("short escape")
    val cp = src.substring(i, i + n).toIntOrNull(16) ?: fail("bad escape")
    i += n
    if (cp in 0xD800..0xDFFF || cp > 0x10FFFF) fail("escape is not a Unicode scalar value")
    appendCodePoint(sb, cp)
  }
}

internal fun appendCodePoint(sb: StringBuilder, cp: Int) {
  if (cp < 0x10000) sb.append(cp.toChar()) else {
    val v = cp - 0x10000
    sb.append((0xD800 + (v shr 10)).toChar())
    sb.append((0xDC00 + (v and 0x3FF)).toChar())
  }
}

/** A source that isn't CEL, or uses a part of it Livery doesn't support. [position] is a char offset. */
class CelSyntaxError(message: String, val position: Int) : Exception("$message at $position")
