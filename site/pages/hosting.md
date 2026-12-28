title: Hosting
order: 20

# Hosting

A catalog channel is plain files, so any host works. The app needs one URL: the manifest's. Blob,
asset and preview URLs are resolved from the manifest.

| Host | Source in the app | Build with |
| --- | --- | --- |
| GitHub release | `GitHubReleaseSource(owner, repo)` (`latest`) or with `tag` | `livery build … --github owner/repo --tag T` |
| Static host, GitHub Pages, S3, CDN | `StaticSource("https://host/catalog/main")` | `livery build …` (static layout) |
| Design server channel | `StaticSource("https://server/v1/catalogs/acme/channels/main")` | its upload API |
| App assets (fallback) | `TemplateRepository.Bundled(manifest, read)` | `livery build …`, copied into assets |

## GitHub releases

```bash
livery build catalog build/release --github acme/app-templates --tag catalog-12 --key acme.key --key-id acme-1
gh release create catalog-12 build/release/* --repo acme/app-templates
```

- Assets are flat (`<sha>.rc`, `<sha>.png`); the manifest points `blobBase` at the release's
  download URL.
- `GitHubReleaseSource(owner, repo)` follows `releases/latest`, so keep catalog releases in their
  own repository.
- No CORS headers: fine for apps, not for browsers.

**From CI**, on every merge to `main`: use Livery's reusable publish workflow, with its review
workflow on pull requests (see [Repository mode](repository-mode.md)):

```yaml
jobs:
  publish:
    uses: yschimke/livery/.github/workflows/catalog-publish.yml@v0.42.0
    with: { source: catalog, livery-version: 0.42.0, key-id: acme-1 }
    secrets: { signing-key: '${{ secrets.LIVERY_SIGNING_KEY }}' }
    permissions: { contents: write }
```

