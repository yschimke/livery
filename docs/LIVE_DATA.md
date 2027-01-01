# Live data (experimental)

What Livery could offer over rc-players' structured data (`rc-structured-data`) and reactive data
(`rc-reactive-data`): one template that draws a list of any length from the app's data, follows the
data as it changes, and sends taps back with the row's own fields. Both are experiments in rc-players
(5.1.0 and later), and so is this: everything is behind `@ExperimentalLiveryLive`, and the API, and
what a live template's document holds, may change in any release. Nothing in the protocol or in the
other modules changed for it.

| Module | For | Platforms |
| --- | --- | --- |
| `livery-live` | an app: the contract from a class, `LiveData`, `LiveSlot`, `LivePlayer` | Android 8+, desktop, iOS and Wasm (both compiled, not tried) |
| `livery-live-capture` | a build: authoring a live template (`LiveValues`), capturing it and checking it against its contract (`LiveTemplates`) | JVM; compiled for Wasm |

## Run it

```sh
./gradlew :livery-live:jvmTest :livery-live:testAndroidHostTest
./gradlew -Plive.measure=true :livery-live:jvmTest --tests '*MeasureTest*'
```

The Android test plays a live template in Robolectric; it has not been on a device.

## How it works

| | Today | Live |
| --- | --- | --- |
| Data in the document | named values, one set per row the template was captured with | the dataset itself, as one source |
| A list | `talks[0].name`, `talks[1].name`, … | `RemoteForEach(v.data.talks) { talk -> … }`, drawn for the rows there are |
| New data | the slot plans again and the player gets new values | the smallest keyed change goes to the document being shown |
| A tap | the action's payload names a row by its place | the payload carries the row's own fields |

- `LiveContract` is an ordinary contract plus the key of each list. Data still goes through
  `ContractBinder`: a dataset that it refuses leaves the last one on screen.
- One class is the dataset for the contract, the data and the template. The contract declares each input from
  a property of it, so a name or a type that doesn't fit doesn't compile. Whether a field is required, and
  its default, come from the class; limits and descriptions are in the contract.

  ```kotlin
  @Serializable data class Agenda(val title: String, val talks: List<Talk>)
  @Serializable data class Talk(val id: String, val name: String, val starred: Boolean = false)

  object AgendaContract : LiveContractDef<Agenda>(Agenda.serializer(), "demo/agenda", major = 1) {
    val title = string(Agenda::title, maxLength = 80)
    val talks = list(Agenda::talks, key = Talk::id, max = 1_000) {
      string(Talk::id)
      string(Talk::name, maxLength = 40)
      bool(Talk::starred)
    }
    val star = action("star", "demo:star", arg = Talk::id)
  }

  AgendaContract.data(Agenda("Today", talks))              // in the app

  val RemoteData<Agenda>.talks by Agenda::talks            // beside the template
  val RemoteData<Talk>.name by Talk::name

  RemoteForEach(v.data.talks) { talk ->
    RemoteText(talk.name, RemoteModifier.clickable(talk.action(AgendaContract.star)))
  }
  ```

  A property that the contract doesn't declare is refused when the contract is made. What the template reads
  is rc-players' own structured data; Livery adds only the contract and its checks.
- The capture checks what the document reads against the contract: a field that it doesn't have, or reads
  as another type, fails, and so does an action whose arguments the row lacks.
- `LiveSlot` asks the planner first for a template tagged `data: live`, then for any other. An app
  without structured data doesn't ask the first question, so one catalog holds a live template and
  the ordinary one that older apps get.
- `LiveDocuments.flatten` turns a live template and a dataset into a plain document, for a surface
  that takes nothing else.

## What we learned

1. **Livery's publisher broke a live template without saying so.** The capture puts these operations behind a
   `Skip`, for players that have the extension. The publisher decodes and encodes each document as a player
   without it, so the whole list was dropped (954 bytes became 463) and the inspection passed. #332 fixes
   that: such a template is published whole, and `--inspect` refuses what it can't read. The prototype passes
   its own inspection and processor to `CatalogBuilder`; the `livery build` command can't yet.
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

- Examples from the class: they are still maps of the contract's handles.
- Colours, images and 64-bit numbers inside a row (a long goes as text). Theme colours work as they do elsewhere.
- A list's key in the published contract. It is only in the Kotlin declaration; putting it in `ListSpec`
  would be a protocol change.
- Widgets, Wear, Swift and the TypeScript player: only rc-players' Kotlin player reads the extension. `flatten` covers these with a snapshot that doesn't follow the data.
- Documents that write to the data directly: a tap is always an action for the app.

## If we go on

In order: let `livery build` take extensions, as today only a build that calls
`LiveTemplates.catalogBuilder()` can publish a live template; then decide whether a list's key belongs in the protocol.
