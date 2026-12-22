title: Wear widgets
order: 15

# Wear widgets

**In one line:** subclass `LiveryWearWidget`, return a plan for the widget's container, and Livery
instantiates the template for that container on that watch and turns its taps into your
`PendingIntent`s.

Built on Glance Wear (`androidx.glance.wear` 1.0.0-alpha25) and rc-players' `rc-widget-core` Wear
frames. Module: `livery-wear-widgets`.

## How it fits

A Wear widget host can't receive pushed values or load anything, so each time the host asks for a
render the widget:

1. asks you for a plan for the widget's container (`WearWidgetSlot`: its type, padding and corner
   radius as the host reports them, and the size of the canvas the host draws the document over);
2. writes the values and images into the template (`livery-instantiate`). Renders never wait on
   the network: a template or image that isn't on the watch yet draws your fallback, is fetched in the
   background, and the widget is asked to render again;
3. frames it in the container: the container's padding, corners and fill go into the template's
   `wear.container.*` named values, the watch's density and font scale are folded in, and anything
   the Wear widget player can't read is rewritten (rc-players' `RcWearTemplates.instantiate`);
4. turns each distinct tap into a `PendingIntent` you build, since that is the only action the host
   runs.

### The canvas

A Small or Large container's canvas is the size the host reports, its padding inside it. API 37's
compatibility tile reports the rectangle *inside* its padding and draws the document over the whole
tile: 165.6 × 114.2272 dp with 8 dp a side is drawn over 181.6 × 130.2272 dp. `LiveryWearWidget`
widens it once, in one place, and plans, lays out and captures at that size, your fallback included.
Don't widen `slot.frame` yourself. `LiveryWearWidget.canvasOf(params)` is the same size for code of
your own that has the host's params, and `frameOf(params)` is what the host reported.

## 1. Publish Wear templates

One template per container type, with a baked dark theme:

```json
{ "target": { "surface": "wear-widget", "rcApiLevel": 7, "profiles": ["glance-wear"],
              "container": "wear:small", "theme": "baked:dark" },
  "reads": ["name", "state", "is_on"], "emits": ["toggle"] }
```

Draw the container's padding, corner radius and fill from the `wear.container.horizontal_padding`,
`wear.container.vertical_padding`, `wear.container.corner_radius` and `wear.container.color` named
values (rc-players' `RcWearContainer`), so one capture fits every watch's containers.

Taps must have constant arguments, such as `{"entity":"light.kitchen"}`. A `PendingIntent` is fixed
when the widget is published, so a tap whose arguments are an expression can't be carried; it is
left out (the host ignores it).

## 2. The widget

```kotlin
abstract class TileWidget : LiveryWearWidget() {
  override suspend fun plan(context: Context, slot: WearWidgetSlot): PlanResult =
    app(context).planner.forAppData(slot.query("live/status-tile@1"), app(context).tileData())

  override fun images(context: Context) = app(context).images // an ImageResolver

  override fun tapIntent(context: Context, instanceId: Int, index: Int, tap: WidgetTap): PendingIntent =
    PendingIntent.getBroadcast(
      context, instanceId * 100 + index,
      Intent(context, TileTapReceiver::class.java)
        .putExtra("action", tap.action)
        .putExtra("args", Bundle().apply { tap.args.forEach { (k, v) -> putString(k, v) } }),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

  override fun fallback(context: Context, slot: WearWidgetSlot, reason: String): WearWidgetData =
    WearWidgetDocument(WearWidgetBrush.color(Color.DarkGray.rc)) { RemoteText("Open the app".rs) }
}

class TileSmallWidget : TileWidget()
class TileLargeWidget : TileWidget()

@AssociateWithGlanceWearWidget(TileSmallWidget::class)
class TileSmallWidgetService : GlanceWearWidgetService() { override val widget = TileSmallWidget() }

@AssociateWithGlanceWearWidget(TileLargeWidget::class)
class TileLargeWidgetService : GlanceWearWidgetService() { override val widget = TileLargeWidget() }
```

`TileTapReceiver` runs the action, usually through an `ActionRouter`, then calls
`TileSmallWidget().triggerUpdateAll(context)` (and the same for the large widget) so the widgets
show the new state.

Declare each service in the manifest with `androidx.glance.wear.action.BIND_WIDGET_PROVIDER` and a
`wearwidget-provider` descriptor that names its container type. Glance Wear's picker offers one
container type per service.

### Text in the catalog's own fonts

A watch draws text with the fonts it has. Return `WidgetTextImages` from `textImages` to draw static
text as images once the values are written in:

```kotlin
override suspend fun textImages(context: Context, slot: WearWidgetSlot, plan: RenderPlan) =
  WidgetTextImages(RcComposeTextRasterizer(context, resources.typefaces(plan.template)))
```

By default that is text whose style names a font of the catalog's; pass `select` to choose by the
resolved style (family, size, weight, the text itself). Text that changes as the document plays stays
text, taps, extras and the widget's title stay as they were, and a screen reader still has the words.
A font that isn't on the watch, or images that would take the document past `documentMaxBytes`,
leave the text to the watch.

### A watch with an old renderer

Widgets are drawn by ProtoLayout Renderer, which updates through the Play Store and lists the
operations it can draw. When a template needs one it doesn't list, such as `RemoteModifier.alpha` on
a Wear OS 7 watch that hasn't updated, the widget draws `rendererUpdateNeeded` instead: "Update
ProtoLayout Renderer in the Play Store, then restart your watch". Your `fallback` is covered too, as
Glance Wear would otherwise throw and crash the app. Override it to say it your way, with plain text
and boxes only, or translate `livery_wear_update_title` and `livery_wear_update_text`.

It can't help on Wear OS 6 as shipped (renderer 1.5.0), which never asks a widget what to draw.

## 3. Make sure the template is on the watch

Rendering never waits on the network, so the blob must already be in the watch's repository when
the host asks:

- **An LTE or Wi-Fi watch** runs its own `TemplateRepository` with both containers in `targets`:

  ```kotlin
  val small = PlayerCapabilities(Surfaces.WEAR_WIDGET, 7, setOf("glance-wear"), livePush = false,
    themes = setOf("baked:dark"), container = "wear:small")
  TemplateRepository(..., targets = listOf(small, small.copy(container = "wear:large")))
  ```

- **A watch that relies on its phone** gets the verified blobs from the phone app over the Data
  Layer. *Planned:* a Livery Data Layer source. Until then, write the blobs the phone sends into
  the watch's `BlobStore` and the manifest into a `BundledSource`.

## Deployment checklist

- [ ] A `wear-widget` template for each of `wear:small` and `wear:large`, drawing its container
      from the `wear.container.*` named values.
- [ ] Taps with constant arguments only.
- [ ] One widget subclass and service per container type, each with its `wearwidget-provider`.
- [ ] A fallback for a widget whose template isn't on the watch yet.
- [ ] Blobs on the watch before the widget is placed (watch repository or phone sync).
- [ ] `triggerUpdateAll` after a tap or a data change.

> A scheduled run pins a sample widget on Wear OS 6 and 7 emulators (`scripts/wear-smoke.py`, which also
> takes a watch over adb); no physical watch is in CI. The document pipeline is covered by `livery-instantiate`'s
> tests against a real tile document, and `livery-wear-widgets`' tests capture a widget through Glance
> Wear and check that its text is on the first draw of AndroidX's Compose player. That player is told
> which operations to accept, so those tests don't show what a watch's own renderer accepts.
