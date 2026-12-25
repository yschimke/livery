package ee.schimke.livery.compose

import de.infix.testBalloon.framework.core.testSuite
import okio.ByteString.Companion.toByteString
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import ee.schimke.composeai.rcplayer.compose.RcDisplay
import ee.schimke.livery.client.ActionRouter
import ee.schimke.livery.client.BindResult
import ee.schimke.livery.client.Clock
import ee.schimke.livery.client.ContractBinder
import ee.schimke.livery.client.FetchResult
import ee.schimke.livery.client.Fetcher
import ee.schimke.livery.client.JavaCrypto
import ee.schimke.livery.client.LoadedTemplate
import ee.schimke.livery.client.MemoryBlobStore
import ee.schimke.livery.client.MemoryKeyValueStore
import ee.schimke.livery.client.RenderPlan
import ee.schimke.livery.client.StaticSource
import ee.schimke.livery.client.TemplateRepository
import ee.schimke.livery.client.TrustPolicy
import ee.schimke.livery.protocol.Contract
import ee.schimke.livery.protocol.PlayerCapabilities
import ee.schimke.livery.protocol.Surfaces
import ee.schimke.livery.protocol.Target
import ee.schimke.livery.protocol.TemplateEntry
import ee.schimke.livery.twins.BannerData
import ee.schimke.livery.twins.BannerTwin
import ee.schimke.livery.twins.PollData
import ee.schimke.livery.twins.PollOption
import ee.schimke.livery.twins.PollTwin
import java.io.File
import kotlin.math.abs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

/**
 * The benchmark compares a feed of Livery templates with a feed of their Compose UI twins
 * (livery-baselineprofile/twins). That is only a comparison if both draw the same cards: each
 * sample template and its twin are rendered with the same data, size and density, and must match
 * pixel for pixel but for antialiasing. Both renders are kept in build/twin-parity to look at.
 */
val TwinRenderParityTest by testSuite {
  testFixture {
    object {
      val repository = TemplateRepository(
        StaticSource("https://catalog.invalid/"),
        Fetcher { _, _ -> FetchResult.Failed(503, "offline") },
        JavaCrypto,
        TrustPolicy.AllowUnsigned,
        MemoryBlobStore(),
        MemoryKeyValueStore(),
        clock,
        listOf(PlayerCapabilities(Surfaces.IN_APP, maxRcApiLevel = 7, profiles = setOf("androidx"))),
      )

      val host = LiveryHost(repository, ActionRouter(emptyMap(), { false }, { }, clock), { }, clock)

      fun compare(name: String, contractFile: String, data: JsonObject, twin: @Composable () -> Unit) {
        compare(name, contractFile, data, name, HEIGHT, { it(Modifier) }, { plan, modifier -> LiveryTemplate(plan, host, modifier) }, { twin() })
      }

      fun compare(
        name: String,
        contractFile: String,
        data: JsonObject,
        design: String,
        height: Int,
        frame: @Composable (@Composable (Modifier) -> Unit) -> Unit,
        liveryContent: @Composable (RenderPlan, Modifier) -> Unit,
        twinContent: @Composable (Modifier) -> Unit,
      ) {
        val contract = TemplateRepository.DefaultJson.decodeFromString(Contract.serializer(), File(samples, "contracts/$contractFile.json").readText())
        val template = LoadedTemplate(
          entry = TemplateEntry(design, 0, design, contract.ref, Target(Surfaces.IN_APP, 7)),
          design = null,
          bytes = File(samples, "designs/$design/in-app.rc").readBytes().toByteString(),
          origin = LoadedTemplate.Origin.Bundled,
          contract = contract,
        )
        val bindings = (ContractBinder.bind(contract, data) as? BindResult.Ok)?.bindings ?: error("$design: ${ContractBinder.bind(contract, data)}")
        runBlocking { host.resources.readyToDraw(template, RcDisplay(DENSITY)) }
        val plan = RenderPlan(template, contract, bindings)
        val livery = render(height) { frame { liveryContent(plan, it) } }
        val compose = render(height) { frame(twinContent) }
        File(out, "$name-livery.png").writeBytes(livery.encodeToData(EncodedImageFormat.PNG)!!.bytes)
        File(out, "$name-compose.png").writeBytes(compose.encodeToData(EncodedImageFormat.PNG)!!.bytes)
        val differ = differingPixels(livery, compose, height)
        val share = differ.toDouble() / (WIDTH * height)
        println("$name: ${"%.2f".format(share * 100)}% of pixels differ ($differ)")
        assertTrue(share < MAX_DIFFERING, "$name: ${"%.2f".format(share * 100)}% of pixels differ from its twin; see ${out.absolutePath}")
      }
    }
  } asContextForEach {
    test("the banner twin draws the banner template") {
      val data = BannerData("Try Premium free", "Offline downloads and no ads for 30 days.", "Start trial")
      val json = JsonObject(mapOf("headline" to JsonPrimitive(data.headline), "body" to JsonPrimitive(data.body), "cta" to JsonPrimitive(data.cta)))
      compare("banner-classic", "promo-banner", json) { BannerTwin(data) }
    }

    test("the poll twin draws the poll template") {
      compare("poll-card", "poll", pollJson) { PollTwin(pollData) }
    }

    /** The benchmark's full-screen document: the same frame around each lane, which must still match. */
    test("the poll twin matches in the full screen frame") {
      compare("poll-card-full-screen", "poll", pollJson, design = "poll-card", height = FULL_HEIGHT, frame = { content -> Box(Modifier.fillMaxSize().padding(16.dp)) { content(Modifier.fillMaxWidth()) } }, liveryContent = { plan, modifier -> LiveryTemplate(plan, host, modifier) }, twinContent = { modifier -> PollTwin(pollData, modifier) })
    }
  }
}

    private const val WIDTH = 720

    private const val HEIGHT = 640

    private const val FULL_HEIGHT = 1600

    private const val DENSITY = 2f

    private const val FRAME_NANOS = 16_666_667L

    private const val CHANNEL_TOLERANCE = 48

    private const val MAX_DIFFERING = 0.01

