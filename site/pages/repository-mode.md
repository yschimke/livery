title: Repository mode
order: 19

# Repository mode

**In one line:** run Livery from a GitHub repository alone. Every change to what your apps show
(a template, a design, a placement rule, an A/B test, a seasonal variant) is a pull request; CI
validates it and posts a review report; merging publishes it, signed. No server, no console.

## How it works

```
catalog/                 the source tree (see Getting started)
  catalog.json
  contracts/  designs/  placements/  asks/  experiments/  seasons/  themes/
.github/workflows/
  catalog-review.yml     on pull requests: build, inspect, compare with the base, draw, comment
  catalog-publish.yml    on main: build, sign, release
```

1. Someone (a person, or an agent with `livery-mcp`) edits the tree in a branch and opens a pull
   request.
2. **Review**: Livery's review workflow builds the tree, decodes every template, compares it with
   the pull request's base, and posts one comment (updated on every push) written to be read in
   ten seconds. Its first line is the verdict and what to do (`Compatible with 58a5852: nothing
   breaks for existing apps`, or `Not compatible with 58a5852: 2 problems to fix`). Then come only
   the things that need a decision: problems to fix, and anything this change newly does that is
   worth a look. A note that applies to many templates is said once, with the designs it applies to,
   and something the base already had (an optional value with no default, say) is not repeated when
   a template is only regenerated. Contract changes, designs, themes, experiments and seasons, and placement
   rules that changed follow, with a table of the designs whose templates changed (size, and the
   data they read or send only when that changed). Every changed template is in a collapsed
   section. With `previews: true` the comment also shows each changed design drawn with its
   contract's examples, before and after. It fails when the change would break installed apps.

   ```text
   ### Compatible with `58a5852`: nothing breaks for existing apps

   5 designs, 181 templates: 145 changed, 36 unchanged

   **Worth a look**
   - `subtitle` is optional and its contract gives it no default: when an app leaves it out, the
     template draws its own built-in fallback. In 1 template: `tile-default`

   | Design | Templates | Size |
   |---|---|---|
   | `tile-default` | 1 changed | 7.8 KB (was 7.5 KB, +5%) |
   ```
3. Reviewers read the comment and the diff, and approve. Make the review job a required check, and
   put the tree under `CODEOWNERS` so the right people approve.
4. **Publish**: merging runs the publish workflow: it builds the tree again, signs the manifest
   with the key in a repository secret, and releases it. Apps pick it up on their next refresh.

Rolling back is a revert: the revert publishes like any change, with a higher serial, so apps take
it.

## Set up

Generate a signing key once, keep the private half as a secret and embed the public half in your
apps (see [Signing](signing.md)):

```bash
livery keygen acme
gh secret set LIVERY_SIGNING_KEY < acme.key
```

