# Live data (prototype)

What Livery could offer over rc-players' structured data (`rc-structured-data`) and reactive data
(`rc-reactive-data`): one template that draws a list of any length from the app's data, follows the
data as it changes, and sends taps back with the row's own fields. Neither rc-players module is
published, so `livery-live` is only in the build when Livery is built beside an rc-players checkout,
it is not published, and nothing in the protocol or in the other modules changed for it.

## Run it

```sh
# rc-players at agent/reactive-data (its PR 1428), beside this checkout
./gradlew -Plivery.rcPlayers=../rc-players :livery-live:jvmTest
./gradlew -Plivery.rcPlayers=../rc-players -Plive.measure=true :livery-live:jvmTest --tests '*MeasureTest*'
```

With the property, all of Livery builds against that source instead of the published players.
Confetti's `livery/live` adds a third checkout on top and feeds this from Apollo.

## How it works

| | Today | Live |
| --- | --- | --- |
| Data in the document | named values, one set per row the template was captured with | the dataset itself, as one source |
| A list | `talks[0].name`, `talks[1].name`, … | `forEach(talks) { row -> … }`, drawn for the rows there are |
| New data | the slot plans again and the player gets new values | the smallest keyed change goes to the document being shown |
| A tap | the action's payload names a row by its place | the payload carries the row's own fields |

- `LiveContract` is an ordinary contract plus the key of each list. Data still goes through
  `ContractBinder`: a dataset that it refuses leaves the last one on screen.
- `LiveValues` authors against the contract: a field that it doesn't have, or of another type, fails at capture.
- `LiveSlot` asks the planner first for a template tagged `data: live`, then for any other. An app
  without structured data doesn't ask the first question, so one catalog holds a live template and
  the ordinary one that older apps get.
- `LiveTemplates.flatten` turns a live template and a dataset into a plain document, for a surface
  that takes nothing else.

## What we learned

1. **Livery's publisher breaks a live template without saying so.** It decodes and encodes each
   document without knowing the extension, so the loop is dropped (954 bytes became 463), and the
   inspection reports a template that reads nothing, which passes. The prototype passes its own
   inspection and processor to `CatalogBuilder`; the `livery build` command can't yet. Refusing a
   document with operations that the publisher doesn't know is worth doing whatever happens to this.
2. **The selector doesn't prefer the richer of two templates** that differ only in the profile they
   need. A query by tag solves it with no change to the protocol.
3. **The size of the template stops depending on the list.** Drawing one changed row costs about the same either way.
   Desktop JVM, median of 80 changes after 40 to warm up, one run:

   | Rows | Template, live | flat | Change to drawn, live | flat |
   | --- | --- | --- | --- | --- |
   | 10 | 998 B | 1,911 B | 8.0 ms | 8.4 ms |
   | 100 | 998 B | 14,871 B | 12.1 ms | 10.7 ms |

   So speed isn't the reason to do this. Lists of any length, state that stays with its row when rows move, and
   taps that name the row are.

## Not supported

- Colours, images and 64-bit numbers inside a row (a long goes as text). Theme colours work as they do elsewhere.
- One contract whose lists have different keys. The key is written beside the contract; putting it
  in `ListSpec` would be a protocol change.
- Android, widgets, Wear, Swift and the web. The rc-players modules have no Android target yet, and only the Kotlin
  player reads the extension. `flatten` covers these with a snapshot that doesn't follow the data.
- Documents that write to the data directly: a tap is always an action for the app.

## If we go on

In order: make the publisher refuse operations it doesn't know; give rc-players' modules an Android target and publish
them; let `livery build` take extensions; then decide whether a list's key belongs in the protocol.
