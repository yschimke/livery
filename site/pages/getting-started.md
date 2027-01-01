title: Getting started
order: 1

# Getting started

From nothing to a signed catalog on a GitHub release, read by an app, in five steps.

## 1. Get the tools

The libraries are published to Maven Central as `ee.schimke.composeai:<module>`. Each release attaches the `livery` and `livery-mcp` CLIs as zips. A release publishes
only the modules that changed, so modules can sit at different versions: import `livery-bom` and
name the modules without one, and the BOM gives each the version it is published at:

```kotlin
dependencies {
  implementation(platform("ee.schimke.composeai:livery-bom:<version>"))
  implementation("ee.schimke.composeai:livery-client")   // fetch, verify, cache, select, bind
  implementation("ee.schimke.composeai:livery-compose")  // LiveryTemplate, LiverySlot
  // launcher and Wear widgets, notifications: livery-launcher-widgets, livery-wear-widgets, livery-notifications
  // a card as a picture in the share sheet: livery-share
  // Firebase Analytics, Remote Config experiments, Firestore frequency caps: livery-firebase
}
```

The Swift package is this repository, at the same release tags. To build the CLI from source:

```bash
git clone https://github.com/yschimke/livery
cd livery
./gradlew :livery-publish:installDist
export PATH="$PWD/livery-publish/build/install/livery/bin:$PATH"
livery
```

Building the Android targets needs `ANDROID_HOME` with `platforms;android-37.1` installed.

## 2. Make a signing key

```bash
livery keygen acme
```

This writes `acme.key` (the private key: a CI secret, never committed) and `acme.pub` (the public
key, which your apps embed). See [Signing](signing.md).

