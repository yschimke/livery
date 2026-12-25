package ee.schimke.livery.compose

import de.infix.testBalloon.framework.core.testSuite
import androidx.compose.foundation.layout.width
import ee.schimke.composeai.rcplayer.edit.withoutDefaultAnimations
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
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
import ee.schimke.livery.client.PlanResult
import ee.schimke.livery.client.RenderPlan
import ee.schimke.livery.client.StaticSource
import ee.schimke.livery.client.TemplateRepository
import ee.schimke.livery.client.TrustPolicy
import ee.schimke.livery.client.slotTag
import ee.schimke.livery.protocol.Contract
import ee.schimke.livery.protocol.PlayerCapabilities
import ee.schimke.livery.protocol.Surfaces
import ee.schimke.livery.protocol.Target
import ee.schimke.livery.protocol.TemplateEntry
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okio.ByteString.Companion.toByteString

/**
 * What a template draws is in the semantics tree, for screen readers and UI automation, as a card
 * written in Compose UI would be: each text a node of its own, a tap target a clickable that reads
 * the texts it holds, under the slot's test tag. Android gives an accessibility node one text, the
 * first of its semantics' texts, so a node holding several (as rc-players' flat layout did for a
 * clickable's or a container's texts) loses all but one to TalkBack and to find-by-text.
 */
@OptIn(ExperimentalTestApi::class)
val TemplateSemanticsTest by testSuite {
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

      val votes = ArrayList<Map<String, String>>()

      val host = LiveryHost(
        repository,
        ActionRouter(mapOf("app:vote" to { _, _, args -> votes += args }), { false }, { }, clock),
        { },
        clock,
      )

      /** [plan]'s template, played in a slot: the unmerged semantics nodes that hold more than one text. */
      fun texts(plan: RenderPlan): List<List<String>> {
        var shared: List<List<String>> = emptyList()
        runComposeUiTest {
          setContent { LiverySlot(1, host, Modifier.width(360.dp)) { PlanResult.Ready(plan) } }
          waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag(plan.slotTag).fetchSemanticsNodes().isNotEmpty() }
          waitForIdle()
          shared = textsSharingANode()
        }
        return shared
      }
    }
  } asContextForEach {
    test("a templates texts are each in the semantics tree") {
      runComposeUiTest {
        val plan = pollPlan()
        setContent { LiverySlot(1, host, Modifier.width(360.dp)) { PlanResult.Ready(plan) } }
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag(plan.slotTag).fetchSemanticsNodes().isNotEmpty() }

        onNodeWithTag(plan.slotTag).assertExists()
        onNodeWithText(QUESTION).assertExists()
        // Each option is a tap target that reads as its label, its mark and its result together.
        onNodeWithText("Kotlin").assertHasClickAction().assert(hasText("✓")).assert(hasText("53%"))
        for (text in listOf("Kotlin", "✓", "53%", "Swift", "26%", "129 votes · you voted")) {
          onNodeWithText(text, useUnmergedTree = true).assertExists()
        }
        val shared = textsSharingANode()
        assertTrue(shared.isEmpty(), "texts that share a semantics node, of which Android reads only the first: $shared")

        onNodeWithText("Swift").performClick()
        waitForIdle()
        assertEquals(listOf(mapOf("option" to "1")), votes)
      }
    }

    test("no sample templates texts share a node") {
      val contracts = File(samples, "contracts").listFiles()!!.associate { file ->
        TemplateRepository.DefaultJson.decodeFromString(Contract.serializer(), file.readText()).ref to file
      }
      val designs = File(samples, "designs").listFiles()!!.filter { File(it, "in-app.rc").exists() }.sortedBy { it.name }
      assertTrue(designs.size >= 6, "the sample catalog has no designs: ${samples.absolutePath}")
      // A committed sample this player cannot play (cannotPlay) draws no card, so it has nothing to say.
      val played = designs.associate { design ->
        val ref = Regex("\"contract\"\\s*:\\s*\"([^\"]+)\"").find(File(design, "design.json").readText())!!.groupValues[1]
        val plan = plan(design.name, contracts.getValue(ref), example = null)
        runBlocking { host.resources.readyToDraw(plan.template) }
        design.name to plan.takeUnless { host.resources.cannotPlay(it.template) }
      }
      assertTrue(played.values.count { it != null } >= 3, "too few sample templates played: ${played.filterValues { it == null }.keys} cannot play")
      val shared = played.mapNotNull { (name, plan) -> plan?.let { name to texts(it) } }.toMap().filterValues { it.isNotEmpty() }
      assertTrue(shared.isEmpty(), "texts that share a semantics node, of which Android reads only the first: $shared")
    }
  }
}

@OptIn(ExperimentalTestApi::class)
private const val QUESTION = "Which language do you write your UI in?"

@OptIn(ExperimentalTestApi::class)
private val samples by lazy { File(requireNotNull(System.getProperty("livery.samples")) { "run through Gradle: gradle/sample-catalogs.gradle.kts" }) }

@OptIn(ExperimentalTestApi::class)
private val clock = Clock { 1_000L }

@OptIn(ExperimentalTestApi::class)
/** The unmerged semantics nodes that hold more than one text. */
  private fun SemanticsNodeInteractionsProvider.textsSharingANode(): List<List<String>> =
    onAllNodes(isRoot().not().or(isRoot()), useUnmergedTree = true)
      .fetchSemanticsNodes()
      .mapNotNull { node -> node.config.getOrNull(SemanticsProperties.Text)?.map { it.text }?.takeIf { it.size > 1 } }

@OptIn(ExperimentalTestApi::class)
private fun pollPlan(): RenderPlan = plan("poll-card", File(samples, "contracts/poll.json"), example = "voted")

@OptIn(ExperimentalTestApi::class)
/** [design]'s in-app template, bound to its contract's [example] (by default its first). */
  private fun plan(design: String, contractFile: File, example: String?): RenderPlan {
    val contract = TemplateRepository.DefaultJson.decodeFromString(Contract.serializer(), contractFile.readText())
    val template = LoadedTemplate(
      entry = TemplateEntry(design, 0, design, contract.ref, Target(Surfaces.IN_APP, 7)),
      design = null,
      bytes = published(File(samples, "designs/$design/in-app.rc").readBytes()),
      origin = LoadedTemplate.Origin.Bundled,
      contract = contract,
    )
    val examples = TemplateRepository.DefaultJson.parseToJsonElement(contractFile.readText()).jsonObject.getValue("examples").jsonObject
    val data = (if (example == null) examples.values.first() else examples.getValue(example)) as JsonObject
    val bindings = (ContractBinder.bind(contract, data) as? BindResult.Ok)?.bindings ?: error("${ContractBinder.bind(contract, data)}")
    return RenderPlan(template, contract, bindings)
  }

@OptIn(ExperimentalTestApi::class)
/**
   * [bytes] as a catalog publishes them: `livery build` takes AndroidX's default layout animations out
   * (livery-catalog's `TemplateProcessor.WithoutDefaultAnimations`), so a card takes no lookahead pass
   * and the player's flat layout draws it, as it does in an app. A document it cannot decode is
   * published as it is.
   */
  private fun published(bytes: ByteArray) =
    runCatching { RcDocumentCodec.encode(RcDocumentCodec.decode(bytes).withoutDefaultAnimations()) }.getOrDefault(bytes).toByteString()
