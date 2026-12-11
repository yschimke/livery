package ee.schimke.livery.projection

import ee.schimke.livery.client.BindResult
import ee.schimke.livery.client.Bindings
import ee.schimke.livery.client.ContractBinder
import ee.schimke.livery.protocol.Contract
import ee.schimke.livery.protocol.Manifest
import ee.schimke.livery.protocol.Projection
import ee.schimke.livery.protocol.ThemeRoles
import ee.schimke.livery.projection.cel.CelCompileResult
import ee.schimke.livery.projection.cel.CelEvalException
import ee.schimke.livery.projection.cel.CelEnvironment
import ee.schimke.livery.projection.cel.CelLimits
import ee.schimke.livery.projection.cel.CelProgram
import ee.schimke.livery.projection.cel.CelResult
import ee.schimke.livery.projection.cel.Scope
import ee.schimke.livery.projection.cel.fromJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * What a projection made of a value: the contract's dataset, already through [ContractBinder], and
 * the facts to select its design with.
 */
data class Projected(
  val projection: Projection,
  val contract: Contract,
  val data: JsonObject,
  val bindings: Bindings,
  val facts: Map<String, String>,
)

/** Why a projection that applied to a value didn't produce a dataset. */
data class ProjectionProblem(val projection: String, val message: String)

sealed interface ProjectionResult {
  data class Ok(val projected: Projected) : ProjectionResult
  /**
   * No projection drew it: none of its kind, none whose guard held, or every one that applied
   * failed ([problems]). The app draws its own fallback.
   */
  data class None(val problems: List<ProjectionProblem> = emptyList()) : ProjectionResult
}

/**
 * Runs a catalog's [Projection]s (PROTOCOL.md §9). Holds compiled expressions, so keep one per app;
 * it is safe to share between threads once built, as compiling an expression twice is harmless.
 */
class Projector(private val limits: CelLimits = CelLimits(), private val maxCached: Int = 512) {
  private val env = CelEnvironment(setOf(VALUE, CONTEXT), limits)
  private var programs: Map<String, CelCompileResult> = emptyMap()

  /** The expression's compiled program, or why it doesn't compile. */
  fun compile(source: String): CelCompileResult {
    programs[source]?.let { return it }
    val compiled = env.compile(source)
    // Copy-on-write: readers on other threads see an old or a new map, never a torn one.
    val next = if (programs.size >= maxCached) mapOf(source to compiled) else programs + (source to compiled)
    programs = next
    return compiled
  }

  /**
   * Projects [value], of [kind], with the app's [context]: the first applicable projection, by
   * priority and then id, whose dataset binds. A projection whose contract the manifest lacks, or
   * that is revoked, never applies.
   */
  fun project(manifest: Manifest, kind: String, value: JsonElement, context: JsonObject = EMPTY): ProjectionResult {
    val problems = mutableListOf<ProjectionProblem>()
    val candidates = manifest.projections
      .filter { it.kind == kind && !it.revoked }
      .sortedWith(compareByDescending<Projection> { it.priority }.thenBy { it.id })
    for (p in candidates) {
      val contract = manifest.contract(p.contract) ?: continue
      when (val r = apply(p, contract, value, context)) {
        is Applied.Ok -> return ProjectionResult.Ok(r.projected)
        is Applied.Skipped -> Unit
        is Applied.Failed -> problems += r.problems.map { ProjectionProblem(p.id, it) }
      }
    }
    return ProjectionResult.None(problems)
  }