`--inspect` decodes every `.rc` and refuses one that reads or emits anything its sidecar doesn't
declare, or reads a value as a different type than its contract declares. It also refuses one with parts for other
players only (Remote Compose's `Skip`) that this version of Livery can't read, because nothing has checked them. Use it whenever
documents come from more than one tool, or from an agent.

A template animates only what its author asked to animate. AndroidX eases every component to new bounds, and
fades it across a visibility change, over 300 ms unless the document says otherwise, so a card whose data changes
eases every change and its player pays for the animation pass. `livery build` gives every component that names no
animation a disabled one (rc-player-edit's `withoutDefaultAnimations`). The published `.rc` is the result, so every
player, AndroidX's included, plays it the same, and a component the author did animate keeps its animation. To keep
AndroidX's defaults, set `"defaultAnimations": true` in a design's sidecar (that template) or in `catalog.json` (the
whole catalog), or build with `--default-animations` (everything, as the tree has it; the Gradle plugin's
`livery { defaultAnimations.set(true) }`). A template with a `Skip` is published as it is in the tree, default
animations included.

`--a2ui <catalogId>` also writes `a2ui-catalog.json`: the catalog's contracts as
[A2UI](use-cases/a2ui.md) components (one per contract major, at its newest minor), the same schema
the clients advertise, for prompting an agent that answers in A2UI.

## Checking a change

`livery check` compares a catalog source tree with an earlier version of itself: a git revision of
its repository, or another tree. Run it on every pull request:

```sh
livery check catalog --against origin/main --inspect
```

It exits 1 when a contract changes in a way apps already installed would break (see
[Concepts](concepts.md#versions-within-a-major)), or when the tree doesn't build. It also lists,
for review, every template added, removed or changed: what it now reads and emits, the contract
minor it requires (apps on an older minor stop getting it), its size, and which values only the
template's own default covers when data leaves them out. It fails while example data the base had
is neither current nor kept (`livery keep-examples`; see
[Repository mode](repository-mode.md#older-preview-data)). A template that starts using a risky
feature (a shader, haptics, sound, particles) is noted for review, since it plays only for apps
that allow it; `--deny-new-features` fails the check instead, for a catalog that admits none.
`--markdown` prints it for a pull
request comment: a verdict first, then only what needs a decision, summed up per design; `--json` prints the same report for other tools; agents get
it from the MCP server's `check_compatibility`. `livery review` prints the markdown with pictures:
each changed design drawn with its contract's examples, before and after (see
[Repository mode](repository-mode.md#pictures-in-the-review)).

The serial defaults to the build time in milliseconds, which only grows. If you pass `--serial`
yourself, never let it go down for a channel: apps refuse a lower one as a rollback.

A build is reproducible. The blobs are the captured `.rc` bytes, which are the same on every run
and machine, and only the manifest's `serial`, `generatedAtEpochMs` and `expiresAtEpochMs` read the
clock. Set [`SOURCE_DATE_EPOCH`](https://reproducible-builds.org/specs/source-date-epoch/) (seconds)
and the clock reads that instead, so two builds of one tree at one `SOURCE_DATE_EPOCH` write the
same catalog byte for byte.

Pin it to the time you publish, not to an older time such as the commit's. The serial defaults to
it, and apps refuse a serial lower than the last one they accepted as a rollback; the expiry counts
from it too, so an old time publishes a catalog that is already close to stale. Moving a channel
from the default wall-clock serial to the publish time keeps the serial growing, since each
publish happens later than the last:

```bash
export SOURCE_DATE_EPOCH=$(date +%s)   # once per publish
livery build catalog public/catalog/main --key acme.key --key-id acme-1
```

The manifest records the time it was built with (`generatedAtEpochMs`), so anyone can check a
published catalog by rebuilding the same tree with it and comparing bytes:

```bash
SOURCE_DATE_EPOCH=$(( $(jq .generatedAtEpochMs published/manifest.json) / 1000 )) \
  livery build catalog rebuilt --serial "$(jq .serial published/manifest.json)"
diff -r published rebuilt   # identical, apart from a manifest.sig.json you did not re-sign
```

## Static hosts and CDNs

```bash
livery build catalog public/catalog/main --key acme.key --key-id acme-1
```

Upload `public/catalog/main/` as is. Serve `manifest.json` and `manifest.sig.json` with
revalidation (`Cache-Control: no-cache` and an `ETag`); everything else is immutable
(`max-age=31536000, immutable`). Browsers need `Access-Control-Allow-Origin` on all of it.

## Channels

A channel is a whole catalog under its own URL: `…/main`, `…/staging`, `…/pr-123`. Point
development builds or a hidden settings switch at a non-`main` channel to try a change before it
ships. Apps cache each source separately, so switching back is clean. Set `"channel"` in
`catalog.json`, or keep one source tree and publish it to several URLs.

## Bundled fallback

Ship an initial catalog inside the app, so a first launch with no network still draws. On
Android, the Gradle plugin builds the catalog's source tree into the APK's assets on every build.
It applies the same checks as `livery build --inspect`, and it is reproducible:

```kotlin
plugins { id("ee.schimke.composeai.livery.catalog") version "<version>" }

livery {
  source.set(layout.projectDirectory.dir("livery"))   // catalog.json, contracts/, designs/
  assetsPath.set("livery")                            // the default
}
```

When the designs are Kotlin, `livery { capture { mainClass.set(…) } }` captures them at build time
and the catalog built into the assets is that capture, so no `.rc` is committed (see
[Authoring](authoring.md)). Compose UI Builder documents committed in the tree are captured the
same way with `capture { uiBuilder() }`.

One module can hold several catalogs, each built and bundled on its own (one per brand or
region). Name them, and keep a tree per catalog under `source`:

```kotlin
livery {
  source.set(layout.projectDirectory.dir("catalogs"))   // catalogs/north/, catalogs/south/
  catalogs { register("north"); register("south") }
}
```

Each has its own `buildLiveryCatalog<Name>`, into the assets at `<assetsPath>/<name>`
(`AndroidBundled.fromAssets(context, "livery/north")`), and `renderLiveryPreviews<Name>`, into
`build/livery/previews/<name>`; `buildLiveryCatalog` and `renderLiveryPreviews` run them all. A
capture entry point then writes one tree per catalog, `<out>/<name>/`. A catalog's `source` and
`assetsPath` can be set on its own (`register("north") { source.set(…) }`).

```kotlin
val repository = TemplateRepository(
  source, KtorFetcher(), JavaCrypto, trust, blobs, kv, clock, targets,
  bundled = AndroidBundled.fromAssets(context),       // null if the app ships none
)
```

The bundled catalog is trusted as the APK is: it isn't signature-checked and never expires.
Anything the repository downloads replaces it. A remote source is optional: an app can start with
only the baked catalog and add hosting later. Elsewhere, write a `livery build` output into the
app's resources and pass a `TemplateRepository.Bundled(manifest, read)`.

## Memory pressure

`TemplateRepository` keeps the parsed manifest and a bounded set of memoized document bytes
(`memoizedDocuments`, 16 by default) in memory so repeat reads and plans do not hit disk. When the
host OS signals memory pressure — such as Android's `ComponentCallbacks2.onTrimMemory`
(`TRIM_MEMORY_UI_HIDDEN` or `TRIM_MEMORY_BACKGROUND`) — call the suspending `releaseMemory()` from
an application coroutine scope:

```kotlin
override fun onTrimMemory(level: Int) {
  super.onTrimMemory(level)
  if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
    appScope.launch { repository.releaseMemory() }
  }
}
```

`releaseMemory()` clears only those rebuildable in-memory caches (the parsed manifest and memoized
document bytes). Persisted storage (`kv` and `blobs`), any in-flight refresh, and
`repository.revision` are left untouched; subsequent reads reload from disk on demand without
causing slots to replan.
