@file:OptIn(ExperimentalTestApi::class)

package ee.schimke.livery.live

import androidx.compose.ui.test.ExperimentalTestApi
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testScope
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.composeai.rcdata.RcDataChange
import ee.schimke.livery.live.capture.LiveTemplates
import ee.schimke.livery.protocol.TemplateEvent
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

private val a = Talk("a", "Ada")
private val b = Talk("b", "Bob")
private val c = Talk("c", "Cyd")

private fun App.show(vararg talks: Talk): List<RcDataChange> = assertIs<LiveUpdate.Shown>(data.show(dataset(talks.toList()))).changes

val LiveSlotTest by testSuite(testConfig = TestConfig.testScope(isEnabled = false)) {
  testFixture { App() } asContextForEach {
    test("a live template shows as many rows as there are, and follows them") {
      show(a, b)
      play {
        shows("Today", "Ada", "off", "0", "Bob", "off", "0")
        runOnUiThread { assertEquals(1, show(a, b.copy(starred = true)).size) }
        shows("Today", "Ada", "off", "0", "Bob", "on", "0")
        runOnUiThread { show(c, b.copy(starred = true), a, Talk("d", "Dee")) }
        shows("Today", "Cyd", "off", "0", "Bob", "on", "0", "Ada", "off", "0", "Dee", "off", "0")
        runOnUiThread { show() }
        shows("Today")
      }
    }

    test("what a person did in a row stays with it when the rows move") {
      show(a, b)
      play {
        shows("Today", "Ada", "off", "0", "Bob", "off", "0")
        tap(2)
        shows("Today", "Ada", "off", "0", "Bob", "off", "1")
        runOnUiThread { show(b, c, a) }
        shows("Today", "Bob", "off", "1", "Cyd", "off", "0", "Ada", "off", "0")
      }
    }

    test("a row's action reaches the app through the router, with the row's own fields") {
      show(a, b)
      onStar = { id -> show(a, b.copy(starred = id == "b")) }
      play {
        shows("Today", "Ada", "off", "0", "Bob", "off", "0")
        tap(3)
        shows("Today", "Ada", "off", "0", "Bob", "on", "0")
      }
      assertEquals(listOf(mapOf("id" to "b")), starred.toList())
      assertEquals(listOf("star"), events.filter { it.type == TemplateEvent.Type.Action }.map { it.action })
    }

    test("one dataset is planned, whatever changes after it") {
      show(a)
      play {
        shows("Today", "Ada", "off", "0")
        repeat(5) { n -> runOnUiThread { show(a.copy(name = "Ada $n")) }; waitForIdle() }
        shows("Today", "Ada 4", "off", "0")
      }
      assertEquals(1, events.count { it.type == TemplateEvent.Type.Impression })
    }

    test("a dataset the contract refuses leaves the last one") {
      show(a)
      assertIs<LiveUpdate.Invalid>(data.show(dataset(listOf(a, a))))
      play { shows("Today", "Ada", "off", "0") }
    }
  }

  test("an app without structured data gets the flat template of the same catalog, and it follows too") {
    val app = App(old = true)
    app.show(a, b)
    app.play {
      shows("Today", "Ada", "Bob")
      runOnUiThread { app.show(b, a) }
      shows("Today", "Bob", "Ada")
    }
  }

  test("a live template is flattened for a surface that only takes plain documents") {
    val plain = LiveDocuments.flatten(liveTemplate.bytes, dataset(listOf(a, b)))
    val facts = assertIs<ee.schimke.livery.instantiate.TemplateFacts>(ee.schimke.livery.instantiate.TemplateInspector.facts(plain))
    assertTrue("do star" in facts.emits, "${facts.emits}")
  }

  test("the sidecar of a live template says what the document reads and does") {
    assertEquals(listOf("talks.count", "title"), liveTemplate.reads)
    assertEquals(listOf("star"), liveTemplate.emits)
  }

  test("a live template that reads what the contract lacks is refused") {
    val other = object : ee.schimke.livery.protocol.ContractDef("demo/agenda", major = 1, title = "Agenda") {
      init { string("title"); list("talks", max = 3) { string("id", required = true) } }
    }.toContract()
    assertEquals(
      listOf("reads talks[].name, which isn't in demo/agenda@1", "reads talks[].starred, which isn't in demo/agenda@1", "emits star, which isn't an action of demo/agenda@1"),
      LiveTemplates.problems(liveTemplate.bytes, other),
    )
  }

  test("a live template that reads a field as another type, or lacks what its action needs, is refused") {
    val other = object : ee.schimke.livery.protocol.ContractDef("demo/agenda", major = 1, title = "Agenda") {
      init {
        string("title")
        list("talks", max = 3) { string("id", required = true); string("name"); string("starred") }
        action("star", "demo:star", arg = "talk")
      }
    }.toContract()
    assertEquals(
      listOf("reads talks[].starred as Boolean, which is String in demo/agenda@1", "star needs [talk], which talks[] doesn't have"),
      LiveTemplates.problems(liveTemplate.bytes, other),
    )
  }

  test("a contract declared from its class is the one written by hand") {
    val byHand = object : ee.schimke.livery.protocol.ContractDef("demo/agenda", major = 1) {
      init {
        string("title", required = true)
        list("talks", max = 1_000) {
          string("id", required = true)
          string("name", required = true, maxLength = 40)
          bool("starred", default = false)
        }
      }
    }.toContract()
    assertEquals(byHand.inputs, AgendaContract.toContract().inputs)
    assertEquals(byHand.lists, AgendaContract.toContract().lists)
  }

  test("a contract that leaves out a property of its class is refused") {
    val noTitle = object : LiveContractDef<Agenda>(Agenda.serializer(), "demo/agenda", major = 1) {
      init { list(Agenda::talks, key = Talk::id, max = 3) { string(Talk::id); string(Talk::name); bool(Talk::starred) } }
    }
    assertEquals("demo/agenda@1 doesn't declare [title] of ${Agenda.serializer().descriptor.serialName}", assertFailsWith<IllegalArgumentException> { noTitle.live }.message)
    val noName = assertFailsWith<IllegalArgumentException> {
      object : LiveContractDef<Agenda>(Agenda.serializer(), "demo/agenda", major = 1) {
        init { list(Agenda::talks, key = Talk::id, max = 3) { string(Talk::id); bool(Talk::starred) } }
      }
    }
    assertEquals("demo/agenda@1 list talks doesn't declare [name] of Talk", noName.message)
  }
}
