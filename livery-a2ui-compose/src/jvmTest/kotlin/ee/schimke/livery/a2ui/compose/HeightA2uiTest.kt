package ee.schimke.livery.a2ui.compose

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.a2ui.A2uiSurface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.livery.instantiate.TemplateInstantiator
import ee.schimke.livery.protocol.TemplateEvent
import java.io.File

@OptIn(ExperimentalTestApi::class)
val HeightA2uiTest by testSuite {
  testFixture { InlineTestSurface(null) } closeWith { close() } asContextForEach {
    test("unbounded catalog uses authored height") {
      runComposeUiTest {
        send(create, components("""{"sha256":"${InlineFixtures.banner.sha256().hex()}"}"""))
        setContent {
          MaterialTheme {
            Box(Modifier.width(360.dp).verticalScroll(rememberScrollState())) {
              A2uiSurface(surfaceModel = surface(), transitionSpec = null)
            }
          }
        }
        waitUntil(timeoutMillis = 10_000) { events.any { it.type == TemplateEvent.Type.Impression } }
        onNodeWithTag("livery:promo/banner@1:banner-classic").assertHeightIsEqualTo(TemplateInstantiator.authoredHeightDp(InlineFixtures.banner)!!.dp)
      }
    }
  }
}

@OptIn(ExperimentalTestApi::class)
val MinimumHeightA2uiTest by testSuite {
  testFixture { MinimumHeightSurface() } closeWith { close() } asContextForEach {
    test("unbounded catalog uses target minimum") {
      runComposeUiTest {
        send(create, banner)
        setContent {
          MaterialTheme {
            Box(Modifier.width(360.dp).verticalScroll(rememberScrollState())) {
              A2uiSurface(surfaceModel = surface(), transitionSpec = null)
            }
          }
        }
        waitUntil(timeoutMillis = 10_000) { events.any { it.type == TemplateEvent.Type.Impression } }
        onNodeWithTag("livery:promo/banner@1:banner-classic").assertHeightIsEqualTo(123.dp)
      }
    }

    test("bounded height is not replaced with the target minimum") {
      runComposeUiTest {
        send(create, banner)
        setContent {
          MaterialTheme {
            Box(Modifier.width(360.dp).height(200.dp)) {
              A2uiSurface(surfaceModel = surface(), transitionSpec = null)
            }
          }
        }
        waitUntil(timeoutMillis = 10_000) { events.any { it.type == TemplateEvent.Type.Impression } }
        onNodeWithTag("livery:promo/banner@1:banner-classic").assertHeightIsAtLeast(124.dp)
      }
    }
  }
}

@OptIn(ExperimentalTestApi::class)
private class MinimumHeightSurface : InlineTestSurface(null) {
  override fun prepare(tree: File) {
    val sidecar = File(tree, "designs/banner-classic/in-app.json")
    sidecar.writeText(sidecar.readText().replace("\"minWidthDp\": 280", "\"minHeightDp\": 123, \"minWidthDp\": 280"))
  }

  val banner = """{"version":"v0.9","updateComponents":{"surfaceId":"$SURFACE","components":[{"id":"root","component":"PromoBanner","headline":"Hello","cta":"Go"}]}}"""
}