To try Livery before making one, sign with Livery's published development key instead
(`livery build … --dev-key`, trusted as `DevelopmentKey.trusted`) or leave the catalog unsigned
for a debug build on `TrustPolicy.AllowUnsigned`. Anyone can sign with the development key, so
neither belongs in a release build (see [Signing → Development](signing.md#development)).

## 3. Write a catalog

A catalog is a directory. The repository's [`samples/catalog`](https://github.com/yschimke/livery/tree/main/samples/catalog)
is a complete one once built: its Compose-authored designs (`banner-classic`, `poll-card`) are
Kotlin, and `./gradlew :livery-capture-cmp:sampleCatalogs` captures them into
`livery-capture-cmp/build/samples/catalog`, the tree to point `livery build` at (see
[Authoring](authoring.md)). The smallest is:

```
catalog.json                        { "catalog": "acme", "channel": "main" }
contracts/banner.json               the data the template reads (see Concepts)
designs/banner-classic/design.json  { "id": "banner-classic", "contract": "promo/banner@1",
                                      "title": "Classic", "install": "Always" }
designs/banner-classic/in-app.rc    the document, from any authoring tool
designs/banner-classic/in-app.json  { "target": { "surface": "in-app", "rcApiLevel": 7,
                                      "profiles": ["androidx"] },
                                      "reads": ["headline", "cta"], "emits": ["cta"] }
```

`livery build` refuses a catalog with problems instead of publishing it: a template reading a
value its contract doesn't declare, an example that doesn't fit its contract, a duplicate id. Add
`--inspect` to also decode every `.rc` and check it against its sidecar.

## 4. Publish it as a GitHub release

```bash
livery build catalog build/release --github acme/app-templates --tag catalog-1 \
  --key acme.key --key-id acme-1
gh release create catalog-1 build/release/* --repo acme/app-templates --title "Catalog 1"
```

Use a repository for catalog releases only, so its "latest" release is always the catalog. For
other hosts, see [Hosting](hosting.md).

## 5. Read it in the app

**Kotlin (Android, desktop, iOS)**: the libraries from step 1. Livery's Compose Multiplatform
version is a floor for your app's, so check it matches the Compose (or androidx Compose BOM) you
ship. To try unreleased changes, use a checkout through a composite build instead
(`includeBuild("../livery")` and version `0.1.0-SNAPSHOT`).

The repository below reads only the network. To also ship a copy in the app (first launch,
offline), build the catalog into its assets with the `ee.schimke.composeai.livery.catalog` Gradle
plugin and pass `bundled = AndroidBundled.fromAssets(context)`; see [Hosting](hosting.md).

```kotlin
val inApp = PlayerCapabilities(Surfaces.IN_APP, maxRcApiLevel = 7, profiles = setOf("androidx"))
// A template that uses a risky feature (shaders, haptics, sound, …) plays only where you allow it:
// PlayerCapabilities(…, features = setOf("shaders")). None by default.
val repository = TemplateRepository(
  source = GitHubReleaseSource("acme", "app-templates"),
  fetcher = KtorFetcher(),           // OkHttp on Android and the JVM, Darwin on iOS
  crypto = JavaCrypto,               // JVM and Android 17+; older Android needs its own (Platforms)
  trust = TrustPolicy.Signed(listOf(TrustedKey("acme-1", ACME_PUB.decodeBase64()!!))),
  blobs = FileBlobStore(File(context.cacheDir, "livery/blobs")),
  kv = FileKeyValueStore(File(context.filesDir, "livery")),
  clock = { System.currentTimeMillis() },
  targets = listOf(inApp),
)
repository.refresh()                 // from your background scheduler, and at start
```

**No blank first screen.** If the app's first screen has Livery slots, keep the splash screen up
until they are prepared (answers planned, documents, fonts and images in memory), so the screen
appears complete. `startup` never waits longer than its limit (800 ms by default) and keeps
preparing in the background after it:

```kotlin
// Android, androidx.core:core-splashscreen, in onCreate before setContent
val startup = host.resources.startup(lifecycleScope) {
  prepareSlot("home.top", data) { planner.forAppData(query, data) }   // the slot's slotId, key and call
}
installSplashScreen().setKeepOnScreenCondition { !startup.isReady }
```

The slot itself is `LiverySlot(key = data, host = host, slotId = "home.top") { … }`. The block runs on
a background thread (`Dispatchers.Default`, or the `context` you pass) from the moment `startup` is called,
so it overlaps the activity's creation rather than waiting for the main thread to come free after it. On
desktop, iOS and the web, `startup.await()` before showing the first screen.

When the first screen is a list whose cards have not been planned yet (a conference's agenda, with a design
for its keynotes), warm the whole catalog instead: `warmCatalog` prepares and readies what each kind of slot
draws, and every design the catalog has for one of its items (`planner.prepareTagged`), so cards that plan from
memory (`planNow`) draw complete on their first frame:

```kotlin
val startup = host.resources.startup(lifecycleScope) { warmCatalog(planner, listOf(sessionQuery, headerQuery)) }
```

Run it again when `repository.revision` changes: what it prepared holds for one catalog revision.

**Without a splash screen, the first frame waits a little.** Until a screen's first frame, a slot or
template that is not ready waits for its work, which runs off the main thread, for up to
`LiveryHost.firstFrameBudgetMillis` (150 ms by default, shared by the screen): a slightly slower first
frame with the cards in it rather than a blank one that fills in. A `startup` holding the splash screen
covers that frame instead, and nothing waits after it, so a scroll never does. The browser cannot wait.
Set the budget to 0 to draw at once.

**Placeholders for what is not ready.** A card that cannot draw yet once the screen is up (unplanned
content arriving in a feed) draws the host's placeholder, held to the height the template last drew at,
so the list does not move when it arrives:

```kotlin
val host = LiveryHost(repository, actions, events, clock,
  placeholder = { Box(Modifier.fillMaxWidth().height(96.dp).background(Color(0x11000000))) })
```

It is told the slot, contract and design when they are known (`LiveryPlaceholder`). By default nothing
is drawn there; a `LiverySlot`'s own `fallback` replaces it for that slot.

**A feed you do not know up front.** An app with every item in hand can `preload` or `prepareSlot` them all.
One that pages, or fetches as it goes, keeps the cards just ahead of the scroll prepared instead, so each draws
complete when it scrolls in. `LiveryPrepareAhead` follows a lazy list: `count` is how many items you have now
(it grows as pages arrive), `plan` is the call the item's slot makes, and the slot uses the same `slotId` and
key. Return a null key (or a null plan) for an item that has not loaded:

```kotlin
val state = rememberLazyListState()
LiveryPrepareAhead(state, host, slotId = "feed", count = { items.itemCount }, ahead = 8,
  key = { items.peek(it)?.id }) { i -> items.peek(i)?.let { planner.forAppData(query(it), json(it)) } }
LazyColumn(state = state) {
  items(items.itemCount, key = items.itemKey { it.id }) { i ->
    items[i]?.let { LiverySlot(key = it.id, host = host, slotId = "feed") { planner.forAppData(query(it), json(it)) } }
  }
}
```

`items` is androidx Paging's `LazyPagingItems`; `peek` reads what is loaded without asking for more. Eight cards
ahead keeps up with a fast fling on a phone; `LiveryResources(maxPlans = …)` should hold the window and what the
list keeps composed. A card whose data changes while it is on screen is a slot with an `item` (which card it is) and `data` (what it shows now):
`LiverySlot(item = id, data = version, host = host) { … }`. New data for the same item keeps the card on screen until the
new answer is ready and updates it in place, so only what changed animates, and with no placeholder in between; another
item is another card and starts from the placeholder with a fresh player, so nothing a person did in one card (a selection,
some input) carries to the next. A slot with one `key` treats every key as its own card; `identity` overrides that. To prepare
such a slot ahead, `LiveryPrepareAhead`'s `key` is `LiverySlotKey(item, data)`.

New data lands a frame after it arrives by default: planning runs off the main thread. When the template is already in memory (it is
after the first card of it), pass `planNow` and the slot draws the new answer in the frame the data arrives in:
`LiverySlot(item = id, data = version, host = host, planNow = { planner.forAppDataNow(query, data) }) { planner.forAppData(query, data) }`.
`forAppDataNow` plans from memory and returns null when it cannot (no plan of that kind of slot yet, a changed catalog, data the
contract rejects), and the slot then plans the usual way. It answers for an experiment's arm too: a plan an arm shaped is
remembered with its arm until an experiment over the contract starts or ends.

The same memory draws a card scrolling into a list on its first frame: every card of a kind (the same queries) shares one
choice, so the second card on is planned from memory. A slot that asks most specific first passes the same list to both:
`planNow = { planner.forAppDataNow(queries, data) }`. A query no design carries the tags of chooses nothing, so a card asking
first for a design of its own (`session=<id>`) is the same kind as every other card until the catalog has one for it. To have a
slot ready before its screen opens (a detail page's header), `planner.prepareAppData(queries)` chooses its template without
data and returns it, for `LiveryResources.readyToDraw`. With `lessSpecific = true`, a card whose own design was not planned yet
(a keynote's) draws the slot's usual design for those frames rather than your fallback, and changes to its own when it is ready.
To have every item's own design ready too, call `planner.prepareTagged(query)` when the catalog loads: it prepares the plain
query and the query with each tag the catalog's designs for that contract carry, and returns their templates for
`readyToDraw`. A keynote's card then draws in the keynote's design on its first frame, before any keynote was planned.

`PagingActivity` in [`livery-baselineprofile/host`](https://github.com/yschimke/livery/tree/main/livery-baselineprofile/host) is a working example.

**See what waits (development only).** Reading templates, fetching and preparing them is usually too quick to see, so a
frame that waits on it is easy to miss. In a debug build, set `LiveryDevOptions.backgroundDelay = 500.milliseconds` to add
that much to each piece of background work Livery does that isn't already in memory: reading a template's or an asset's
bytes, each fetch, preparing a document, loading a remote or app image. Nothing on the main thread or in composition is
delayed, so a card that should draw from memory still draws on its first frame, and whatever you now see flash (a
placeholder, your fallback, one design replaced by another) is a path that waited.

**Emoji load after the first screen (Android).** Compose's text brings in `androidx.emoji2`, whose
initializer runs at process start, on the main thread, before the first frame. Livery's manifest turns
it off, and Livery loads emoji itself, off the main thread, two frames after the app's first template
draws: there is nothing to call. Text drawn before then uses the platform's own emoji. An app that wants
emoji sooner, or on a screen with no template, calls `LiveryEmoji.load(applicationContext)`.

To keep the platform's initializer instead, declare it in your app's manifest:

```xml
<provider android:name="androidx.startup.InitializationProvider"
  android:authorities="${applicationId}.androidx-startup" android:exported="false" tools:node="merge">
  <meta-data android:name="androidx.emoji2.text.EmojiCompatInitializer"
    android:value="androidx.startup" tools:node="replace" />
</provider>
```

**Swift (iOS, macOS)**:

```swift
// Package.swift
.package(url: "https://github.com/yschimke/livery", from: "0.42.0")
```

```swift
let repository = TemplateRepository(
  source: GitHubReleaseSource(owner: "acme", repo: "app-templates"),
  trust: .signed([TrustedKey(keyId: "acme-1", publicKey: Data(base64Encoded: acmePub)!)]),
  blobs: FileBlobStore(directory: caches.appendingPathComponent("livery")),
  kv: FileKeyValueStore(directory: support.appendingPathComponent("livery")),
  targets: [PlayerCapabilities(surface: Surfaces.inApp, maxRcApiLevel: 7, profiles: ["core"])])
_ = await repository.refresh()
```

Then pick a use case: each page goes from the contract to a deployment checklist.

> Rendering never waits on the network. `refresh()` downloads in the background; slots draw from
> what is on disk, then the bundled catalog, then your native fallback.
