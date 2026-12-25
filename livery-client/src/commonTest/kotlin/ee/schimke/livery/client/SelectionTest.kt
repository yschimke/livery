package ee.schimke.livery.client

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertNull

val SelectionTest by testSuite {
  test("picks highest level the player can draw") {
    assertEquals(1, pick(TemplateQuery("live/status-tile@1", Fx.inApp))) // v8, not v9
  }

  test("chosen design wins over default variant") {
    assertEquals(5, pick(TemplateQuery("live/status-tile@1", Fx.inApp, designId = "tile-retro")))
  }

  test("launcher needs its size covered") {
    assertEquals(3, pick(TemplateQuery("live/status-tile@1", Fx.launcher, widthDp = 200, heightDp = 100)))
    assertNull(pick(TemplateQuery("live/status-tile@1", Fx.launcher, widthDp = 50, heightDp = 100)))
  }

  test("wear widget matches container and baked theme") {
    assertEquals(4, pick(TemplateQuery("live/status-tile@1", Fx.wearSmall)))
    assertNull(pick(TemplateQuery("live/status-tile@1", Fx.wearSmall.copy(container = "wear:large"))))
  }

  test("revoked designs are never picked") {
    val revoked = m.copy(designs = m.designs.map { if (it.id == "tile-retro") it.copy(revoked = true) else it })
    assertEquals("tile-default", TemplateSelector.select(revoked, TemplateQuery("live/status-tile@1", Fx.inApp, designId = "tile-retro"))?.designId)
  }

  test("other major is not played") {
    assertNull(pick(TemplateQuery("live/status-tile@2", Fx.inApp)))
  }
}

private val m = Fx.manifest()

private fun pick(q: TemplateQuery) = TemplateSelector.select(m, q)?.let { e -> m.templates.indexOf(e) }

val AutomaticSelectionTest by testSuite {
  test("a skin nobody installed is never picked automatically") {
    val m = Fx.manifest().let { it.copy(designs = it.designs.map { d -> if (d.id == "tile-retro") d.copy(variant = "default") else d }) }
    val auto = { d: ee.schimke.livery.protocol.Design -> d.install == ee.schimke.livery.protocol.InstallPolicy.Always }
    repeat(3) { assertEquals("tile-default", TemplateSelector.select(m, TemplateQuery("live/status-tile@1", Fx.launcher, 200, 100), automatic = auto)?.designId) }
  }
}
