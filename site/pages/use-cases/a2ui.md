title: A2UI
order: 18

# A2UI

**In one line:** an agent that answers in [A2UI](https://a2ui.org) places your Livery contracts as
components and sends their data; your app picks the signed template and draws it, and taps go back
to the agent as events.

![A promo banner, a poll and a quantity stepper drawn by Livery inside one A2UI surface, between A2UI's own text and button](../assets/a2ui/surface.png){: width="420" }

## How it fits

- **Each contract becomes one component.** `promo/banner@1` is `PromoBanner`, and `social/poll@1` is
  `SocialPoll`. The contract's inputs, lists and limits become the component's properties, so the agent is
  prompted with exactly what the contract accepts.
- **The agent sends data, not a layout.** The client chooses among the designs your catalog
  publishes, as it does for any slot, and checks the data with the same `ContractBinder`.
- **You can change the look without the agent.** A new design in the catalog draws the next time
  the client refreshes. The agent's messages stay the same.

| Client | Package | Status |
| --- | --- | --- |
| Browsers: Lit, React, Angular | `@yschimke/livery-a2ui` on npm | Available |
| Android, desktop, Wasm in Compose | `livery-a2ui-compose` | Prototype: build it from a checkout, not on Maven Central |
| iOS 17, Mac Catalyst in SwiftUI | `LiveryA2UI`, in `swift/LiveryA2UI` | Prototype: use it by path from a checkout. Named and inline documents and server queries are *Planned* |
| Android and iOS in React Native | [`@yschimke/livery-react-native`](https://github.com/yschimke/livery/tree/main/packages/react-native) | Prototype: use it from a checkout |
| Android and iOS in Flutter | [`livery_flutter_a2ui`](https://github.com/yschimke/livery/tree/main/packages/flutter/livery_flutter_a2ui) | Prototype: use it from a checkout |

## 1. Give the agent the schema

Write the components' JSON schema when you build the catalog:

```bash
livery build catalog build/release --a2ui https://example.com/a2ui/catalog/v1
```

`build/release/a2ui-catalog.json` then has one component per contract, at its newest minor. Put it in the
agent's prompt with A2UI's basic catalog. This contract:

```json
{
  "id": "promo/banner", "major": 1,
  "inputs": {
    "headline": { "type": "string", "required": true, "maxLength": 40 },
    "body":     { "type": "string", "maxLength": 120 },
    "cta":      { "type": "string", "required": true, "maxLength": 18 },
    "theme.primary": { "type": "color", "role": "primary" }
  },
  "actions": {
    "cta": { "kind": "navigate", "args": { "route": { "type": "string", "required": true } } }
  }
}
```

gives a `PromoBanner` that takes:

| Property | From | The agent writes |
| --- | --- | --- |
| `headline`, `body`, `cta` | the inputs | a literal, a data-model binding (`{"path": "/offer/title"}`) or an A2UI function call |
| `actions` | the actions | what each tap does, by the contract's action name |
| `design`, `variant` | every component has them | optional: a look to prefer; one that can't play falls back to the automatic choice |
| `template` | every component has it | usually left out ([below](#choosing-the-template)) |

Theme roles such as `theme.primary` aren't properties: the client fills them, so a card matches the
components around it.

## 2. What the agent sends

### A banner, bound to the data model

Three A2UI messages: open a surface, set its data, and place the components. The `Column` and `Text`
come from A2UI's basic catalog.

```json
[
  { "version": "v0.9", "createSurface": {
      "surfaceId": "main", "catalogId": "https://example.com/a2ui/catalog/v1" } },
  { "version": "v0.9", "updateDataModel": {
      "surfaceId": "main", "path": "/offer",
      "value": { "title": "Try Premium free", "body": "Offline downloads and no ads for 30 days." } } },
  { "version": "v0.9", "updateComponents": { "surfaceId": "main", "components": [
      { "id": "root", "component": "Column", "children": ["intro", "promo"] },
      { "id": "intro", "component": "Text", "text": "Here is something for you" },
      { "id": "promo", "component": "PromoBanner",
        "headline": { "path": "/offer/title" }, "body": { "path": "/offer/body" }, "cta": "Start trial",
        "actions": { "cta": { "event": { "name": "startTrial", "context": { "offer": "premium-30" } } } } }
  ] } }
]
```

Tapping the banner's button sends the agent its event. The context is the agent's own, plus the
arguments the contract declares for the action (`route`, which the template fills):

```json
{
  "name": "startTrial", "surfaceId": "main", "sourceComponentId": "promo",
  "context": { "offer": "premium-30", "route": "/premium" }
}
```

To change the headline, send the data alone. The banner already on screen updates in place:

```json
[
  { "version": "v0.9", "updateDataModel": {
      "surfaceId": "main", "path": "/offer/title", "value": "Premium, two months free" } }
]
```

### A poll that keeps changing

A contract's list is an array, bound like any other value:

```json
[
  { "version": "v0.9", "updateDataModel": { "surfaceId": "main", "path": "/poll", "value": {
      "question": "Which language do you write your UI in?", "summary": "128 votes",
      "options": [
        { "label": "Kotlin", "share": 0.52, "result": "52%" },
        { "label": "Swift", "share": 0.27, "result": "27%" },
        { "label": "TypeScript", "share": 0.21, "result": "21%" }
      ] } } },
  { "version": "v0.9", "updateComponents": { "surfaceId": "main", "components": [
      { "id": "root", "component": "SocialPoll",
        "question": { "path": "/poll/question" }, "summary": { "path": "/poll/summary" },
        "options": { "path": "/poll/options" },
        "actions": { "vote": { "event": { "name": "vote", "context": { "poll": "ui-language" } } } } }
  ] } }
]
```

A tap on Swift sends `vote` with `{"poll": "ui-language", "option": "1"}`. The agent counts it and
answers with one `updateDataModel` for `/poll`, holding the new shares and a `"mark": "✓"` on
Swift. No component is sent again.

### A control that writes back

A template can change one of its own inputs with a `set` action. Bind that input to a path, and the
new value goes into the data model, where the rest of the surface reads it:

```json
[
  { "version": "v0.9", "updateDataModel": { "surfaceId": "main", "path": "/cart", "value": { "qty": 1 } } },
  { "version": "v0.9", "updateComponents": { "surfaceId": "main", "components": [
      { "id": "root", "component": "Column", "children": ["item", "checkout"] },
      { "id": "item", "component": "ShopQuantity",
        "name": "Oat milk, 1 l", "price": "€2.49", "quantity": { "path": "/cart/qty" } },
      { "id": "checkout", "component": "Button", "child": "checkout-text",
        "action": { "event": { "name": "checkout", "context": { "qty": { "path": "/cart/qty" } } } } },
      { "id": "checkout-text", "component": "Text", "text": "Checkout" }
  ] } }
]
```

Tapping the stepper's `+` writes `2` to `/cart/qty`, and the button then sends `checkout` with
`{"qty": 2}`. A value outside the contract's limits (here 0 to 9) is refused and nothing is written. An
input given as a literal has nowhere to write, so the client reports a problem instead.

## 3. Draw it in the browser

```bash
npm install @yschimke/livery-a2ui
```

```ts
import '@a2ui/lit/v0_9';
import { MessageProcessor } from '@a2ui/web_core/v0_9';
import { LiverySession, liveryCatalog } from '@yschimke/livery-a2ui';

const session = await LiverySession.open({
  catalog: 'https://example.com/catalog/',            // manifest.json is directly under it
  keys: [{ keyId: 'acme-1', publicKey: '<acme.pub>' }],
  appKinds: ['navigate'],                             // action kinds the page handles itself
});
const { catalog } = await liveryCatalog(session, {
  catalogId: 'https://example.com/a2ui/catalog/v1',   // the id the agent's createSurface names
  onAppAction: (kind, action, args) => router.go(args.route),
  onProblem: (component, message) => reportToAgent(component, message),
});
const processor = new MessageProcessor([catalog], (event) => sendToAgent(event));

processor.processMessages(messagesFromAgent);
const surface = document.createElement('a2ui-surface');
surface.surface = processor.model.getSurface('main');
document.body.append(surface);
```

`router`, `reportToAgent`, `sendToAgent` and `messagesFromAgent` are your app's. An action the agent
wired goes to the agent. One it left out goes to `onAppAction`, if its kind is in `appKinds`.

React, Angular, serving the Wasm files, caching, sizing and the Compose-based player are on
[The web](web.md).

## 4. Draw it in Compose

`livery-a2ui-compose` is a prototype on A2UI's alpha libraries, so use it from a checkout of the
repository. `LiveryA2uiHost` takes the same repository, planner and event sink as the rest of the
app, and the catalog adds the Livery components to A2UI's basic ones:

```kotlin
val host = LiveryA2uiHost(
  repository = repository, planner = planner, capabilities = inApp, events = events, clock = clock,
  appActions = mapOf("navigate" to { _, _, args -> navigate(args.getValue("route")) }),
)
val catalog = LiveryA2uiCompose.catalog(
  "https://example.com/a2ui/catalog/v1",
  base = basicCatalog,                                // materialA2uiBasicCatalogV1(…)
  host = host,
  contracts = LiveryA2uiCompose.playableContracts(repository, inApp),
)
val processor = A2uiMessageProcessor(catalogs = listOf(catalog))
```

`playableContracts` leaves out a contract this device has no template for, so the agent is offered
only what can draw. The module's
[tests](https://github.com/yschimke/livery/tree/main/livery-a2ui-compose/src/jvmTest/kotlin/ee/schimke/livery/a2ui/compose)
run the banner, poll and stepper above in a real A2UI surface.

## 5. Run a complete sample

[`samples/a2ui`](https://github.com/yschimke/livery/tree/main/samples/a2ui) is one scripted chat built for the
web, desktop and Android from the same messages and signed catalog. Tapping a card sends the agent an event, and
its answer changes the card on screen. There are
SwiftUI, React Native and Flutter ones too.

![The same chat on the web, desktop and Android](../assets/a2ui/samples.png)

## Check messages before sending them

An agent with [`livery-mcp`](../ai-workflows.md) has `a2ui_component_schema` for the schema and
`validate_a2ui` for its messages. Given a 42-character headline and an `open` action the contract
doesn't have, `validate_a2ui` answers:

```json
{
  "ok": false,
  "problems": [
    { "component": "promo", "property": "actions.open",
      "message": "promo/banner@1 declares no action open ([cta, dismiss])" },
    { "component": "promo", "property": "headline", "message": "42 chars, at most 40" }
  ]
}
```

In a Kotlin server, `ee.schimke.composeai:livery-a2ui` does both, with no A2UI library.
`componentJson` refuses an input or action the contract doesn't declare:

```kotlin
val promo = LiveryA2ui.componentJson("promo", promoBanner) {   // promoBanner: Contract
  path("headline", "/offer/title")
  value("cta", "Start trial")
  event("cta", "startTrial", context = mapOf("offer" to "premium-30"))
}
val problems = LiveryA2uiMessages.validate(message, contracts, dataModel)
```

The client checks everything again whatever the agent did. Data that doesn't fit draws your
`fallback`, and `onProblem` hears about it.

## Choosing the template

Leave `template` out and the client chooses, which suits most agents. The other forms:

| `template` | What draws |
| --- | --- |
| `{"query": {"offer": "summer"}}` | what your own server decides, from those params and the device's details; the automatic design draws while it answers ([handler example](https://github.com/yschimke/livery/blob/main/samples/a2ui-query/README.md)) |
| `{"sha256": "…", "url": "…", "signature": {…}}` | exactly that document, or your fallback; `url` and `signature` are only for a document your catalogs don't list |
| `{"inline": "<base64>", "signature": {…}}` | the document in the message, signed by a key the app trusts (`livery sign-template` prints this) |
| `{"inline": "<base64>"}` | refused, unless the app allows unsigned documents for that contract |

## Know before you ship

- **Use a web package newer than 0.42.0.** Up to that version, a binding in a Livery action's `context`
  (`{"path": "/cart/id"}`) reached the agent as written rather than as its value, a `functionCall` action
  did nothing, and the default player drew JPEG and WebP images as a flat colour.
- **Designs with an [audience](../concepts.md#designs-templates-and-targets) aren't picked
  automatically.** A2UI components send no facts, so the agent has to name such a design in `design`.
- **In Compose, events don't say which component they came from, and `createSurface`'s theme isn't
  used.** A2UI's Compose runtime exposes neither. On the web, each event's `decisionId` is
  `a2ui:<surfaceId>/<componentId>`, and the theme's `primaryColor` fills `theme.primary`.

## Deployment checklist

- [ ] `a2ui-catalog.json` built with the catalog and in the agent's prompt, under the same
      `catalogId` the client registers.
- [ ] An `in-app` template, installed by default, for every contract the agent may place.
- [ ] For browsers, a host that sends CORS headers, which GitHub releases don't ([Hosting](../hosting.md)).
- [ ] `onProblem` sent back to the agent, and a `fallback` for each contract.
- [ ] `appKinds` and `onAppAction` for the actions the agent leaves out.

How it works inside, with the full contract-to-component mapping, is in
[`docs/A2UI.md`](https://github.com/yschimke/livery/blob/main/docs/A2UI.md).
