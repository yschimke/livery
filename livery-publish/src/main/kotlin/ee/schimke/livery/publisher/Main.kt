package ee.schimke.livery.publisher

import okio.ByteString.Companion.toByteString
import ee.schimke.livery.client.DevelopmentKey
import ee.schimke.livery.client.JavaCrypto
import ee.schimke.livery.client.ManifestVerifier
import ee.schimke.livery.client.TrustPolicy
import ee.schimke.livery.client.TrustedKey
import ee.schimke.livery.client.Verification
import ee.schimke.livery.protocol.Manifest
import ee.schimke.livery.protocol.ManifestSignature
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.Base64
import java.util.EnumSet
import kotlin.system.exitProcess
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json

private const val USAGE = """livery — build, sign and check a template catalog

  livery explain <src> --contract <id@major> [--platform android] [--locale en] [--app-version 1]
      [--now <date|iso-instant>] [--user preview] [--segments a,b] [--fact key=value]...
      [--width dp] [--height dp] [--mode light|dark] [--caps <json>] [--design id] [--variant name]
  livery explain <src> --scenarios <file.json>   simulate multiple slots, exit 1 for a missing winner
  livery keygen <name>                 writes <name>.key (private) and <name>.pub (raw public, base64)
  livery build <src> <out> [options]   validates <src> and writes a catalog to <out>
      --key <file> --key-id <id>           sign manifest.json (writes manifest.sig.json)
      --dev-key                            sign with Livery's development key instead: anyone can
                                           sign with it, so only debug builds should trust it
                                           (DevelopmentKey.trusted)
      --serial <n>                         default: now in ms (must only grow per channel); with
                                           SOURCE_DATE_EPOCH set, "now" is that time, so two
                                           builds of one tree write the same bytes (set it to
                                           the publish time, never an older one: apps refuse a
                                           lower serial, and the expiry counts from it)
      --inspect                            decode every .rc and check it reads and emits only what
                                           its sidecar declares
      --default-animations                 keep AndroidX's default animations in every template; by
                                           default a component asking for none lands at once (also
                                           `"defaultAnimations": true` in catalog.json or a sidecar)
      --a2ui <catalogId>                   also write a2ui-catalog.json: the catalog's contracts as
                                           A2UI components, the schema to prompt an agent with
      --github <owner/repo> --tag <tag>    flat layout addressed by that release's download URLs;
                                           upload with: gh release upload <tag> <out>/*
  livery keep-examples <src> --against <rev|dir>
                                       keeps the example data the base had that the tree no longer
                                       has, under contracts/examples/, so templates stay checked
                                       with it (livery check fails until it is kept)
  livery check <src> --against <rev|dir> [--inspect] [--deny-new-features] [--json | --markdown]
      [--max-initial-bytes <n>] [--max-update-bytes <n>]
                                       compares <src> with a git revision of its repository (e.g.
                                       origin/main) or another source tree: contract changes,
                                       template reads, emits, types and the minor they require,
                                       themes, experiments, seasons and placements (--markdown for a
                                       pull request comment). Exits 1 on incompatibility, a budget
                                       overrun or a new risky feature with --deny-new-features.
  livery verify <out> (--pub <file> --key-id <id> | --dev-key)
  livery sign-template <doc.rc> --contract <id@major> (--key <file> --key-id <id> | --dev-key)
                                       signs one document to play as that contract, for sending
                                       with a message (an A2UI `template`); prints the template
                                       JSON: {"inline": <base64>, "signature": {...}}
  livery preview <doc.rc> <out> --src <catalog> --contract <id@major> [--target <json>] [--title <t>]
                                       one document as an unsigned catalog in <out>/preview-<hash>/,
                                       checked against the contract, for a debug build to play
  livery import <doc.rc> <src> --as <design>/<name> --target <json> [--source <key>=<value>]...
                                       puts a document from any authoring tool into <src> as
                                       designs/<design>/<name>.rc with a sidecar read from the
                                       document; refuses names or types its contract doesn't declare
"""

