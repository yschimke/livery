title: Cars
order: 16

# Cars

> **Experimental, and not published.** `livery-car` is something to try ideas with and will change as
> we learn what cars allow. Use it from a checkout. It has run in unit tests and on a simulated car
> only, never on Android Auto, its Desktop Head Unit or a car.

**In one line:** a small JSON layout says which rows and grid items a contract's data becomes, the
car draws them itself, and a new layout needs no app release.

A car app can't draw what it likes: outside maps, Google's
[Car App Library](https://developer.android.com/training/cars/apps) takes titles, texts, icons and
taps, and the car's host lays them out to its own rules. So there is no Remote Compose document here.
What Livery keeps is the rest: the contract your data is checked against, the declared actions, and
a presentation you can change after the app has shipped.

<figure style="margin:0"><img src="../assets/cars/two-layouts.png" alt="Three car screens with the same five controls: in sections, the same after a tap opened the garage door, and in one plain list" width="100%"><figcaption>The sample on the simulated car: one layout, the same after tapping "Garage door", and the other layout. This simulator draws grid items as rows and leaves icons out.</figcaption></figure>

## A layout

`samples/car/layouts/controls-arriving.json`, for the contract `home/controls@1`, puts the garage
and gate first, in a grid. This is its grid:

```json
{
  "id": "controls-arriving",
  "contract": "home/controls@1",
  "title": "value.title",
  "sections": [
    {
      "style": "grid",
      "heading": "'Arriving'",
      "each": "value.controls",
      "when": "item.?arriving.orValue(false)",
      "item": {
        "title": "item.name",
        "text": "item.state",
        "image": "item.kind",
        "tap": { "action": "toggle", "args": { "id": "item.id" } }
      }
    }
  ]
}
```

| Field | What it is |
| --- | --- |
| `title`, `heading` | the screen's and a section's title |
| `style` | `list` (rows, the default) or `grid` |
| `each`, `when` | a list to repeat the item over, and which entries to keep |
| `item` | `title`, and optionally `text`, `image` (a name your app turns into an icon) and `tap` (a contract action with its arguments) |

Every value but `id`, `contract`, `style` and `action` is an expression in the
[CEL subset projections use](../projections.md), over `value` (the data), `context` (what the app
adds) and, for an item, `item` and `index`. Text is quoted inside the string: `"'Arriving'"`.

## A screen

```kotlin
@OptIn(ExperimentalLiveryCar::class)
class ControlsScreen(carContext: CarContext) : LiveryCarScreen(carContext) {
  // Best first: anything you fetched, then the layout the app ships.
  override suspend fun load() = CarScreenData(listOfNotNull(fetched, bundled), contract, data)

  // Already checked against the contract. The screen loads again when this returns.
  override suspend fun onTap(tap: CarTap) = home.toggle(tap.args.getValue("id"))

  override fun icon(ref: String): CarIcon? = icons[ref]
}
```

- **A bad layout is passed over whole.** One for another contract, that doesn't compile, fails on
  this data or uses an action the contract doesn't declare gives way to the next in the list. If
  none fits, the screen shows `fallback`.
- **The host's limits win.** Items past the number the car allows are left out, so put what matters
  first.
- **Change texts, not titles.** A car limits how many steps a task takes, and an older host counts
  a list whose title, headings or item titles changed as a new step. So put what changes, such as
  "On" or a count, in an item's `text`.
- **Older hosts get less.** Lists and grids mix from car API level 8. Below it, a layout that is one
  grid stays a grid, and anything else becomes lists.
- **Fetching is yours for now.** `CarLayout.parse` throws on JSON that isn't a layout, unknown fields
  included, so leave that one out of the list. Layouts aren't in Livery catalogs or signed. *Planned*, if the
  experiment holds up.

## Try it

`samples/car` has the contract, two layouts and a small car app whose **Layout** button moves to the
next file in `layouts/`. Add a file there and it joins in, with no code. See its
[README](https://github.com/yschimke/livery/tree/main/samples/car).

## Not known yet

- How it looks and behaves on a real host, icons included.
- Whether an app whose layout changes after review meets Google's
  [car app quality rules](https://developer.android.com/docs/quality-guidelines/car-app-quality).
- Whether the [launcher widgets](launcher-widgets.md) you already have will show in cars. Nothing
  here depends on it.
