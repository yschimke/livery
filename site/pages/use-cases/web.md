title: The web
order: 17

# The web

**In one line:** `@yschimke/livery-a2ui` draws your contracts as components of an
[A2UI](a2ui.md) surface in Lit, React or Angular, with the same selection, signing and data checks
as every other Livery client.

The checks are Livery's Kotlin client compiled to Wasm, and the drawing is a Remote Compose player on
a canvas in the page, with no iframe. A data change sets values on the playing document and never
reloads it.

| You have | Use |
| --- | --- |
| An A2UI surface in a web page | `@yschimke/livery-a2ui`, on this page |
| A Compose Multiplatform app in the browser | `livery-compose`, as on [other platforms](../platforms.md#compose-multiplatform) |
| A page with neither | `@yschimke/livery-web`, experimental and built from source ([Component previews](../component-previews.md)); a `<livery-template>` element is *Planned* |

## 1. Host the catalog where a browser can read it

GitHub release downloads send no CORS headers. Serve the catalog from GitHub Pages, a CDN or your
own host instead ([Hosting](../hosting.md)).

## 2. Install and open a session

```bash
npm install @yschimke/livery-a2ui
```

```ts
import { LiverySession, liveryCatalog } from '@yschimke/livery-a2ui';

const session = await LiverySession.open({
  catalog: 'https://example.com/catalog/',            // manifest.json is directly under it
  keys: [{ keyId: 'acme-1', publicKey: '<acme.pub>' }],
});
const { catalog } = await liveryCatalog(session, { catalogId: 'https://example.com/a2ui/catalog/v1' });
```

[A2UI](a2ui.md) goes on from here: the messages an agent sends, events, and a complete Lit example.
[`samples/a2ui/web`](https://github.com/yschimke/livery/tree/main/samples/a2ui) is a page you can run.

The page also serves the package's `dist/livery-web/` directory, with `.wasm` as `application/wasm`. When
you bundle, copy that directory beside the bundle. The
[package README](https://github.com/yschimke/livery/blob/main/web/a2ui/README.md#serving) has the details.

## 3. React and Angular

All three renderers share one session and behave the same.

| Renderer | Catalog | Peers to install |
| --- | --- | --- |
| Lit | `liveryCatalog` from `@yschimke/livery-a2ui` | none |
| React 18 or 19 | `liveryReactCatalog` from `@yschimke/livery-a2ui/react`, drawn with `A2uiSurface` | `@a2ui/react` 0.15 |
| Angular 21 | `liveryAngularCatalog` from `@yschimke/livery-a2ui/angular`, with `provideA2Ui({ catalogs: [catalog] })` and `SurfaceComponent` | `@a2ui/angular` 0.14 |

An Angular app also sets up A2UI's `provideMarkdownRenderer()` for the basic components.
`options.base` extends the renderer's own catalog, and `fallback` returns a Lit template, a React node,
or for Angular a DOM node or string.

## Size and theme

- **Width** is the element's, and it selects the design.
- **Height** is `--livery-a2ui-height` when the page sets it. Otherwise it is the content's measured height, at
  least the target's `minHeightDp`. A document that can't be measured (one that fills its height, or
  scrolls) uses the height it was authored at.
- **Colours**: each theme role comes from the first of these that is set: the agent's `createSurface` theme
  (`primary` only), `--livery-<role>`, A2UI's `--a2ui-color-<role>`, then Material 3's baseline.

## Choosing a player

The TypeScript player is the default. `player: 'cmp'` uses Compose Multiplatform's instead:

```ts
const { catalog } = await liveryCatalog(session, { catalogId, player: 'cmp' });
```

It downloads its own Wasm and fonts before the catalog is ready, and at most eight components on a page use it;
the rest use the TypeScript player. Serve `dist/livery-web-compose/` as well. The
[comparison](https://github.com/yschimke/livery/blob/main/docs/A2UI-CMP.md) has measured costs.

## Caching

A session keeps its catalog and templates in IndexedDB. The next visit draws from there at once and refreshes
in the background, and a refresh replaces the old catalog only when the new one has finished downloading. The
browser may clear this storage at any time.

- It needs a secure origin (HTTPS or localhost) and Web Locks. Set `persistentCache: false` to keep everything in
  memory instead.
- Changing the catalog URL or the trusted keys starts a new cache, so an unsigned development
  catalog is never reused by a signed session.
- Serving your page itself offline is up to your app.

## Contract queries and named documents

An agent can also name a document, or ask your server to decide ([the forms](a2ui.md#choosing-the-template)).
The agent's `template: {"query": {"offer": "summer"}}` sends only params to the app's endpoint:

```typescript
const session = await LiverySession.open({
  catalog: "https://catalog.example/main/",
  keys: [{ keyId: "app", publicKey: publicKeyBase64 }],
  decisionEndpoint: "https://app.example/v1/decisions/query",
  decisionContext: {
    platform: "web", locale: "en-GB", appVersion: 4, bucketingId: appScopedId,
  },
});
```

The installed automatic template draws while the query runs, then the decided template takes
its place if it can play and its data binds. A missing or invalid answer keeps the automatic
choice. The Lit, React and Angular components handle the background fetch; a custom host calls `fetchPending()`
when a render returns `pending`, then renders again. Named hashes never substitute another design.
A custom host reports an impression after drawing each new `presentationKey`, while using
`documentKey` to decide when to reload the player. A server decision can reuse the automatic
document and still receive its own impression.
A signed document's `url` must be on a host the catalog uses; its redirects, size, hash and signature are
checked.

## Deployment checklist

- [ ] The catalog on a host that sends CORS headers, signed, with its key in `keys`.
- [ ] `dist/livery-web/` served beside the bundle, `.wasm` as `application/wasm`.
- [ ] A `fallback`, and `onProblem` reported to the agent.
- [ ] `imageHosts` or an image proxy for remote images ([Images and fonts](../images-and-fonts.md)).