fun main(args: Array<String>) {
  // Reports are UTF-8 (markdown with ·, × and –) whatever the platform's default charset: a CI
  // runner's can be ASCII, which prints each as `?`.
  System.setOut(java.io.PrintStream(java.io.FileOutputStream(java.io.FileDescriptor.out), true, Charsets.UTF_8))
  val a = args.toList()
  val extensions = LiveryCommand.installed()
  fun opt(name: String) = a.indexOf(name).takeIf { it >= 0 }?.let { a.getOrNull(it + 1) }
  // --key <file> --key-id <id>, or --dev-key for Livery's published development key.
  fun signingKey(): Pair<String, String>? = when {
    "--dev-key" in a -> {
      if (opt("--key") != null) error("--dev-key and --key are exclusive")
      System.err.println("signing with Livery's development key: apps that trust it accept anything anyone signs")
      DevelopmentSigningKey.PRIVATE_KEY to DevelopmentSigningKey.KEY_ID
    }
    else -> opt("--key")?.let { File(it).readText() to (opt("--key-id") ?: error("--key needs --key-id")) }
  }
  try {
    when (a.firstOrNull()) {
      "explain" -> try {
        exitProcess(explainCommand(a.drop(1)))
      } catch (e: IllegalArgumentException) {
        System.err.println(e.message)
        exitProcess(2)
      }
      "keygen" -> {
        val name = a.getOrNull(1) ?: usage()
        val k = Signing.generate()
        writePrivateKeyFile(File("$name.key"), k.privatePkcs8Base64 + "\n")
        File("$name.pub").writeText(k.publicRawBase64 + "\n")
        println("wrote $name.key (keep secret) and $name.pub (embed in apps)")
      }
      "build" -> {
        val src = File(a.getOrNull(1) ?: usage())
        val out = File(a.getOrNull(2) ?: usage())
        val layout = opt("--github")?.let {
          Layout.GitHubRelease(it.substringBefore('/'), it.substringAfter('/'), opt("--tag") ?: error("--github needs --tag"))
        } ?: Layout.Static
        val now = buildClock(System.getenv("SOURCE_DATE_EPOCH"))
        val processors = if ("--default-animations" in a) emptyList() else TemplateProcessor.Defaults
        val builder = if ("--inspect" in a) CatalogBuilder(now = now, inspect = CatalogBuilder.INSPECT, processors = processors) else CatalogBuilder(now = now, processors = processors)
        val result = builder.build(src, layout, opt("--serial")?.toLong())
        out.mkdirs()
        result.files.forEach { (path, bytes) -> File(out, path).writeByteString(bytes) }
        File(out, Manifest.FILE).writeByteString(result.manifestBytes)
        signingKey()?.let { (key, keyId) ->
          val sig = Signing.sign(result.manifestBytes, key, keyId)
          File(out, Manifest.SIGNATURE_FILE).writeText(Json.encodeToString(ManifestSignature.serializer(), sig))
        }
        val m = result.manifest
        opt("--a2ui")?.let { A2uiCatalogFile.write(out, it, m) }
        println("${m.catalog}/${m.channel} serial ${m.serial}: ${m.designs.size} designs, ${m.templates.size} templates, ${m.contracts.size} contracts, ${m.placements.size} placements -> $out")
      }
      "keep-examples" -> {
        val src = File(a.getOrNull(1) ?: usage())
        val against = opt("--against") ?: usage()
        val written = File(against).takeIf { it.isDirectory }?.let { KeptExamples.keep(src, it) } ?: run {
          val (temp, old) = CompatibilityCheck.atRevision(src, against)
          try { KeptExamples.keep(src, old) } finally { temp.deleteRecursively() }
        }
        if (written.isEmpty()) println("nothing to keep: every example $against had is current or kept")
        written.forEach { println("kept ${it.relativeTo(src)}") }
      }
      "check" -> {
        val src = File(a.getOrNull(1) ?: usage())
        val checked = CompatibilityCheck.check(src, opt("--against") ?: usage(), inspect = "--inspect" in a)
        // A template gaining a risky feature is a note by default; a catalog that admits none fails on it.
        val policy = if ("--deny-new-features" in a) CompatibilityCheck.denyNewFeatures(checked) else checked
        val problems = policy.problems.toMutableList()
        for ((flag, bytes) in listOf("--max-initial-bytes" to policy.downloads?.initialBytes, "--max-update-bytes" to policy.downloads?.updateBytes)) {
          if (flag !in a) continue
          val limit = opt(flag)?.toLongOrNull()?.takeIf { it >= 0 } ?: usage()
          if (bytes == null) problems += "$flag cannot be checked without a valid catalog and comparison base"
          else if (bytes > limit) problems += "$flag exceeded ($bytes > $limit)"
        }
        val report = policy.copy(problems = problems)
        if ("--json" in a) println(Json { prettyPrint = true; encodeDefaults = false }.encodeToString(CompatibilityCheck.Report.serializer(), report))
        else if ("--markdown" in a) print(CompatibilityCheck.markdown(report))
        else print(CompatibilityCheck.text(report))
        if (!report.ok) exitProcess(1)
      }
      "verify" -> {
        val out = File(a.getOrNull(1) ?: usage())
        val trusted = if ("--dev-key" in a) DevelopmentKey.trusted
          else TrustedKey(opt("--key-id") ?: usage(), Base64.getDecoder().decode(File(opt("--pub") ?: usage()).readText().trim()).toByteString())
        val sig = Json.decodeFromString(ManifestSignature.serializer(), File(out, Manifest.SIGNATURE_FILE).readText())
        val bytes = File(out, Manifest.FILE).readByteString()
        val v = runBlocking { ManifestVerifier(JavaCrypto, TrustPolicy.Signed(listOf(trusted)))
          .verify(bytes, sig) { Json { ignoreUnknownKeys = true }.decodeFromString(Manifest.serializer(), it.utf8()) } }
        when (v) {
          is Verification.Accepted -> println("ok: ${v.manifest.catalog}/${v.manifest.channel} serial ${v.manifest.serial}")
          is Verification.Rejected -> { System.err.println("rejected: ${v.reason}"); exitProcess(1) }
        }
      }
      "sign-template" -> {
        val doc = File(a.getOrNull(1) ?: usage()).readByteString()
        val (key, keyId) = signingKey() ?: usage()
        val sig = Signing.signTemplate(doc, opt("--contract") ?: usage(), key, keyId)
        println(Json.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), kotlinx.serialization.json.buildJsonObject {
          put("inline", kotlinx.serialization.json.JsonPrimitive(doc.base64()))
          put("signature", Json.encodeToJsonElement(ManifestSignature.serializer(), sig))
        }))
      }
      "preview" -> {
        val doc = File(a.getOrNull(1) ?: usage())
        val out = File(a.getOrNull(2) ?: usage())
        val ref = opt("--contract") ?: usage()
        val json = Json { ignoreUnknownKeys = false }
        val contract = File(opt("--src") ?: usage(), "contracts").listFiles().orEmpty().filter { it.extension == "json" }
          .map { json.decodeFromString(ee.schimke.livery.protocol.Contract.serializer(), it.readText()) }
          .filter { it.ref == ref }.maxByOrNull { it.minor } ?: error("no contract $ref in ${opt("--src")}/contracts")
        val target = opt("--target")?.let { json.decodeFromString(ee.schimke.livery.protocol.Target.serializer(), it) }
        val result = if (target != null) PreviewCatalog.build(contract, doc.readByteString(), target, opt("--title"))
          else PreviewCatalog.build(contract, doc.readByteString(), title = opt("--title"))
        val dir = PreviewCatalog.write(result, out)
        println("${result.channel}: unsigned preview of ${doc.name} for $ref -> $dir")
      }
      "import" -> {
        val doc = File(a.getOrNull(1) ?: usage(extensions))
        val src = File(a.getOrNull(2) ?: usage(extensions))
        val (design, name) = (opt("--as") ?: usage(extensions)).split('/', limit = 2).takeIf { it.size == 2 } ?: usage(extensions)
        val target = Json.decodeFromString(ee.schimke.livery.protocol.Target.serializer(), opt("--target") ?: usage(extensions))
        val source = a.withIndex().filter { it.value == "--source" }.mapNotNull { a.getOrNull(it.index + 1) }
          .associate { it.substringBefore('=') to it.substringAfter('=', "") }
        val i = TemplateImport.into(src, design, name, doc.readByteString(), target, source)
        println("${i.rc} for ${i.contract}: reads ${i.spec.reads}, emits ${i.spec.emits}")
      }
      else -> {
        val ext = extensions.firstOrNull { it.name == a.firstOrNull() } ?: usage(extensions)
        exitProcess(ext.run(a.drop(1), System.getenv()))
      }
    }
  } catch (e: CatalogProblems) {
    System.err.println(e.message); exitProcess(2)
  }
}