private val samples by lazy { File(requireNotNull(System.getProperty("livery.samples")) { "run through Gradle: gradle/sample-catalogs.gradle.kts" }) }

private val clock = Clock { 1_000L }

private val out by lazy { File("build/twin-parity").also { it.mkdirs() } }

private val pollData = PollData(
  "Which language do you write your UI in?",
  "129 votes · you voted",
  listOf(PollOption("Kotlin", 0.53f, "53%", "✓"), PollOption("Swift", 0.26f, "26%"), PollOption("TypeScript", 0.21f, "21%")),
)

private val pollJson = JsonObject(
  mapOf(
    "question" to JsonPrimitive(pollData.question),
    "summary" to JsonPrimitive(pollData.summary),
    "options" to JsonArray(
      pollData.options.map {
        JsonObject(
          buildMap {
            put("label", JsonPrimitive(it.label))
            put("share", JsonPrimitive(it.share))
            put("result", JsonPrimitive(it.result))
            if (it.mark.isNotEmpty()) put("mark", JsonPrimitive(it.mark))
          },
        )
      },
    ),
  ),
)

private fun render(height: Int, content: @Composable () -> Unit): Image {
  val scene = ImageComposeScene(WIDTH, height, Density(DENSITY)) { Box(Modifier.width((WIDTH / DENSITY).dp)) { content() } }
  return try {
    scene.render(0L)
    scene.render(FRAME_NANOS)
  } finally {
    scene.close()
  }
}

/** Pixels that differ by more than antialiasing does, in any channel. */
private fun differingPixels(a: Image, b: Image, height: Int): Int {
  val pa = Bitmap().apply { allocN32Pixels(WIDTH, height) }.also { a.readPixels(it) }
  val pb = Bitmap().apply { allocN32Pixels(WIDTH, height) }.also { b.readPixels(it) }
  var count = 0
  for (y in 0 until height) for (x in 0 until WIDTH) {
    val ca = pa.getColor(x, y)
    val cb = pb.getColor(x, y)
    if ((0 until 32 step 8).any { abs(((ca ushr it) and 0xff) - ((cb ushr it) and 0xff)) > CHANNEL_TOLERANCE }) count++
  }
  return count
}