Then call Livery's reusable workflows, pinned to a release (use the
[latest](https://github.com/yschimke/livery/releases/latest); older ones lack some inputs below):

```yaml
# .github/workflows/catalog.yml
name: Catalog
on:
  pull_request: { paths: ['catalog/**'] }
  push: { branches: [main], paths: ['catalog/**'] }
jobs:
  review:
    if: github.event_name == 'pull_request'
    uses: yschimke/livery/.github/workflows/catalog-review.yml@v0.42.0
    with: { source: catalog, livery-version: 0.42.0 }
    permissions: { contents: read, pull-requests: write }
  publish:
    if: github.event_name == 'push'
    uses: yschimke/livery/.github/workflows/catalog-publish.yml@v0.42.0
    with: { source: catalog, livery-version: 0.42.0, key-id: acme-1, tag: catalog }
    secrets: { signing-key: '${{ secrets.LIVERY_SIGNING_KEY }}' }
    permissions: { contents: write }
```

| Input | Workflow | |
|---|---|---|
| `source` | both | the source tree, relative to the repository root |
| `source-artifact` | both | a source tree an earlier job uploaded, downloaded to `source`, for a catalog whose templates a build generates (captured from Kotlin): the review then compares it with `base-artifact`, or with an empty tree without one, since its base was never committed |
| `base-artifact` | review | with `source-artifact`, the same catalog built from the pull request's base, which an earlier job uploaded: the review compares with it, so a generated catalog gets before and after too (below) |
| `preview-branch` | review | where the preview images go, `<preview-branch>/pr-<n>` (and `-<name>`); default `livery-previews`. Change it when the repository already has a branch of that name: git won't put a branch under another branch's path |
| `name` | review | tells one review from the repository's others, one per catalog: it keys the comment (with a heading), the preview branch (`livery-previews/pr-<n>-<name>`) and the artifact (`livery-previews-<name>`); empty for a repository with one catalog |
| `livery-version` | both | the Livery CLI release to run |
| `inspect` | both | decode every template (`--inspect`); default `true` |
| `comment` | review | post the report on the pull request; default `true` |
| `comment-unchanged` | review | comment even when the pull request changes nothing the report covers (no contract, template, design, theme, experiment, season or placement rule, and no problem); default `false`, so such a pull request gets no comment, though one an earlier push left is still updated |
| `previews` | review | draw each changed design before and after with its contract's examples; default `false`. Needs `contents: write` (below) |
| `preview-size` | review | draw the templates covering this size, `<w>x<h>` in dp; default each design's largest |
| `checks` | review | optional checks on what each changed design draws, comma separated (`text-fit`, `curved-edge`, `missing-glyphs`, or `all`); default none. Needs `previews`. Report only, unless `fail-on` is set (see [Checks](#checks)) |
| `locales` | review | draw and check each example's translations too (see [Translations](#translations)); default `false`. Needs `previews` |
| `fail-on` | review | what the checks find that fails the review: `new-errors`, for an error the base doesn't have; default nothing. Needs `checks` (see [Checks](#checks)) |
| `animate` | review | add a looping GIF for a changed design that moves: `off` (default), `auto` or `always`. Needs `previews` |
| `channel` | review | when the pull request changes the catalog, build it, unsigned, and publish it on the preview branch so an app can draw it before it merges; default `false`. Needs `contents: write` (below) |
| `key-id` | publish | the key id apps trust |
| `tag` | publish | a rolling release tag (below); empty for a new `catalog-<run>` release marked latest |

**Where it publishes.** With `tag`, every publish updates that one release: templates and images
are content-addressed, so only missing ones go up, beside the old ones, and the signature and
manifest last. Publishes run one at a time per release, and one never replaces a newer catalog
(a higher serial).
Apps read it with `GitHubReleaseSource(owner, repo, tag = "catalog")`, and the repository's
"latest" release stays the app's own, so the catalog can live in the app's repository. Without
`tag`, each publish is a new release marked latest, for a repository that holds only the catalog
(`GitHubReleaseSource(owner, repo)`). See [Hosting](hosting.md) for other hosts.

## A/B tests are pull requests

An experiment is a file; starting, growing and ending it are edits the review report explains:

```json
// catalog/experiments/tile_look.json
{ "id": "tile_look", "allocationBasisPoints": 1000,
  "startEpochMs": 1796083200000, "endEpochMs": 1798761600000,
  "arms": [ { "id": "control" }, { "id": "retro", "designs": { "live/status-tile@1": "tile-retro" } } ] }
```

- Raising `allocationBasisPoints` only adds users; the report says so.
- Lowering it, or changing arms or weights, is flagged for review: users already enrolled can move
  between arms, so analyse the result as a new test (or start one under a new id).
- Ending a test is setting `endEpochMs`, or deleting the file; the report lists who goes back to
  the usual designs.

How experiments assign and report is on [Analytics and experiments](analytics-and-experiments.md).

## Explain a selection

Run the client slot planner over a local catalog. The JSON result includes the winning design
and document hash, the usual selection without experiments, fallback reasons, assigned arms,
the host theme and a reason for each candidate. Use a synthetic bucketing ID.

```sh
livery explain catalog --contract feed/article@1 --platform android --locale en-GB \
  --width 360 --height 180 --now 2026-12-25 --user sample --mode dark --fact tier=gold
```

The defaults are an in-app AndroidX player at RC level 7, Android, English, app version 1,
user `preview`, light mode and the current time. A date means midnight UTC. Pass `--caps` with
a JSON `PlayerCapabilities` object to model another player. Platform sets experiment targeting
independently of player capabilities. Use `--app-version`, `--segments a,b`, repeated `--fact key=value`,
`--variant` or `--design` to reproduce a slot. This models a fresh bundled catalog with local
bucketing. It omits remote decisions, installed skins, opt-outs and network failures.

For a rollout test, run `livery explain catalog --scenarios scenarios.json`. Supply an array of
scenarios using the client's `TemplateQuery` and `DecisionContext`. Each scenario also works as the
arguments to the MCP tool `explain_selection`. Include one scenario on each side of a schedule
boundary, or vary device capabilities and audience facts. Results follow input order. The CLI
exits 1 if any slot has no playable template.

```json
[
  {
    "query": {
      "contract": "feed/article@1", "widthDp": 360,
      "caps": {"surface": "in-app", "maxRcApiLevel": 7, "profiles": ["androidx"]}
    },
    "context": {
      "platform": "android", "locale": "en-GB", "appVersion": 1,
      "bucketingId": "sample", "nowEpochMs": 1798156800000
    },
    "mode": "dark"
  }
]
```

## Review themes and download size

`livery check` and `livery review` compare theme roles, fonts, assets, modes and targeting.
Review previews include colour swatches for each changed pack. Colours are ARGB. Contrast
below 4.5:1 for normal text, unresolved font families and groups with a single mode produce
advisory warnings. Contrast
covers opaque colour pairs such as `theme.primary` and `theme.onPrimary` declared in the same
pack. Check inherited colours and transparency in the host app. Theme asset hashes must
identify font files in the catalog.

```sh
livery check catalog --against main --max-initial-bytes 500000 --max-update-bytes 100000
```

Initial size counts unique documents and assets for all live `Always` designs across all
targets, plus theme assets. Update size counts hashes absent from the base's initial set.
Optional bytes cover other live designs after deduplication. These are uncompressed sizes
excluding previews, signatures and manifest metadata. Individual devices can fetch less.
Either budget is optional. An exceeded budget or a missing base for an update budget fails
the check. The JSON report exposes `downloads` and `themes`.

## Seasonal variants

A season swaps the design — or activates a design variant — a contract's slots draw, for everyone,
between two dates:

```json
// catalog/seasons/winter.json
{ "id": "winter_2026", "start": "2026-12-01", "end": "2027-01-07",
  "designs": { "live/status-tile@1": "tile-winter" } }
```

For a contract with several designs narrowed by `audience` (one per brand or conference), use
`variants` instead of `designs`:

```json
// catalog/seasons/winter.json
{ "id": "winter_2026", "start": "2026-12-01", "end": "2027-01-07",
  "variants": { "confetti/conference@1": "winter" } }
```

- `start` is inclusive and `end` exclusive: a date (midnight UTC) or an instant with its offset
  (`2026-12-01T00:00:00+13:00`). `conditions` (platforms, locales, segments, `excludeSegments`)
  narrow it.
- The season's design is `Always` (downloaded with the catalog, so the day it starts needs no
  network) and `"automatic": false`, so ordinary selection never picks it, whatever else fits:
  only the season draws it, and pickers don't offer it. `livery build` refuses a season whose
  design isn't both, and two seasons over one contract at once. A catalog with such a design
  requires protocol level 6 (clients from Livery 0.3).

  ```json
  // catalog/designs/tile-winter/design.json
  { "id": "tile-winter", "contract": "live/status-tile@1", "title": "Winter",
    "variant": "winter", "forkedFrom": "tile-default",
    "install": "Always", "automatic": false }
  ```
- **Diffs and availability in pull requests:** set `"forkedFrom"` on a variant (or let `livery
  review` infer its base design from the season) so a pull request that adds a seasonal variant
  still draws a side-by-side `base` vs `after` diff and size delta. The review table and preview
  headings also show each design's availability (`active`, `partial` with its schedule, audience
  and condition filters, or `inactive` when scheduled, ended or manual-only).
- **Legacy clients:** `variants` on an arm is additive and does not raise `minClient` beyond level
  6 (required by `"automatic": false`). Older clients that do not read `variants` ignore the
  unknown key and keep drawing their usual `default` design without showing the seasonal design out
  of season.
- **Letting users turn a variant off:** pass a `DesignOptOut` provider to `Experiments` (or add a
  segment to `DecisionContext.segments` matched by `conditions.excludeSegments`, such as
  `"no-seasonal"` or `"reduced-motion"`), and call `SlotPlanner.invalidate()` after toggling a
  setting or handling a template's dismiss action so the slot switches back immediately. To avoid
  dead dismiss buttons on older clients, gate the control behind an optional boolean input
  defaulting to `false`.
- **Seasonal host themes:** a season can also set `"theme": "halloween"` to switch the host app's
  own Material 3 theme (colours, shapes, and typography/fonts) alongside or independently of card
  variants. Define light and dark `ThemePack` files under `themes/` with the same `"group":
  "halloween"` and `"automatic": false`, using `theme.*` colour roles, `theme.shape.*` corner sizes
  (dp), and `theme.font.display` / `theme.font.body` (referencing bundled `fonts/` assets or system
  families). The app resolves the active theme with `rememberLiveryTheme(host, darkTheme,
  experiments, facts)` from `livery-compose-material3`, and users can opt out of a theme via
  `DesignOptOut(themes = setOf("halloween"))` followed by `SlotPlanner.invalidate()`. Like
  `variants`, `theme` on an arm and the new `ThemePack` fields are additive and do not raise
  `minClient`.
- A season is written into the manifest as a one-arm experiment at full allocation, so any client
  that draws experiment design arms draws seasons (give the slot's planner an `Experiments`), and
  analytics see it as `exp_<id>`. Seasons come before the catalog's own experiments: a season
  replaces a design under test while it runs.
- Ship the season's design ahead of time: apps download `Always` designs with the catalog, so on
  the day it switches without the network.

## Pictures in the review

`previews: true` draws, for each design the change adds, changes or removes, one of its templates
with the examples its `design.json` names in `examples` (the data it was made for, such as one
conference's for a design with that conference's audience), or else the first four of its
contract, and the contract's `long` example whenever it has one, before and after: the template covering
`preview-size` drawn at that size, or else, of the templates the change touches (or all of them, when it
touches none), the one with the largest smallest size, drawn at the size
it was authored at inside its target's range (as the catalog's previews are). A template that grows
to fit (no maximum height, on a surface whose host sizes it by its content, such as a card in an
app's list or a page's header) is drawn at that width and as tall as each example's content, as its
slot lays it out, so a long example shows all it has room for in the app; a widget, a snapshot or a
Wear host's container is drawn at the height its host gives it. The data is the
contract's own examples, so the same picture means the same pixels: a design whose templates
changed but draw the same (an optimisation) shows one row marked unchanged, and a design whose
`examples` alone changed is drawn too. A design that only reads something that changed (its contract
gained an input, say) and still draws the same is named in one line, without pictures. Placeholders and
documents that don't decode are listed as not drawn.

A design may have several templates for the same place, each for apps the richer ones ask too much
of: a newer contract minor, a level, a profile, a feature. The table is T-shaped, so the pictures
don't multiply. The top is what the newest apps draw, with every example. Below it, each older kind
of app has a single picture under the example it shows: one marked unchanged, or, when the change
touches its template, before and after with the first example that differs (without the before when
it is the one already above). Usually an older app just
keeps what everyone had, and then the `before` row says so (`still in older apps (minor 1)`) and
nothing more is drawn. An older app that the change moves up to the
newest template has only its before. At most three are shown, the changed ones first. The label says what tells the
apps apart, such as `minor 3, experimental`; which template each is given is what the client's own
selection answers.

For animated templates (snowfall, pulsing accents, shaders), set `animate: auto` (or `always`) on
`catalog-review.yml` (or `--animate auto` on `livery review`): Livery probes each changed design's
primary example for motion and, when frames differ, captures one looping GIF and embeds it below
the static before/after table.

The comment shows images from GitHub, so the workflow commits them, alone, to a branch of their
own, `livery-previews/pr-<number>`, replaced on every push, and cites that commit. That needs
`contents: write`:

```yaml
  review:
    uses: yschimke/livery/.github/workflows/catalog-review.yml@v0.42.0
    with: { source: catalog, livery-version: 0.42.0, previews: true, animate: auto }
    permissions: { contents: write, pull-requests: write }
```

Without it (or from a fork) the comment names the files instead, and the run's `livery-previews`
artifact has them. Delete the branches of closed pull requests whenever you like.

### Checks

`checks` looks at what the previews draw, as the player laid it out (each text's lines, whether it
ended in "…", whether its box cut it), and adds a **Checks** section to the comment: one row for
each issue, new ones first, with the first example that shows it, how many more cases do, and a
picture of each error with where it is marked. Checks are optional, and report only unless you set
`fail-on` ([below](#failing-on-new-errors)).

```yaml
    with: { source: catalog, livery-version: 0.42.0, previews: true, checks: text-fit }
```

| Check | Finds |
|---|---|
| `text-fit` | text cut off. **Error**: clipped (a box, or a parent's, shorter or narrower than its lines, so a line shows in part or not at all, an ellipsis among them), which no design means. **Warning**: ended in "…" after its lines, which a design may mean (a card's title) or not (the title of the screen that is there to show it) |
| `curved-edge` | **Error**: text or an image from the data that reaches the curved edge of the container a round watch draws a Wear widget in, such as a last row's avatar that runs off the corner. An image counts as it shows (an avatar's circle, not its square). A design's own artwork, and an image that goes from one side of the container to the other, are left alone. `curved-edge:4` asks for 4 dp between content and the edge, for a design that draws something along it |
| `missing-glyphs` | **Error**: characters that neither the design's font nor any font of the machine that draws has, which show as empty boxes. It is apart from `text-fit`: such a text may fit. A phone or watch has fonts for the languages it offers, so install the runner's (Noto) before you change the design |

Checks read the pictures as drawn: a template that grows to fit at its content's height, a widget,
a snapshot or a Wear host's container at the height its host gives it.

A changed design's Wear widgets, Small and Large, are also checked in every container a watch may
give them, at 100% and 130% text, with the same examples: squircle (`pixel`, `pixel-204dp`), round
(`galaxy`, `galaxy-216dp`), the squircle with deeper insets that Glance Wear reports from
1.0.0-alpha25 (`compact`, `compact-204dp`), `rectangle`, and Large in API 37's compatibility tile
(`tile`). The comment names the container each issue is first seen in, and each case is compared
with the same one before the change. A case that couldn't be drawn is listed under **Not checked**.

The data is the contract's examples, so give each field's limit an example: a "long" one at
`maxLength` is the text a design promises to show. `all` runs every check, including ones added in
later releases. `livery review --check <ids>` runs them locally, and the catalog previews
(`livery-render`'s `CatalogPreviews`, `--check <ids>`) check every template, example and mode, and draw Wear widgets in
all of those containers.

#### Translations

A design that fits in English may not fit in another language: Arabic's, Hindi's and Japanese's
lines are often taller than Latin's, so a row count that works in English can cut the last row. Give
the contract an example in each language you ship, named for the one it translates and its language as
a BCP 47 tag: `long@ar`, `long@ja` and `default@pt-BR` beside `long` and `default`.

```yaml
    with: { source: catalog, livery-version: 0.42.0, previews: true, checks: all, locales: true }
```

With `locales: true` (`livery review --locales`) the review draws and checks each translation after the
example it translates, and lays it out right to left when its language is written so. The workflow installs
Noto's fonts for them. Without it a translation is drawn only for a design that names it in `examples`,
or in the catalog previews, which draw every example. The pictures are Compose's on Skia: a watch's
own fonts may be shorter or taller, so check a close fit on a device.

To see every design in every language rather than those a pull request changes, compare the catalog
with an empty folder, on a schedule: Livery's own
[`catalog-matrix.yml`](https://github.com/yschimke/livery/blob/main/.github/workflows/catalog-matrix.yml)
does.

#### What the change brings

Each finding has a status, from the same case (design, template, example, container and text size)
drawn from the base:

| Status | |
|---|---|
| `new` | the base draws the case without it, or has no such case |
| `existing` | the base has it too: marked `(before too)` |
| `resolved` | only the base has it: counted in the comment |
| `unbaselined` | there is nothing to compare with, since the base has no catalog that builds or couldn't draw this case: marked `(no baseline)` |

A finding is the same one on both sides when the same check says it, as severely, of the same text,
so text that is merely cut somewhere else isn't new, while an ellipsis that becomes a clipped line
is. A case that can't be drawn counts as an error of its own, with the same statuses.

The comment links to every case, in `checks.md` beside the images. `findings.json`, there too, has
them for other tools: each with its `check` (`render` for a case that couldn't be drawn),
`severity`, `status`, `message`, `case` (its `id`, design, template, example, container and size),
`bounds` in dp and, for the errors, the `images` that show it: `before`, `after` and `marked`, the
part around it. Pictures are drawn for up to 60 cases, each issue's first before any issue's second.

#### Failing on new errors

```yaml
    with: { source: catalog, livery-version: 0.42.0, previews: true, checks: all, fail-on: new-errors }
```

`fail-on: new-errors` fails the review when the change brings an error, or a case that no longer
draws. A warning never fails it, nor does an error that is `existing` or `unbaselined`, so a catalog
with errors of its own can turn it on and mend them later. The report, the images and
`findings.json` are kept either way: a pull request from a fork, or any whose token can't write, has
them in the run's summary and its `livery-previews` artifact.

`livery review --check <ids> --fail-on new-errors` does the same locally: it exits 2 for new errors
in a compatible change, and 1 for a change that isn't compatible.

### Trying a pull request in the app

`channel: true` builds the pull request's catalog (`livery build`, unsigned) whenever the pull
request changes it (the same test as for the comment), and publishes it on the same branch, under
`channel/`, at a URL that stays the same across pushes:

```
https://raw.githubusercontent.com/<owner>/<repo>/refs/heads/livery-previews/pr-<n>[-<name>]/channel/manifest.json
```

A push that no longer changes the catalog removes the branch, so there is a channel only while the
latest push changes that catalog. With several catalogs, only the changed ones have one: an app
draws the others from their usual source.

`catalog-try-link.yml`, run once after the reviews, keeps one comment on the pull request with a
link your app opens (an App Link or universal link, `{pr}` replaced), listing the catalogs this push
changed. A push that changes none deletes it. The app then points each changed catalog's
`StaticSource` at its channel for a while, with its own cache (a new source `id`) so its usual
catalog is untouched, and goes back when the time is up:

```yaml
  review:
    strategy:
      matrix:
        catalog: [one, two]
    uses: yschimke/livery/.github/workflows/catalog-review.yml@v0.42.0
    with:
      source: catalogs/${{ matrix.catalog }}
      name: ${{ matrix.catalog }}
      livery-version: 0.42.0
      previews: true
      channel: true
    permissions: { contents: write, pull-requests: write }

  try-link:
    needs: review
    # After every review, even one that failed: the catalogs that did publish still get a link.
    if: ${{ !cancelled() && github.event_name == 'pull_request' }}
    uses: yschimke/livery/.github/workflows/catalog-try-link.yml@v0.42.0
    with:
      names: one two
      link: https://example.com/livery/pr/{pr}
    permissions: { contents: read, pull-requests: write }
```

For a repository with one catalog, leave out `name` and `names`. A catalog counts only when its
branch was published for the pull request's head commit, so a review that failed this push, or a
channel left from an earlier one, never gets a link.

The channel is unsigned, so an app with a [signed](signing.md) catalog takes it only through a
path it chose for testing (`TrustPolicy.AllowUnsigned` on that source alone, behind a developer
setting or a confirmation), never its release trust. Only a pull request from the repository
itself gets one: a fork's would be published under the repository's name. GitHub can take a few
minutes to serve a new push's files at a branch URL.

### A generated catalog, or several

A catalog whose templates a build captures from Kotlin is never committed, so git has no base for
the review to compare it with. Build it twice, at the pull request's head and at its base, upload
both, and pass the base as `base-artifact`; with several catalogs in one repository, give each
review its own `name` so their comments, preview branches and artifacts stay apart:

```yaml
  review:
    needs: build   # uploads catalog-<series> and catalog-<series>-base for each series
    strategy:
      matrix:
        series: [droidcon, kotlinconf]
    uses: yschimke/livery/.github/workflows/catalog-review.yml@v0.42.0
    with:
      source: build/catalog/${{ matrix.series }}
      source-artifact: catalog-${{ matrix.series }}
      base-artifact: catalog-${{ matrix.series }}-base
      name: ${{ matrix.series }}
      livery-version: 0.42.0
      previews: true
    permissions: { contents: write, pull-requests: write }
```

## Older preview data

A contract's `examples` are the data every template is previewed, reviewed and verified with. When a
change edits or drops one, the old data doesn't stop mattering: an installed app may still send data
shaped like it. So it is kept, beside the contract, and every template stays checked with it:

```
contracts/
  status-tile.json
  examples/
    status-tile/
      on-1a2b3c4d.json     the data `on` had before, named by its hash
```

`livery check` fails while the base has example data that is neither in the contract (under any
name) nor kept, and when a kept example no longer binds to the contract. Keep it with:

```bash
livery keep-examples catalog --against origin/main
```

Review pictures draw each kept example after the current ones, labelled `on (kept 1a2b3c4d)`, and
`livery-verify` plays every launcher widget with them too. The catalog build ignores the folder:
kept examples are for checking, not for apps.

## Playing a template as a release played it

`livery play` plays one template with one set of data as that release of Livery plays it, and
writes a PNG: on rc-players' Compose player (`--surface compose`), or written for a widget and
played on Android 16's own launcher widget player (`--surface launcher-widget`). It exits 1 when the
template crashes or is refused, which is what a home screen shows as a warning sign. The widget is
published as a widget provider publishes it, through rc-players, which first recovers what the
platform player can't read; `--as-is` hands the player the document without that, to find a
template that only plays because it is recovered.

```bash
livery play designs/tile-default/launcher.rc --contract contracts/status-tile.json \
  --example on --surface launcher-widget --size 352x190 --out tile.png
```

Every Livery release ships it, so to try a template as an app on an older release plays it,
download that release's CLI and run the same command:

```bash
v=0.3.0
curl -fsSL -o livery-$v.zip https://github.com/yschimke/livery/releases/download/v$v/livery-$v.zip
unzip -q livery-$v.zip && livery-$v/bin/livery play …
```

`--example` takes a contract example or, with `--catalog <src>`, a kept one (`on (kept 1a2b3c4d)`).
The widget player runs under Robolectric in a Java 21 JVM (`LIVERY_JAVA`, else `JAVA_HOME`); on
first use it downloads Android 16 and Robolectric's native graphics from Maven Central, checked
against their published SHA-1, into `LIVERY_CACHE` (default `~/.cache/livery`).

## Review tools

| Tool | |
|---|---|
| `livery check <src> --against origin/main --inspect` | the review report in a terminal; `--markdown` for a comment, `--json` for other tools; `--deny-new-features` fails when a template gains a risky feature |
| `livery review <src> --against origin/main --previews <dir>` | the markdown report with pictures: each changed design drawn with its contract's examples, before and after, as PNGs in `<dir>` (`--image-base <url>` for where they will be served, `--size <w>x<h>` to choose the template, `--check <ids>` for [checks](#checks), `--locales` for the examples' translations and `--fail-on new-errors` to exit 2 on the errors a change brings) |
| `livery build <src> <out> --inspect` | everything the publish would refuse |
| `livery keep-examples <src> --against origin/main` | keeps the example data the base had that the tree no longer has (above) |
| `livery play <template.rc> --contract <c> --example <e> --surface launcher-widget [--as-is]` | one template, played as this release plays it: a PNG, and exit 1 on a crash (above) |
| `livery-mcp` | the same checks and `render_preview` for agents, with `list_history` and previews at a revision (see [AI workflows](ai-workflows.md)) |

## Planned

- Which Livery release each app release ships, recorded by the Gradle plugin, so a review can play
  every changed template as the app releases still in use play it (`livery play` from each
  release, for the app's last six months or each minor version).
