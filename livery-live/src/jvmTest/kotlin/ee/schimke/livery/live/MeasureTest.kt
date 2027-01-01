@file:OptIn(ExperimentalTestApi::class)

package ee.schimke.livery.live

import androidx.compose.ui.test.ExperimentalTestApi
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.disable
import de.infix.testBalloon.framework.core.testScope
import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertIs
import kotlin.time.measureTime

private val measuring = System.getProperty("live.measure") == "true"

/** What one changed row costs, live and flat: `-Plive.measure=true` (docs/LIVE_DATA.md has the numbers). */
val MeasureTest by testSuite(testConfig = if (measuring) TestConfig.testScope(isEnabled = false) else TestConfig.disable()) {
  for (rows in listOf(10, 100)) for (old in listOf(false, true)) {
    test("$rows rows, ${if (old) "flat" else "live"}") {
      val app = App(old = old, rows = rows)
      var talks = List(rows) { Talk("t$it", "Talk $it") }
      app.data.show(dataset(talks))
      val entry = catalog(rows).manifest.templates.single { it.isLive != old }
      app.play {
        waitUntil(timeoutMillis = 20_000) { "Talk ${rows - 1}" in texts() }
        val show = ArrayList<Double>()
        val drawn = ArrayList<Double>()
        repeat(120) { n ->
          talks = talks.toMutableList().also { it[n % rows] = it[n % rows].copy(name = "Talk $n.") }
          val next = dataset(talks)
          val total = measureTime {
            runOnUiThread { show += measureTime { assertIs<LiveUpdate.Shown>(app.data.show(next)) }.inWholeMicroseconds / 1000.0 }
            // Read from the screen: a flat slot plans off the main thread, so it can be idle before it draws.
            do waitForIdle() while ("Talk $n." !in texts())
          }
          drawn += total.inWholeMicroseconds / 1000.0
        }
        println("MEASURE rows=$rows ${if (old) "flat" else "live"} template=${entry.bytes}B show=${show.drop(40).median()}ms toDrawn=${drawn.drop(40).median()}ms")
      }
    }
  }
}

private fun List<Double>.median(): Double = sorted()[size / 2]
