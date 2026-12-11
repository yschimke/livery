package ee.schimke.livery.projection.cel

import kotlinx.serialization.json.JsonElement

/**
 * Bounds on one expression. CEL has no loops or recursion, so every expression ends; these bound how
 * much it may cost on the way, since a catalog's expressions run on the device, over data from the
 * network.
 */
data class CelLimits(
  val maxSourceLength: Int = 4096,
  val maxNesting: Int = 48,
  val maxNodes: Int = 1024,
  /** Evaluation steps: one per node evaluated and one per comprehension iteration. */
  val maxSteps: Long = 20_000,
  val maxStringLength: Int = 65_536,
  val maxListSize: Int = 4096,
  /**
   * A list or map's size written out as JSON, roughly in characters, counting a value each time it
   * appears. Bounds what a result costs to write out and compare when an expression reuses values.
   */
  val maxValueSize: Long = 1_048_576,
  /** How deeply an input's JSON may nest; deeper input fails the expression before it runs. */
  val maxInputDepth: Int = 64,
)

/**
 * Livery's subset of [CEL](https://cel.dev), with no dependencies, on every platform the clients
 * run on. Compiling checks syntax, that every name is one of [variables] (or a comprehension's
 * variable), and that every call is a function the subset has. See docs/PROJECTIONS.md for what is
 * in the subset.
 */
class CelEnvironment(val variables: Set<String>, val limits: CelLimits = CelLimits()) {
  fun compile(source: String): CelCompileResult = try {
    val ast = Parser(source, limits).parse()
    check(ast, variables)
    CelCompileResult.Ok(CelProgram(source, ast, limits))
  } catch (e: CelSyntaxError) {
    CelCompileResult.Invalid(e.message ?: "invalid", e.position)
  }
}

sealed interface CelCompileResult {
  data class Ok(val program: CelProgram) : CelCompileResult
  data class Invalid(val message: String, val position: Int) : CelCompileResult
}

/** A compiled expression. Immutable: one program may be evaluated many times, from any thread. */
class CelProgram internal constructor(val source: String, private val ast: Expr, private val limits: CelLimits) {
  /**
   * Evaluates with [activation] as the variables' values. A variable the environment declares but
   * the activation lacks is an error where it is read, as in CEL.
   */
  fun eval(activation: Map<String, JsonElement>): CelResult = try {
    eval(Scope.of(activation.mapValues { fromJson(it.value, limits.maxInputDepth) }))
  } catch (e: CelEvalException) {
    CelResult.Error(e.message ?: "error")
  }

  /** Evaluates against inputs already converted, so several expressions over one input share it. */
  internal fun eval(scope: Scope): CelResult = try {
    val interpreter = Interpreter(limits)
    when (val v = interpreter.result(interpreter.eval(ast, scope))) {
      is Value.Err -> CelResult.Error(v.message)
      is Value.Opt -> v.v?.let { inner -> toJson(inner)?.let { CelResult.Ok(it) } ?: CelResult.None } ?: CelResult.None
      else -> CelResult.Ok(toJson(v) ?: error("unreachable"))
    }
  } catch (e: CelEvalException) {
    CelResult.Error(e.message ?: "error")
  } catch (e: RuntimeException) {
    // A defect in a built-in must fail this expression, never the app that runs a catalog's CEL.
    CelResult.Error("internal error: ${e::class.simpleName}: ${e.message}")
  }

  override fun toString() = source
}

sealed interface CelResult {
  /** The value, as JSON: ints as whole numbers, maps with string keys as objects. */
  data class Ok(val value: JsonElement) : CelResult
  /** `optional.none()`, or an optional chain that found nothing: the value is absent, not an error. */
  data object None : CelResult
  data class Error(val message: String) : CelResult
}
