title: Live content
order: 13

# Live content

**In one line:** the app pushes its own live values (a thermostat, a score, a timer) into a
template, and people can install skins that draw the same data differently.

This is the Home Assistant case: cards are templates, entity states are the data, and skins are
designs people install.

## How it fits

- The **contract** names the app's own values (`name`, `state`, `is_on`, `level`).
- The **app** computes them and calls `SlotPlanner.forAppData` whenever they change; the player
  pushes the new values without restarting the document, so only updates animate.
- **Skins** are `OnRequest` designs: listed with previews, downloaded only when installed.

## 1. Draw with live data

```kotlin
val state by viewModel.kitchen.collectAsState()
var chosenSkin by rememberSaveable { mutableStateOf<String?>(null) }
// The key is everything the plan reads: new data or a newly chosen skin replans the slot.
LiverySlot(key = state to chosenSkin, host = host, fallback = { NativeTile(state) }) {
  planner.forAppData(
    TemplateQuery("live/status-tile@1", inApp, designId = chosenSkin),
    buildJsonObject { put("name", state.name); put("state", state.label); put("is_on", state.on) },
  )
}
```

## 2. Let people pick a skin

```kotlin
val designs = rememberDesigns(repository, "live/status-tile@1") // refreshes after installs
DesignPicker(designs, onChoose = { d ->
  scope.launch { if (d.installed || repository.install(d.design.id)) chosenSkin = d.design.id }
}, preview = { d -> AsyncImage(d.previews.firstOrNull()?.url, null) })
```

`repository.preview(designId, query)` plays a design once without installing it, so the picker can
show it live with the person's own data.

## 3. A design for one item

A design can be tagged for one item or group (a keynote, a track) and drawn only there. Pass the
queries most specific first: the first that has a template decides, in one pass over the catalog,
and the plain query draws everything else.

```kotlin
planner.forAppData(
  listOf(
    query.copy(tags = mapOf("session" to session.id)),
    query.copy(tags = mapOf("track" to session.track)),
    query,
  ),
  data,
)
```

`planner.forAppDataNow(queries, data, lessSpecific = true)` plans from memory: an item with no design of its own draws in the
frame it appears, as every other does, and one with its own draws the usual design until its own has been planned.
Call `planner.prepareTagged(query)` when the catalog loads and items with designs of their own draw them from their first
frame too: it chooses, for the plain query and for it with each tag the catalog carries, what `forAppData` would.

Give each tagged design a variant of its own (`variant = "track"`), so the plain query's `default`
design still wins for every other item. See [PROTOCOL.md §5.4](https://github.com/yschimke/livery/blob/main/docs/PROTOCOL.md#54-most-specific-first).

## 4. Bundle a fallback catalog

Build the same catalog into the app's assets with the `ee.schimke.composeai.livery.catalog` Gradle plugin,
and pass `AndroidBundled.fromAssets(context)` as the repository's `bundled`. A first launch with no
network then still draws the built-in design. See [Hosting](../hosting.md#bundled-fallback).

## Deployment checklist

- [ ] The built-in design `Always`; skins `OnRequest`, with previews.
- [ ] A bundled catalog in the app's assets.
- [ ] A native fallback for each contract.
- [ ] The chosen design id persisted per slot.
