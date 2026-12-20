title: Concepts
order: 2

# Concepts

## Contracts

A contract is the interface between a template and the app that plays it. Templates bind
`id@major`; a later minor may only add optional inputs and actions, so every template of a major
keeps working (see [Versions within a major](#versions-within-a-major)).

```json
{
  "id": "promo/banner", "major": 1, "dataSource": "Decision",
  "inputs": {
    "headline": { "type": "string", "required": true, "maxLength": 40 },
    "hero":     { "type": "image" },
    "accent":   { "type": "color", "default": "#FF6750A4" }
  },
  "lists": { "tags": { "item": { "label": { "type": "string" } }, "max": 3 } },
  "actions": { "cta": { "kind": "navigate", "args": { "route": { "type": "string" } } } },
  "examples": { "default": { "headline": "Try Premium free" } }
}
```

- Types are `string`, `int`, `long`, `float`, `bool`, `color` (`#RRGGBB`, `#AARRGGBB`) and `image`.
- Lists flatten to `tags.count`, `tags.0.label`, … because Remote Compose named values are flat.
- Data that doesn't fit is **refused, not dropped**: an unknown key, a wrong type, an over-long
  string. The same check runs in the app, the publisher, decision servers and agent tools.

### Declaring a contract in Kotlin

An app that owns its contracts can declare them once in Kotlin with `ContractDef`
(`livery-protocol`, from the release after 0.4.0) and generate the JSON from it. Each input and
action is a typed handle, so the app that fills a contract and the Compose code that draws it
share one declaration, and a rename breaks both at compile time:

```kotlin
object SessionContract : ContractDef("conf/session", major = 1, title = "Session card") {
  val title = string("title", required = true, maxLength = 120)
  val speakers = string("speakers", maxLength = 80, description = "names, comma separated")
  val live = bool("live", default = false)
  val tags = list("tags", max = 3) { string("label", maxLength = 20) }   // tags.count, tags.0.label, …
  val tagLabel = tags.field("label")
  val theme = themeRoles()                         // theme.primary, theme.onSurface, …
  val open = action("open", "app:open-session")
  val tickets = action("tickets", ActionKinds.OPEN_URL, arg = "url")

  override val examples get() = mapOf(
    "default" to mapOf(
      title to "Building adaptive apps", speakers to "Jane Doe", live to true,
      tags to listOf(mapOf(tagLabel to "Android"), mapOf(tagLabel to "Compose")),
    ),
  )
}

val json = Json.encodeToString(Contract.serializer(), SessionContract.toContract())  // contracts/session.json
val data = SessionContract.data(mapOf(SessionContract.title to session.title))      // for ContractBinder
```

- The builders mirror the types and every `InputSpec` field: `string`, `int`, `long`, `float`,
  `bool`, `color` (ARGB default, optional `role`), `image`, and `input(name, spec)` for anything
  else; `action(name, kind, args)`, `action(name, kind, arg = "url")` for one required string
  argument, and `setAction(name, input)` for a `set`.
- `list(name, max) { … }` declares a list (PROTOCOL.md §4.1) and its items' fields; `field(name)`
  is a field's handle, and `countName` and `valueName(index, field)` the names a template reads. A
  list's value in an example or `data(…)` is its items, each a map keyed by the list's fields.
- `fit(value)` on a string input trims an app's own over-long text to its `maxLength`, ending in
  `…`, before binding would refuse it.
- `toContract()` is the protocol's own `Contract`, in declaration order. A name declared twice, a
  `since` above the contract's minor, a required input with a `since`, or an example keyed by
  another contract's handle fails at once.
- `themeRoles()` declares the theme roles as `role`-tagged colour inputs; it takes any list of
  `theme.<role>` names, such as `ThemeRoles.MATERIAL3` for every Material 3 colour role.

### Versions within a major

Apps already installed keep the contract minor they were built with, so a new minor may only add
what an old app can ignore, and each addition says when it arrived with `since`:

```json
{ "id": "promo/banner", "major": 1, "minor": 2,
  "inputs":  { "subtitle": { "type": "string", "since": 2 } },
  "actions": { "share": { "kind": "app:share", "since": 2 } } }
```

| Change | Within the major (new minor) | Needs a new major |
| --- | --- | --- |
| Add an optional input, list, list field or action, with `since` | ✓ | |
| Loosen a limit (`maxLength`, `min`/`max`, a list's `max`) | ✓ | |
| Change a description, an example or a default | ✓ | |
| Add a required input, or make one required | | ✓ |
| Remove an input or action; change a type, an action's `kind` or `args` | | ✓ |
| Tighten a limit | | ✓ |

The publisher refuses a catalog that breaks these rules. It also gives every template a
`requiresMinor`: the newest `since` among what it reads and emits, leaving out optional inputs with
a `default`, which an older app binds as that default. So adding a flag whose default keeps the old
look lets every design read it without dropping older apps. An app says which minor it
implements, and is never offered a template that needs a newer one; an older version of the same
design plays instead:

```kotlin
TemplateQuery("promo/banner@1", caps, minor = 1)   // or slot.query("promo/banner@1", minor = 1)
```

Leave `minor` out to accept any. Before a change ships, `livery check` compares the catalog with
the version already published (see [Hosting](hosting.md#checking-a-change)).

Apps on a Livery client from before minors (protocol level 2) don't filter this way: they may get
a template whose new input they don't fill (it draws its own default) or whose new action they
can't route (the button does nothing). Decide per catalog, or per contract, in `catalog.json`:

```json
"minorPolicy": { "default": "lenient", "contracts": { "promo/banner@1": "strict" } }
```

**Lenient** (the default) lets those clients keep updating. **Strict** raises the manifest's
`minClient` to 3 as soon as a template of that contract needs a newer minor, so those clients
refuse the update and keep the templates they had.

## Designs, templates and targets

A **design** is a look for one contract (`banner-classic`, `banner-bold`). It has one or more
**templates**, each a values-free `.rc` for one **target**:

| Target field | Meaning |
| --- | --- |
| `surface` | `in-app`, `launcher-widget`, `wear-widget`, `wear-app`, `web`, `desktop`, `tv`, `snapshot` |
| `rcApiLevel`, `profiles` | the document's Remote Compose level and operation profiles |
| `size` | the dp range it lays out for (it carries its own size tiers) |
| `theme` | `host` (colours pushed as `theme.*`) or `baked:light` / `baked:dark` |
| `container` | a fixed host container, e.g. `wear:small` |

The client picks, from what's on disk, the chosen design's richest template the player can draw
with the tightest size fit; else the preferred variant's, else `default`'s.

A design can also say **who it is made for** with an `audience`: facts of what the slot draws, each
a pattern (`*` matches anything), and a `priority` for audiences you consider narrower. The app
passes the facts with its query (`TemplateQuery(facts = mapOf("device.model" to "X1 Carbon"))`),
in its own names; Livery knows none of them. Without a chosen design, a design whose audience
matches wins over the designs for everyone, the highest priority first, then the audience that
names more facts; a design for an audience that doesn't match is never picked by itself. Give a
design several audiences when it fits several (three integrations of the same kind of device):

```json
{ "id": "printer-x1", "contract": "home/device-tile@1", "title": "X1 printer", "install": "Always",
  "audience": [
    { "match": { "device.model": "X1*" }, "priority": 3 },
    { "match": { "device.integration": "acme", "device.manufacturer": "Acme" }, "priority": 2 }
  ] }
```

`repository.designs(contract, facts)` lists, for a picker, only the designs for everyone and those
whose audience matches, each with its rank. A catalog with an audience needs protocol level 9,
which `livery build` sets.

A **theme pack** (`themes/<id>.json`) is named values — `theme.*` colours, `theme.shape.*` rounded
corner radii (dp), and `theme.font.display` / `theme.font.body` font family names (pointing to
catalog `fonts/` assets or system families) — that a slot pushes beside its data:
`repository.theme("dusk")` gives them as bindings to pass as `extra`. Changing a pack recolours
every template that reads those names, with no new document. To use the app's own Material 3
colours (dynamic colour included), `livery-compose-material3` gives
`MaterialTheme.colorScheme.toLiveryTheme()` as the same bindings, with `theme.surface` from the
scheme's `surfaceContainerHigh` (the surface a card sits on) unless you pass another. The other way,
`colorScheme.withLiveryTheme(pack)`, `shapes.withLiveryTheme(pack)`, and
`typography.withLiveryTheme(pack, fonts)` lay a theme pack's roles over Material 3 — or wrap the
app in `LiveryMaterialTheme(repository, resources, darkTheme, experiments, facts)` (or
`rememberLiveryThemeState` when the app needs the pack's `seedColor` before entering its own
`MaterialTheme`) to resolve the active light/dark pack (including seasonal themes from
`seasons/*.json` and audience-targeted packs), load any catalog fonts, and apply colours, shapes,
and typography together. Pass `applyColors = false` when user-selected dynamic wallpaper colours
should win while still applying shapes and typography. Roles the pack doesn't set keep the
scheme's defaults, so a pack of a few roles works over a scheme seeded from its primary.
`theme.surface` is a card's colour, so it becomes `surfaceContainerHigh`; pass `surfaceIsCard = false`
for a pack whose surface is the screen's. Theme packs and placement rules come from
`repository.current()`: the downloaded catalog, or the bundled one before the first download.

## Install policies

| Policy | Downloaded | Used for |
| --- | --- | --- |
| `Always` | every refresh | the built-in look, hot placements, feed templates |
| `OnRequest` | when installed | skins and themes people pick |
| `OnDemand` | when first needed | ad creatives, rare feed templates |

A design nobody installed is never drawn by surprise. A **preview** downloads one template without
installing it, so a picker can show it live.

A design with `"automatic": false` is downloaded as its policy says but never picked by itself: it
draws only when named, or when an experiment arm or a season picks it, and pickers don't offer it
(see [Repository mode](repository-mode.md#seasonal-variants)).

## Data reaches a template three ways

1. **Live push**: in-app players get values before the first frame, then each change.
2. **Instantiate**: launcher and Wear widgets can't receive pushes, so the values are written into
   the document (`livery-instantiate`).
3. **Server instantiate**: the same, on a server, for email or notification snapshots.

## Catalogs, channels and trust

A catalog channel (`main`, `staging`, `pr-123`) is one signed `manifest.json` plus immutable,
content-addressed files. Apps verify the Ed25519 signature with keys they embed, refuse a lower
`serial` than one they accepted, and stop using a catalog a grace period after it expires. See
[Signing](signing.md) and the [protocol](protocol.md).
