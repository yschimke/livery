# Baseline profiles for the Android libraries

`livery-protocol`, `livery-client` and `livery-compose` each ship a baseline profile in their AAR
(`src/androidMain/generated/baselineProfiles/`). An app that shows Livery templates then gets the
hot paths AOT-compiled at install, without profiling them itself.

`livery-compose`'s share also includes the Remote Compose player's code on the paths Livery drives:

- prepared documents;
- state seeds;
- background preparation and the rewrite for the display.

The rc-players AARs ship a profile of their own corpus, and an app's build merges both.

| Module | Role |
| --- | --- |
| `:livery-baselineprofile-host` | An app that bundles the sample catalog (built by `livery build`) and shows every design, with every example of its contract, as `LiverySlot`s in one scrolling list. The list repeats each design several times, like a feed. |
| `:livery-baselineprofile` | A `com.android.test` module whose `CatalogBaselineProfileGenerator` flings that list end to end. |
| `:livery-benchmark` | A `com.android.test` module whose `FeedScrollBenchmark` flings the host's `FeedActivity`, and whose `DocumentBenchmark` measures start-up and data changes of one full-screen template (`DocumentActivity`), with Macrobenchmark metrics. The feed is the same 200 sample cards (`banner-classic` and `poll-card`), drawn either as Livery templates or as their Compose UI twins. |

One collection feeds all three libraries. Each library applies `androidx.baselineprofile` with a
`filter` on its own packages. Normal builds only package the checked-in file
(`automaticGenerationDuringBuild = false`).

## Generating

`.github/workflows/baseline-profiles.yml` boots an API 34 emulator, runs the generator, and uploads
the three profiles as the `baseline-profiles` artifact (and prints them as a base64 tarball between
`BASELINE-PROFILES-BEGIN` and `BASELINE-PROFILES-END` in its log). It runs weekly on Sundays and on
manual `workflow_dispatch`: when any profile differs from `main`, a follow-up job opens or refreshes
the `agent/refresh-baseline-profiles` pull request and dispatches the required CI workflows on it.

Locally, with an emulator or device on API 33+ (or rooted) connected:

```sh
./gradlew :livery-protocol:generateBaselineProfile :livery-client:generateBaselineProfile \
  :livery-compose:generateBaselineProfile
```

The generator runs once, and each task writes its library's filtered share. Add
`-Pbaselineprofile.gmd=true` to let Gradle boot its own emulator (`pixel6Api34`) instead.

## Benchmarking against Compose UI

`FeedActivity` shows one feed of 200 sample cards (`banner-classic`, `poll-card`) in three ways:

| `mode` | Each card is | What it measures |
| --- | --- | --- |
| `livery` | A `LiverySlot`: planned, bound to its contract, tracked for impressions and viewability, playing the template | Livery as an app's feed runs it |
| `rc` | The same prepared, display-rewritten document, played by `RcComposePlayer` with the same values | The Remote Compose player alone |
| `compose` | The same design written in Compose UI (`twins/`: `BannerTwin`, `PollTwin`) | The bar to clear |

Any mode also takes Compose's own prefetch options, so each is measured for Livery and the twin alike:
`cacheAhead` / `cacheBehind` (floats, fractions of the viewport) give the list a `LazyLayoutCacheWindow`,
and `pausable` (boolean) sets `ComposeFoundationFlags.isPausableCompositionInPrefetchEnabled`, restored to the
library's default on every launch that doesn't set it. `FeedScrollBenchmark`'s `*CacheWindow` and `*Pausable`
lanes use them.

The comparison is like for like:

- **The same render.** livery-compose's `TwinRenderParityTest` renders each template and its twin
  with the same data, size and density, and fails if more than 1% of pixels differ beyond
  antialiasing. Today none do. Both renders are kept in `livery-compose/build/twin-parity/`.
- **The same structure.** Each twin has the template's layout, modifiers and text, node for node.
  The one exception: the poll template carries rows for all four of its contract's options and
  hides the unused ones, while the twin composes only the options the data has, as Compose UI
  would be written.
- **Nothing arrives late.** In every mode, what a card needs is in memory before the list shows:
  `livery` prepares each slot with `prepareSlot`, as a feed prepares a page, and `rc` prepares the
  documents for the display.

`FeedScrollBenchmark` runs all three against the `benchmarkRelease` host, which is minified and
installed with the shipped baseline profiles.

`.github/workflows/benchmarks.yml` runs the benchmark on an API 34 emulator on every push to main,
and on a pull request once it has the `benchmark` label (it takes most of an hour). It writes the results, and each lane's ratio to Compose UI, to the job summary
(`.github/scripts/benchmark-summary.py`). An emulator's frame times are a rough comparison between
the lanes, not what a device would show.

Locally, on a device:

```sh
./gradlew :livery-benchmark:connectedBenchmarkReleaseAndroidTest
```

On an emulator, add
`-Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.suppressErrors=EMULATOR`.

### A T of tests: a spine, a short bar, and sweeps

Running every variant many times took about two hours. The tests are tiered instead (`Tiers.kt`):

| Tier | What | Runs | Time |
| --- | --- | --- | --- |
| `@Spine` | what an app chooses between: Livery with its defaults, with preparing ahead (lazy and paged feeds), the Compose UI twin, the startup paths, the animated feed | feed: 6 iterations of 4 flings; start-up 10, data change 8 | about 25 minutes |
| `@Completion` | one lane for each thing not chosen or not recommended (an option off, another player, a prefetch option, no prepare-ahead), so the comparison is complete | 3 iterations of 3 flings, start-up and change 3 | about 12 minutes |
| neither | sweeps for working out a value: window sizes, planning costs | 3 iterations of 3 flings | on demand |

`livery-baselineprofile/run-benchmarks.sh routine` runs the spine and the completion bar (about 40 minutes, a third of
the full set), `spine` the spine alone, `sweeps` the rest, and a list of names (`FeedScrollBenchmark#liveryLazyAhead`)
those. It runs the instrumentation through `adb` on the APKs Gradle built and pulls the results. Under Gradle a tier is
selected with `-Pandroid.testInstrumentationRunnerArguments.annotation=ee.schimke.livery.benchmark.Spine`, and the routine set
is two invocations, one for `Spine` and one for `Completion`: the runner selects the tests with *all* of a comma-separated
list of annotations, which no test has, so listing both selects nothing. A completion lane is read as "is it wildly off", not by how much: three iterations do not
separate differences under about 10%.

## Full-screen document

`DocumentActivity` draws the sample catalog's `poll-card` filling the screen, chosen by the `lane`
extra: `livery` (its first screen prepared by Livery's `startup`, the splash screen up until then),
`livery-nostartup` (planned as the slot composes, within the first-frame budget),
`livery-noflat`, `livery-incomposition` (prepared on the main thread in the first composition),
`rc` or `compose` (the twin, which builds nothing of Livery). Tapping it pushes new data. `DocumentBenchmark` records cold
start to first frame and frame timing across ten changes for each lane. What is built and what is
planned is in [`docs/benchmarks/PLAN.md`](../docs/benchmarks/PLAN.md).