  /** Runs one projection against one contract: what the publisher checks examples with, too. */
  fun apply(projection: Projection, contract: Contract, value: JsonElement, context: JsonObject = EMPTY): Applied {
    // Converted once for every expression of the projection, within the input depth limit.
    val scope = try {
      Scope.of(mapOf(VALUE to fromJson(value, limits.maxInputDepth), CONTEXT to fromJson(context, limits.maxInputDepth)))
    } catch (e: CelEvalException) {
      return Applied.Failed(listOf("input: ${e.message}"))
    }
    val problems = mutableListOf<String>()
    fun run(what: String, source: String): CelResult? = when (val c = compile(source)) {
      is CelCompileResult.Invalid -> { problems += "$what: ${c.message}"; null }
      is CelCompileResult.Ok -> c.program.eval(scope)
    }

    projection.`when`?.let { guard ->
      when (val r = run("when", guard)) {
        null -> return Applied.Failed(problems)
        is CelResult.Ok -> if (r.value != JsonPrimitive(true)) {
          if (r.value != JsonPrimitive(false)) return Applied.Failed(listOf("when: expected a bool, got ${r.value}"))
          return Applied.Skipped
        }
        CelResult.None -> return Applied.Skipped
        is CelResult.Error -> return Applied.Failed(listOf("when: ${r.message}"))
      }
    }

    val data = LinkedHashMap<String, JsonElement>()
    for ((name, source) in projection.inputs) {
      when (val r = run("inputs.$name", source)) {
        is CelResult.Ok -> data[name] = r.value
        is CelResult.Error -> problems += "inputs.$name: ${r.message}"
        CelResult.None, null -> Unit
      }
    }
    for ((name, source) in projection.lists) {
      when (val r = run("lists.$name", source)) {
        is CelResult.Ok -> if (r.value is JsonArray) data[name] = r.value else problems += "lists.$name: expected a list, got ${r.value}"
        is CelResult.Error -> problems += "lists.$name: ${r.message}"
        CelResult.None, null -> Unit
      }
    }
    val facts = LinkedHashMap<String, String>()
    for ((name, source) in projection.facts) {
      when (val r = run("facts.$name", source)) {
        is CelResult.Ok -> (r.value as? JsonPrimitive)?.takeIf { it.isString }?.let { facts[name] = it.content }
          ?: run { problems += "facts.$name: expected a string, got ${r.value}" }
        is CelResult.Error -> problems += "facts.$name: ${r.message}"
        CelResult.None, null -> Unit
      }
    }
    if (problems.isNotEmpty()) return Applied.Failed(problems)

    val dataset = JsonObject(data)
    return when (val bound = ContractBinder.bind(contract, dataset)) {
      is BindResult.Ok -> Applied.Ok(Projected(projection, contract, dataset, bound.bindings, facts))
      is BindResult.Invalid -> Applied.Failed(bound.problems.map { "${it.name}: ${it.message}" })
    }
  }

  sealed interface Applied {
    data class Ok(val projected: Projected) : Applied
    /** Its guard was false. */
    data object Skipped : Applied
    data class Failed(val problems: List<String>) : Applied
  }

  companion object {
    const val VALUE = "value"
    const val CONTEXT = "context"
    private val EMPTY = JsonObject(emptyMap())

    /**
     * What the publisher refuses in a projection before evaluating anything: an expression that
     * doesn't compile, or a name its contract doesn't have, or a theme role (the host's, never data).
     */
    fun declarationProblems(projection: Projection, contract: Contract, projector: Projector = Projector()): List<String> {
      val out = mutableListOf<String>()
      fun compiles(what: String, source: String) {
        (projector.compile(source) as? CelCompileResult.Invalid)?.let { out += "$what: ${it.message}" }
      }
      projection.`when`?.let { compiles("when", it) }
      for ((name, source) in projection.inputs) {
        when {
          name.startsWith(ThemeRoles.PREFIX) -> out += "inputs.$name: a theme role is the host's to fill"
          name !in contract.inputs -> out += "inputs.$name: not an input of ${contract.ref}"
        }
        compiles("inputs.$name", source)
      }
      for ((name, source) in projection.lists) {
        if (name !in contract.lists) out += "lists.$name: not a list of ${contract.ref}"
        compiles("lists.$name", source)
      }
      for ((name, source) in projection.facts) compiles("facts.$name", source)
      return out
    }
  }
}

/** For tests and tools: the compiled program of [source] in a projection's environment. */
fun Projector.program(source: String): CelProgram? = (compile(source) as? CelCompileResult.Ok)?.program
