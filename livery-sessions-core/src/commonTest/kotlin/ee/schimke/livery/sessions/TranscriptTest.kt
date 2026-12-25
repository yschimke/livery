package ee.schimke.livery.sessions

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertNull

val TranscriptTest by testSuite {
  test("steps belong to the turn their reply ends") {
    val items =
      transcript(
        listOf(
          person(1, "Add soil"),
          step(2, "find_entities"),
          step(3, "submit_draft"),
          reply(4, "Done"),
          person(5, "Bigger"),
          step(6, "submit_draft"),
        ),
      )
    assertEquals(4, items.size)
    val first = (items[1] as TranscriptItem.Turn).turn
    assertEquals(listOf(2L, 3L), first.steps.map { it.seq })
    assertEquals("Done", first.reply?.text)
    // Still working: steps, no reply yet.
    val last = (items[3] as TranscriptItem.Turn).turn
    assertEquals(listOf(6L), last.steps.map { it.seq })
    assertNull(last.reply)
  }

  test("a reply with no steps is a turn and interrupted steps end theirs") {
    val items = transcript(listOf(reply(1, "Hello"), step(2, "home_overview"), person(3, "Wait")))
    assertEquals(listOf(true, true, false), items.map { it is TranscriptItem.Turn })
    assertNull((items[1] as TranscriptItem.Turn).turn.reply)
  }

  test("a draft summary is said not a reply") {
    val summary = Message(3, Message.FROM_AGENT, Message.SUMMARY, "Bigger title")
    val items = transcript(listOf(step(2, "submit_draft"), summary))
    assertEquals(listOf(true, false), items.map { it is TranscriptItem.Turn })
  }

  test("tools read as words") {
    assertEquals("Find entities", stepTitle(step(1, "find_entities")))
    assertEquals("Step", stepTitle(Message(1, Message.FROM_AGENT, Message.STEP, "")))
  }

  test("codes read aloud") {
    assertEquals("K7QM4MD2".let(Codes::normalize), Codes.normalize("k7qm-4md2"))
    assertNull(Codes.normalize("K7QM-4MD0"), "0 is never in a code")
    assertEquals("K7QM-4MD2", Codes.format("K7QM4MD2"))
    assertEquals("Agent", Codes.cleanName("<>"))
    assertEquals("Claude (Opus)", Codes.cleanName("Claude (Opus)"))
  }
}

private fun person(seq: Long, text: String) = Message(seq, Message.FROM_PERSON, Message.COMMENT, text)

private fun step(seq: Long, tool: String) = Message(seq, Message.FROM_AGENT, Message.STEP, "ok", tool = tool)

private fun reply(seq: Long, text: String) = Message(seq, Message.FROM_AGENT, Message.MESSAGE, text)
