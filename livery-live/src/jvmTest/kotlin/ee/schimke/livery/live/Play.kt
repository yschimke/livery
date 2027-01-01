@file:OptIn(ExperimentalTestApi::class)

package ee.schimke.livery.live

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import kotlin.test.assertEquals

internal fun App.play(block: ComposeUiTest.() -> Unit) = runSkikoComposeUiTest(Size(720f, 1280f), Density(2f)) {
  setContent { Screen() }
  block()
}

/** What the screen reads, from the top: a flattened layout's own texts are not in reading order. */
internal fun ComposeUiTest.texts(): List<String> =
  onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes()
    .sortedBy { it.boundsInRoot.top }
    .map { node -> node.config[SemanticsProperties.Text].joinToString("") }.filter { it.isNotEmpty() }

internal fun ComposeUiTest.shows(vararg texts: String) {
  runCatching { waitUntil(timeoutMillis = 5_000) { texts() == texts.toList() } }
  assertEquals(texts.toList(), texts())
}

/** Taps the [index]th thing that can be tapped: a talk's name, then its star. */
internal fun ComposeUiTest.tap(index: Int) {
  val node = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).fetchSemanticsNodes().sortedBy { it.boundsInRoot.top }[index]
  runOnUiThread { node.config[SemanticsActions.OnClick].action!!.invoke() }
}
