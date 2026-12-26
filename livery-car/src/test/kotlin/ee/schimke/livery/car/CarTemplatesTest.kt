@file:Suppress("RestrictedApi")

package ee.schimke.livery.car

import androidx.car.app.HandshakeInfo
import androidx.car.app.model.Action
import androidx.car.app.model.CarIcon
import androidx.car.app.model.GridItem
import androidx.car.app.model.GridTemplate
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.OnClickDelegate
import androidx.car.app.model.Row
import androidx.car.app.model.SectionedItemTemplate
import androidx.car.app.model.Template
import androidx.car.app.testing.ScreenController
import androidx.car.app.testing.TestCarContext
import androidx.lifecycle.Lifecycle
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowLooper

@OptIn(ExperimentalLiveryCar::class)
val CarTemplatesTest by testSuite {
  robolectricTestSuite<CarTemplatesTestContent>("API 35", testConfig = TestConfig.robolectric { sdk = 35 })
}

@OptIn(ExperimentalLiveryCar::class)
internal class CarTemplatesTestContent : RobolectricTestSuiteContent({
  testFixture {
    object {
      val taps = mutableListOf<CarTap>()

      fun template(layout: CarLayout, apiLevel: Int, rows: Int = 6): Template =
        CarTemplates(apiLevel, rows, gridLimit = 6, CarIcon.APP_ICON, { null }, { taps += it })
          .template(CarSamples.content(layout), Action.APP_ICON)
    }
  } asContextForEach {
    test("a new host gets a grid and a list on one screen") {
      val template = assertIs<SectionedItemTemplate>(template(CarSamples.arriving, apiLevel = 8))
      assertEquals(listOf("Arriving", "Everything else"), template.sections.map { it.title.toString() })
    }

    test("an older host gets the grids items as rows") {
      val lists = assertIs<ListTemplate>(template(CarSamples.arriving, apiLevel = 7)).sectionedLists
      assertEquals(listOf("Garage door", "Gate"), titles(lists[0].itemList))
      tap((lists[1].itemList.items[0] as Row).onClickDelegate)
      assertEquals(listOf(CarTap("toggle", mapOf("id" to "porch"))), taps)
    }

    test("an older host gets a grid when that is all there is") {
      val grid = CarSamples.arriving.copy(sections = CarSamples.arriving.sections.take(1))
      val items = assertNotNull(assertIs<GridTemplate>(template(grid, apiLevel = 1)).singleList).items
      tap((items[1] as GridItem).onClickDelegate)
      assertEquals(listOf(CarTap("toggle", mapOf("id" to "gate"))), taps)
    }

    test("an empty heading or nothing to show is still a screen") {
      val headless = CarSamples.arriving.copy(sections = CarSamples.arriving.sections.map { it.copy(heading = "''") })
      val empty = CarSamples.arriving.copy(sections = CarSamples.arriving.sections.map { it.copy(`when` = "false") })
      assertEquals(2, (template(headless, 7) as ListTemplate).sectionedLists.size)
      assertEquals(2, (template(headless, 8) as SectionedItemTemplate).sections.size)
      assertIs<ListTemplate>(template(empty, 7))
      template(empty, 8)
    }

    test("rows past the hosts limit are left out") {
      val limited = assertIs<ListTemplate>(template(CarSamples.list, apiLevel = 7, rows = 3))
      assertEquals(listOf("Garage door", "Gate", "Porch light"), titles(assertNotNull(limited.singleList)))
      val sectioned = assertIs<ListTemplate>(template(CarSamples.arriving, apiLevel = 7, rows = 3)).sectionedLists
      assertEquals(listOf(2, 1), sectioned.map { it.itemList.items.size }, "over all sections")
    }

    test("a screen loads shows its fallback and recovers") {
      val context = TestCarContext.createCarContext(RuntimeEnvironment.getApplication())
      context.updateHandshakeInfo(HandshakeInfo("host", 7))
      var failing = true
      val screen = object : LiveryCarScreen(context) {
        override suspend fun load(): CarScreenData {
          check(!failing) { "offline" }
          return CarScreenData(listOf(CarSamples.list), CarSamples.contract, CarSamples.data)
        }

        override suspend fun onTap(tap: CarTap) = Unit
      }
      val loading = assertIs<MessageTemplate>(screen.onGetTemplate())
      assertEquals(true, loading.isLoading)
      ScreenController(screen).moveToState(Lifecycle.State.STARTED)
      ShadowLooper.idleMainLooper()
      assertEquals(false, assertIs<MessageTemplate>(screen.onGetTemplate()).isLoading)
      failing = false
      screen.refresh()
      ShadowLooper.idleMainLooper()
      assertEquals("Home", assertIs<ListTemplate>(screen.onGetTemplate()).header?.title.toString())
    }
  }
})

@OptIn(ExperimentalLiveryCar::class)
private fun titles(list: ItemList): List<String> = list.items.map { (it as Row).title.toString() }

@OptIn(ExperimentalLiveryCar::class)
private fun tap(delegate: OnClickDelegate?) {
  assertNotNull(delegate).sendClick(object : androidx.car.app.OnDoneCallback {})
  ShadowLooper.idleMainLooper()
}
