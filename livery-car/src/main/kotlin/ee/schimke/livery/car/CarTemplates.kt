package ee.schimke.livery.car

import androidx.car.app.CarContext
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.CarIcon
import androidx.car.app.model.GridItem
import androidx.car.app.model.GridSection
import androidx.car.app.model.GridTemplate
import androidx.car.app.model.Header
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.RowSection
import androidx.car.app.model.SectionedItemList
import androidx.car.app.model.SectionedItemTemplate
import androidx.car.app.model.Template

/**
 * [CarContent] as the newest template the car's host has. Sections of rows and grids mix from car
 * API level [SECTIONED_API_LEVEL]; an older host gets one grid when that is all there is, else lists,
 * with grid items as rows.
 *
 * @param rowLimit how many rows the host shows, over all sections ([ConstraintManager]); the rest are left out.
 * @param gridLimit the same for grid items.
 * @param icon the icon for an item's image, or null when it isn't on the device.
 * @param placeholder what a grid item without an icon shows, since the car library requires one.
 */
@ExperimentalLiveryCar
class CarTemplates(
  private val apiLevel: Int,
  private val rowLimit: Int,
  private val gridLimit: Int,
  private val placeholder: CarIcon,
  private val icon: (ref: String) -> CarIcon?,
  private val onTap: (CarTap) -> Unit,
) {
  constructor(context: CarContext, placeholder: CarIcon, icon: (String) -> CarIcon?, onTap: (CarTap) -> Unit) : this(
    context.carAppApiLevel,
    context.getCarService(ConstraintManager::class.java).getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST),
    context.getCarService(ConstraintManager::class.java).getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_GRID),
    placeholder,
    icon,
    onTap,
  )

  fun template(content: CarContent, start: Action, end: List<Action> = emptyList()): Template {
    val header = Header.Builder().setTitle(content.title).setStartHeaderAction(start).apply { end.forEach(::addEndHeaderAction) }.build()
    val sections = content.sections.filter { it.items.isNotEmpty() }
    return when {
      apiLevel >= SECTIONED_API_LEVEL -> sectioned(header, sections)
      sections.singleOrNull()?.style == CarSection.Style.Grid -> grid(header, sections.single())
      else -> list(header, sections)
    }
  }

  private fun sectioned(header: Header, sections: List<CarContent.Section>): Template {
    val rows = Budget(rowLimit)
    val cells = Budget(gridLimit)
    val template = SectionedItemTemplate.Builder().setHeader(header)
    for (section in sections) {
      val built = when (section.style) {
        CarSection.Style.List -> {
          val items = rows.take(section.items).ifEmpty { continue }
          RowSection.Builder().setItems(items.map(::row)).apply { section.heading?.let { setTitle(it) } }.build()
        }
        CarSection.Style.Grid -> {
          val items = cells.take(section.items).ifEmpty { continue }
          GridSection.Builder().setItems(items.map(::cell)).apply { section.heading?.let { setTitle(it) } }.build()
        }
      }
      template.addSection(built)
    }
    return template.build()
  }

  private fun grid(header: Header, section: CarContent.Section): Template {
    val items = ItemList.Builder().apply { section.items.take(gridLimit).forEach { addItem(cell(it)) } }.build()
    return GridTemplate.Builder().setHeader(header).setSingleList(items).build()
  }

  private fun list(header: Header, sections: List<CarContent.Section>): Template {
    val rows = Budget(rowLimit)
    val template = ListTemplate.Builder().setHeader(header)
    val lists = sections.mapNotNull { section ->
      val items = rows.take(section.items).ifEmpty { return@mapNotNull null }
      section.heading to ItemList.Builder().apply { items.forEach { addItem(row(it)) } }.build()
    }
    // A sectioned list must have headings; one list needs none.
    if (lists.size <= 1) return template.setSingleList(lists.firstOrNull()?.second ?: ItemList.Builder().build()).build()
    lists.forEach { (heading, items) -> template.addSectionedList(SectionedItemList.create(items, heading ?: " ")) }
    return template.build()
  }

  private fun row(item: CarContent.Item): Row = Row.Builder().setTitle(item.title).apply {
    item.text?.let { addText(it) }
    item.image?.let(icon)?.let { setImage(it) }
    item.tap?.let { tap -> setOnClickListener { onTap(tap) } }
  }.build()

  private fun cell(item: CarContent.Item): GridItem = GridItem.Builder().setTitle(item.title).apply {
    item.text?.let { setText(it) }
    setImage(item.image?.let(icon) ?: placeholder)
    item.tap?.let { tap -> setOnClickListener { onTap(tap) } }
  }.build()

  private class Budget(private var left: Int) {
    fun <T> take(items: List<T>): List<T> = items.take(left).also { left -= it.size }
  }

  companion object {
    /** The car API level that has [SectionedItemTemplate]. */
    const val SECTIONED_API_LEVEL: Int = 8
  }
}