private fun usage(extensions: List<LiveryCommand> = LiveryCommand.installed()): Nothing {
  System.err.println(USAGE + extensions.joinToString("") { it.usage.trimEnd() + "\n" })
  exitProcess(64)
}

/**
 * The clock `livery build` stamps a manifest with (`serial`, `generatedAtEpochMs`,
 * `expiresAtEpochMs`): the wall clock, or [sourceDateEpoch] when set — the reproducible-builds
 * convention (https://reproducible-builds.org/specs/source-date-epoch/), seconds since the epoch —
 * so that a build of one tree at one commit writes the same catalog, byte for byte, wherever it runs.
 */
internal fun buildClock(sourceDateEpoch: String?): () -> Long {
  val fixed = sourceDateEpoch?.trim()?.takeIf { it.isNotEmpty() }?.let {
    requireNotNull(it.toLongOrNull()) { "SOURCE_DATE_EPOCH must be whole seconds since the epoch, not '$it'" } * 1000
  }
  return if (fixed != null) { { fixed } } else { { System.currentTimeMillis() } }
}

/**
 * Creates [file] with `0600` (`rw-------`) permissions prior to writing private key bytes, so the
 * key is never readable by group/other even briefly. Falls back to best-effort owner-only
 * permissions on non-POSIX filesystems.
 */
internal fun writePrivateKeyFile(file: File, content: String) {
  file.parentFile?.mkdirs()
  val path = file.toPath()
  val bytes = content.toByteArray(Charsets.UTF_8)
  try {
    Files.deleteIfExists(path)
    val attr = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))
    Files.newByteChannel(
      path,
      EnumSet.of(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE),
      attr,
    ).use { channel ->
      val buf = ByteBuffer.wrap(bytes)
      while (buf.hasRemaining()) channel.write(buf)
    }
  } catch (_: UnsupportedOperationException) {
    file.writeBytes(bytes)
    file.setReadable(false, false)
    file.setWritable(false, false)
    file.setExecutable(false, false)
    file.setReadable(true, true)
    file.setWritable(true, true)
  }
}
