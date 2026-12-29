title: Optional slots
order: 12

# Optional slots

**In one line:** rules downloaded with the catalog tell each screen whether a slot is empty, filled,
or worth asking your server about, so an empty slot costs no request and no blank space.

A poll during a keynote, a rating after a talk, a notice about a room change: most of the time there
is nothing to show, and the app shouldn't have to ask to find that out.

| The catalog has | The slot is | What happens |
| --- | --- | --- |
| nothing for the placement now | **no** | no room, no request |
| a placement rule | **always** | its content draws on the first frame, no request |
| an ask | **maybe** | the server is asked, within the ask's cache time and limits |

The rules are in the signed manifest, which apps refresh at most once per `ttlSeconds` in
`catalog.json` (an hour by default; `86400` for once a day). A *no* and an *always* come from that
alone. See [Promotions](promotions.md) for placement rules.

## 1. An ask

`asks/keynote-cards.json` in the catalog source:

```json
{
  "id": "keynote-cards", "placement": "home.feed",
  "startEpochMs": 1790000000000, "endEpochMs": 1790030000000,
  "conditions": { "segments": ["conference:devfest"] },
  "ttlSeconds": 60, "everySeconds": 5,
  "answerFrequency": { "maxImpressions": 3, "perSeconds": 86400 }
}
```

- **`ttlSeconds`** is how long an answer holds, "nothing" included: opening the screen again within it
  asks nothing. It is also how long a new card can take to appear on an open screen.
- **`everySeconds`** asks again while a card is on screen, for one that changes. Leave it out for one that doesn't.
- **`answerFrequency`** shows each card at most three times a day. **`frequency`** limits everything the
  ask brings, and once it is reached the app stops asking.
- The schedule, conditions, rollout and arm work as for a placement rule.

A placement can have both. The higher `priority` wins, and a rule wins a tie; a rule below an ask is
what shows when the server has nothing.

## 2. What the server answers

Your own API, asked your own way (REST, GraphQL). It returns nothing, or a card: an id, a kind, plain
JSON, and a revision that grows with each change.

```json
{ "id": "poll-7", "kind": "example.poll", "revision": 12,
  "value": { "question": "Which talk next?", "options": [{ "label": "Compose", "votes": 41 }] } }
```

A [projection](../projections.md) in the catalog turns that kind into a contract's data, and a design
draws it. A new kind of card needs a catalog publish, not an app release. Give that design
`"install": "Always"`: no rule names it, so an `OnDemand` one (the default) is never picked.

## 3. In the app

Keep one `OptionalSlots` for the app:

```kotlin
val rules = LocalRulesDecider({ repository.current() }, KeyValueFrequencyStore(kv))
val slots = OptionalSlots(
  repository, rules,
  server = { ask -> api.card(ask.placement, ask.params) }, // null: nothing here; throws: no answer
  reader = ProjectedAnswers(),                              // livery-projection
  planner = planner, clock = clock,
  context = { decisionContext() },
  query = { contract -> TemplateQuery(contract, inApp) },
  store = kv,
)
// The caps count what draws, so the host's events go through the slots.
val host = LiveryHost(repository, actions, slots.events(analytics, appScope), clock)
```

Call `slots.prepare()` at launch, behind the splash screen, and after a refresh. From then on a screen knows on its
first frame what each placement is.

```kotlin
val card = rememberOptionalSlot(slots, "session.footer", mapOf("session" to session.id))
LazyColumn {
  if (!card.isEmpty) item { LiveryOptionalSlot(card, host, Modifier.fillMaxWidth()) }
}
```

Call `rememberOptionalSlot` where the screen is, not inside the list item. It asks only while the
screen is started. A card that is on screen stays there when its limit is reached or the server is
down, and one that nothing can draw takes no room. One scrolled out of a list for more than a
minute has left: it counts again when it is back, or is gone if it has reached its limit.

When a tap changes a card (a vote), send it from the action's handler and hand the server's reply to
`slots.update(answer)`: the card changes at once, and an older answer still on its way is ignored.

## Deployment checklist

- [ ] The ask in `asks/`, and a projection and design for each kind it may bring.
- [ ] A persisted `FrequencyStore`, and the host's events through `slots.events`.
- [ ] `slots.clear()` when someone signs in or out, after the app's context says who: answers can be theirs, and
  open slots are worked out again.
- [ ] A schedule on asks for an event, so apps stop asking after it.

Apps built before Livery had asks ignore them and never ask. The Swift package works out no, always
or maybe (`LocalRulesDecider.content`); asking the server and drawing the answer is *Planned* there.
