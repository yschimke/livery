@file:Suppress("RestrictedApi", "RestrictedApiAndroidX")

package ee.schimke.livery.capture

import androidx.compose.remote.creation.compose.action.combinedAction
import androidx.compose.remote.creation.compose.action.valueChangeAction
import androidx.compose.remote.creation.compose.layout.RemoteColumn
import androidx.compose.remote.creation.compose.layout.RemoteText
import androidx.compose.remote.creation.compose.modifier.RemoteModifier
import androidx.compose.remote.creation.compose.modifier.clickable
import androidx.compose.remote.creation.compose.modifier.fillMaxSize
import androidx.compose.remote.creation.compose.state.MutableRemoteBoolean
import androidx.compose.runtime.remember
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.livery.instantiate.TemplateInspector
import ee.schimke.livery.protocol.ActionSpec
import ee.schimke.livery.protocol.Contract
import ee.schimke.livery.protocol.InputSpec
import ee.schimke.livery.protocol.Surfaces
import ee.schimke.livery.protocol.Target
import ee.schimke.livery.protocol.ValueType
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import org.robolectric.RuntimeEnvironment

val LiveryCaptureTest by testSuite {
  robolectricTestSuite<LiveryCaptureTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35; qualifiers = "mdpi" },
  )
}

internal class LiveryCaptureTestContent : RobolectricTestSuiteContent({
  test("captures and describes the template") {
    runBlocking {
      val t = card()
      assertEquals(listOf("theme.primary", "title"), t.reads)
      assertEquals(listOf("open"), t.emits)
      assertEquals(mapOf("tool" to "capture", "design" to "card"), t.source)
      assertEquals(emptyList(), TemplateInspector.typeProblems(t.bytes, contract), "the publisher's type check passes")
      assertTrue("\"reads\"" in t.sidecar() && "\"launcher-widget\"" in t.sidecar())

    }
  }

  test("one tap changes local state and tracks it") {
    runBlocking {
      val t = LiveryCapture.capture(RuntimeEnvironment.getApplication(), launcher, 200, 100) {
        val v = LiveryValues(contract)
        val expanded = remember { MutableRemoteBoolean(false) }
        RemoteColumn(RemoteModifier.fillMaxSize().clickable(combinedAction(valueChangeAction(expanded, !expanded), v.action("expand", mapOf("section" to "specs"))))) {
          RemoteText(v.string("title"))
        }
      }
      assertEquals(listOf("expand"), t.emits, "the track action is in the document beside the state change")

    }
  }

  test("action arguments are checked") {
    assertEquals("demo/card@1 action 'expand' declares no arguments [note]", assertFailsWith<IllegalArgumentException> {
      runBlocking { LiveryCapture.capture(RuntimeEnvironment.getApplication(), launcher, 200, 100) { LiveryValues(contract).action("expand", mapOf("section" to "a", "note" to "x")) } }
    }.message)
    assertEquals("demo/card@1 action 'expand': missing argument 'section'", assertFailsWith<IllegalArgumentException> {
      runBlocking { LiveryCapture.capture(RuntimeEnvironment.getApplication(), launcher, 200, 100) { LiveryValues(contract).action("expand") } }
    }.message)
    Unit
  }

  test("refuses what the contract doesnt declare") {
    val v = LiveryValues(contract)
    assertEquals("demo/card@1 declares no value 'subtitle'", assertFailsWith<IllegalArgumentException> { v.string("subtitle") }.message)
    assertEquals("demo/card@1 declares 'is_on' as bool, not string", assertFailsWith<IllegalArgumentException> { v.string("is_on") }.message)
    assertFailsWith<IllegalArgumentException> {
      runBlocking { LiveryCapture.capture(RuntimeEnvironment.getApplication(), launcher, 200, 100) { LiveryValues(contract).action("share") } }
    }
    Unit
  }

  test("reads a contract from a catalog") {
    val c = LiveryCapture.contract(java.io.File("../samples/catalog"), "live/status-tile@1")
    assertEquals("toggle" in c.actions, true)
    assertFailsWith<IllegalArgumentException> { LiveryCapture.contract(java.io.File("../samples/catalog"), "live/nope@1") }
  }

  test("a design folder stays current") {
    runBlocking {
      val dir = Files.createTempDirectory("design").toFile()
      val folder = DesignFolder(dir)
      val templates = mapOf("launcher" to card())
      assertEquals(listOf("launcher.rc is missing", "launcher.json is missing"), folder.check(templates))
      folder.write(templates)
      assertEquals(emptyList(), folder.check(templates))
      dir.resolve("old.rc").writeBytes(byteArrayOf(1))
      assertEquals(listOf("old.rc is no longer captured"), folder.check(templates))
      folder.write(templates)
      assertEquals(emptyList(), folder.check(templates))
      // A template named like the design's own files is refused, never written over design.json.
      assertFailsWith<IllegalArgumentException> { folder.write(mapOf("design" to templates.getValue("launcher"))) }
      assertFailsWith<IllegalArgumentException> { folder.write(mapOf("../up" to templates.getValue("launcher"))) }
      Unit

    }
  }
})

private val contract by lazy { Contract(
  "demo/card", 1,
  inputs = mapOf(
    "title" to InputSpec(ValueType.String, required = true, default = JsonPrimitive("Title")),
    "is_on" to InputSpec(ValueType.Bool),
    "theme.primary" to InputSpec(ValueType.Color, role = "primary"),
  ),
  actions = mapOf(
    "open" to ActionSpec("navigate"),
    "expand" to ActionSpec("track", args = mapOf("section" to InputSpec(ValueType.String, required = true))),
  ),
) }

private val launcher by lazy { Target(Surfaces.LAUNCHER_WIDGET, 7, listOf("widgets")) }

private suspend fun card() = LiveryCapture.capture(RuntimeEnvironment.getApplication(), launcher, 200, 100, source = mapOf("design" to "card")) {
  val v = LiveryValues(contract)
  RemoteColumn(RemoteModifier.fillMaxSize().clickable(v.action("open"))) {
    RemoteText(v.string("title"), color = v.color("theme.primary"))
  }
}
