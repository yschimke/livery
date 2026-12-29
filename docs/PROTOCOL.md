# Livery protocol, level 9

The rules every Livery client and publisher implements, whatever the language. The Kotlin types in
`livery-protocol` are the reference encoding; the files in [`conformance/`](../conformance) are the
reference behaviour, and every port must reproduce them (see [Conformance](#conformance)). "Must"
and "never" are requirements; anything else is advice.

## 1. Files

A **catalog channel** is a directory of files on any host:

| File | Content | Caching |
| --- | --- | --- |
| `manifest.json` | the index (§2) | revalidate: `ETag` / `If-None-Match` |
| `manifest.sig.json` | the detached signature over `manifest.json`'s exact bytes (§3) | with the manifest |
| `<blobBase><sha256>.rc` | a values-free Remote Compose document | immutable |
| `<assetBase><sha256>.<ext>` | an image or font (§6) | immutable |
| `<previewBase><sha256>.<ext>` | a picture of a design (§2.3) | immutable |

`blobBase`, `assetBase` and `previewBase` default to `blobs/`, `assets/` and `previews/`. Each is
an absolute URL or is resolved against the manifest's URL: a reference containing `://` is used as
it is; one starting with `/` replaces the path; anything else replaces the last path segment. A
GitHub release uses flat asset names, so its manifest sets all three to the release's download URL
(`https://github.com/<owner>/<repo>/releases/download/<tag>/`).

Every immutable file is named by the lowercase hex SHA-256 of its bytes. A client must check both
the size the manifest gives and the hash before using or caching it, and must treat a mismatch
as a failed download.

## 2. The manifest

UTF-8 JSON. Clients must ignore unknown keys; publishers may omit any key that has its default.

### 2.1 Top level

| Key | Type | Default | Meaning |
| --- | --- | --- | --- |
| `schema` | int | `1` | this document's version |
| `catalog` | string | — | stable catalog id; clients cache per catalog and channel |
| `channel` | string | `main` | `main`, `staging`, `pr-123`, …; a channel is a whole manifest |
| `serial` | int64 | — | strictly increasing per catalog and channel (§3.3) |
| `generatedAtEpochMs` | int64 | — | when it was built |
| `expiresAtEpochMs` | int64 | — | after this the manifest is stale (§3.3) |
| `ttlSeconds` | int64 | `3600` | how long a client may skip revalidation |
| `minClient` | int | `0` | the lowest protocol level that may use it; this document is level 9 |
| `blobBase`, `assetBase`, `previewBase` | string | see §1 | where files live |
| `contracts` | Contract[] | `[]` | §4 |
| `designs` | Design[] | `[]` | §2.3 |
| `templates` | TemplateEntry[] | `[]` | §2.2 |
| `assets` | AssetEntry[] | `[]` | §6 |
| `themes` | ThemePack[] | `[]` | named values pushed beside a template's own |
| `placements` | PlacementRule[] | `[]` | local decision rules (§8) |
| `asks` | AskRule[] | `[]` | placements the app's server may have something for (§8.4) |
| `experiments` | Experiment[] | `[]` | A/B tests over designs and placements (§8.1) |
| `imageProxy` | ImageProxy? | `null` | §6.2 |
| `provenance` | map<string,string> | `{}` | informational; clients never decide on it |

**Levels.** Level 1 is this document without §6 and the `assets`, `assetBase`, `imageProxy` and
`TemplateEntry.assets` / `fonts` fields. Level 2 added them. A level-1 client would ignore them and
hand out templates without their resources, so a publisher must set `minClient` to at least 2 for
a catalog in which any template lists `assets`. Level 3 added contract minors (`since`,
`requiresMinor`, and the query's `minor` in §5.1). A level-2 client ignores `requiresMinor`, as a
level-3 query without a `minor` does: an input its app doesn't fill draws the template's own
default, and an action it can't route does nothing. Whether that is acceptable is the publisher's
policy (§4.3): a strict catalog sets `minClient` to at least 3 when a template of a strict contract
has a `requiresMinor` above 0, so older clients keep what they had. Level 4 added experiments
(§8.1). A level-3 client ignores a placement rule's `arm` and would show an arm's rule to everyone,
so a publisher must set `minClient` to at least 4 for a catalog in which any placement rule has an
`arm`. Design arms need no level: a client that ignores them draws what the control arm does. Level
5 added secondary screens (§8.2): a level-4 client would drop every `present` tap and never show a
screen placement's rules, so a publisher must set `minClient` to at least 5 for a catalog with a
`present` action or a placement rule with a `presentation` or `screens`. Level 6 added designs
that aren't automatic (§2.3): a level-5 client would pick one like any other, so a publisher must
set `minClient` to at least 6 for a catalog with a design whose `automatic` is false. Level 7 added
`set` actions (§7.1): a level-6 client has no handler for the kind and would drop every one, so a
template's own controls would do nothing; a publisher must set `minClient` to at least 7 for a
catalog with a `set` action. Level 8 gates templates on risky features (§3.5, §5.1): a level-7
client ignores `features` and would play a template's shader wherever it plays the template, so a
publisher must set `minClient` to at least 8 for a catalog in which any template lists `features`.
Level 9 added design audiences (§2.3, §5.2): a level-8 client ignores `audience` and would pick a
design made for one audience for everyone, so a publisher must set `minClient` to at least 9 for a
catalog with a design whose `audience` isn't empty.
A client must
reject a manifest whose `minClient` is above its level and keep using what it had (§3.3).

### 2.2 Template entries and targets

A template entry is one document for one target: `sha256`, `bytes`, `designId`, `contract`
(`id@major`), `target`, `tags`, `previews`, `revoked`, `reads` (the named values it reads),
`emits` (the actions it may emit), `requiresMinor` (the lowest contract minor an app must implement
to play it, §4.3; 0 when absent), `assets` (hashes of the images and fonts it needs), `fonts`
(the families it names), `features` (the risky features its operations use, §3.5, read from the
document by the publisher, never from a sidecar) and `source` (a free-form string map of where the document came from, such
as `tool`, `design`, `revision` and `commit`, for tracing a version; clients never read it to
decide anything).

A target is `surface` (`in-app`, `launcher-widget`, `wear-widget`, `notification`, `wear-app`, `web`,
`desktop`, `tv`, `snapshot`, or an app's own), `rcApiLevel`, `profiles` (operation profiles the document stays
inside), `size` (inclusive dp ranges `minWidthDp`, `maxWidthDp`, `minHeightDp`, `maxHeightDp`; a
missing bound is unbounded), `theme` (`host`, or `baked:<mode>`) and `container` (a fixed host
container such as `wear:small`, or none).

### 2.3 Designs

A design is one look for one contract: `id`, `contract`, `title`, `description`, `author`,
`variant` (`default` if absent), `tags`, `previews`, `forkedFrom`, `revision`, `revoked`,
`install`, `automatic` (`true` if absent), `audience` (empty if absent) and `examples` (empty if
absent):

| `install` | A client downloads it | Automatic selection may pick it |
| --- | --- | --- |
| `Always` | on every refresh, for every target it serves | yes |
| `OnRequest` | only once the app or person installs it | only once installed |
| `OnDemand` | when a decision, feed item or slot first needs it | yes |

A design whose `automatic` is false is downloaded as its `install` says, but automatic selection
(§5.2) never picks it: it draws only when named (a chosen design, a decision) or picked by an
experiment arm (§8.1), as a season's design is. Design pickers don't offer it.

**Audiences.** `audience` lists who a design is made for; empty means everyone. Each entry is
`match`, a map from a fact name to a pattern, and `priority` (an int, 0 if absent). Facts describe
what a slot draws, in the app's own names (`device.model`), and arrive in the query (§5.1). An entry
matches when it names at least one fact and every fact it names is in the query's facts and fits
its pattern: both lowercased by Unicode's default mapping and compared as Unicode scalars (not
grapheme clusters), where `*` stands for any run of characters (none included) and every other
character is literal. A design's **audience rank** for a query is the best of its
matching entries, by `priority` and then by the number of facts in `match`; a design none of whose
entries match has no rank. The publisher chooses priorities to say which audiences are narrower (a
model over a brand); Livery gives facts and priorities no meaning of its own. A picker given facts
lists a design with an audience only when it has a rank.

**Examples.** `examples` names the contract examples (§4) a design is drawn with where people look
at it, such as a review's pictures: the data it was made for, as one conference's for a design with
that conference's audience. Empty means the contract's own first examples. A client never reads it:
it plays no part in selection or playback, and needs no `minClient`.

## 3. Signing and trust

### 3.1 Signature

`manifest.sig.json` is `{"alg": "Ed25519", "keyId": "<id>", "signature": "<base64>"}`. The
signature is Ed25519 (RFC 8032, pure, no pre-hash) over **the exact bytes of `manifest.json` as
served**: no canonicalisation, no re-encoding. `signature` is standard Base64 with padding (RFC
4648 §4). A publisher must not change `manifest.json` after signing it, and a host must serve
it byte for byte.

### 3.2 Verification

A client is configured with **trusted keys**: a `keyId`, the raw 32-byte Ed25519 public key, and
optionally **contract prefixes** the key may sign. A client must reject the manifest, and treat
it as a failed refresh, when any of these hold:

1. there is no signature (unless the client is in an explicit development mode that allows unsigned
   catalogs, which must never apply to production slots);
2. `alg` is not `Ed25519`;
3. `keyId` is not a trusted key;
4. `signature` is not valid Base64, or does not verify over the bytes received;
5. the manifest does not parse;
6. the key has contract prefixes and the manifest declares any global section (`imageProxy`,
   `themes`, `placements`, `asks`, `experiments`, or `projections`), or any `templates[].contract`,
   `designs[].contract`, or `contracts[]` (`id@major`) starts with none of them.

Rule 6 lets an app trust a partner's key for, say, `ads/` contracts only, while its own key signs
everything.

**The development key.** Livery publishes one key pair for development, key id
`livery-development`, public key `PT63XpujRrGmKje4SKqE0SIijfivy5L9sJVABYsiAiI=`, with its private
half in the `livery` CLI (`--dev-key`). It is an ordinary trusted key to the rules above; because
anyone can sign with it, a client that trusts it is in development mode and must not trust it for
production slots.

### 3.3 Freshness and rollback

- A client must reject a manifest whose `catalog` or `channel` does not match the cached or bundled
  manifest for that source, so a manifest from another catalog or channel cannot be replayed.
- A client must store the highest `serial` it accepted per catalog and channel, and reject a
  manifest with a lower one (at least the bundled manifest's `serial`, if one is bundled), so that
  a host cannot replay an old manifest to hide a revocation or downgrade a fresh install below its
  bundled catalog. An equal serial is the same release.
- A client must reject a freshly fetched manifest that is already expired (`expiresAtEpochMs > 0`
  and `now >= expiresAtEpochMs`).
- A client must reject a manifest whose `minClient` is above the level it implements.
- After `expiresAtEpochMs` a previously cached manifest is **stale**. A client may keep using it
  for a grace period (the reference client allows 30 days) and must report what it plays as stale.
  After the grace period it must stop using it for every kind of slot, including exact references
  (§5.3).
- `revoked` on a design or template entry withdraws it at once, matched by `(id, contract)` for
  designs and `(designId, contract, sha256)` for templates so a scoped key cannot revoke another
  publisher's entries.

### 3.4 Template signatures

A document can arrive with a message (an A2UI `template`, docs/A2UI.md) rather than through a
catalog. Signing a manifest doesn't cover it, so it carries its own signature: `{"alg": "Ed25519",
"keyId", "signature"}` as in §3.1, over the UTF-8 bytes of `livery-template:<contract>:<sha256>`,
where `<contract>` is `id@major` and `<sha256>` the lowercase hex hash of the document. The hash
binds the bytes and the contract binds what they may play as. A client verifies it with its trusted
keys and must reject it when `alg` is not `Ed25519`, `keyId` is not trusted, `signature` is not
valid Base64 or doesn't verify, or the key has contract prefixes and the contract starts with none
of them (§3.2 rule 6). `livery sign-template` makes one.

### 3.5 Documents sent with a message

A client must decide whether such a document plays before playing it, and play it exactly or not
at all (§5.3): it never substitutes a catalog template, and never keeps the bytes for another slot.
It must refuse, and report why, a document:

1. over its size limit: the app's for signed documents, the unsigned policy's for unsigned ones;
2. whose signature fails §3.4, or, unsigned, unless the app has an **unsigned-document policy**
   that names a prefix of its contract (off unless the app sets one);
3. that doesn't decode, reads a named value its contract can't produce or as another type (§4.2),
   or emits an action its contract doesn't declare;
4. that uses a **risky feature** the app doesn't allow for it.

A risky feature is something a document can do beyond drawing its contract's data and sending its
contract's actions: `shaders` (runtime shaders), `haptics`, `sound`, `particles` (particle
systems), `embedded-images` (image bytes in the document, which §6's rules never see),
`embedded-fonts` (font bytes in the document) and `wake` (scheduling its own redraws). A client
reads them from the document's operations, never from anything sent beside it. A **signed**
document may use only the features the app opted into for signed documents, none by default. An
**unsigned** document may use none, whatever the app opts into, and may emit an `open-url` or
`present` action only if the unsigned policy names that kind.

A client that can't decode documents must refuse every unsigned one, and every signed one unless
its app allows every risky feature.

A catalog template is held to the same features through selection: the publisher records the ones
its document uses in its entry's `features`, and it is eligible only for a player that allows each
(§5.1). A signed catalog may therefore ship a shader design, and it draws only in apps, and only on
surfaces, that opted into `shaders`; everywhere else selection picks another design.

## 4. Contracts and data

A contract is `id`, `major`, `minor`, `inputs` (name → `InputSpec`), `lists` (name → `ListSpec`),
`actions` (name → `ActionSpec`), `examples` (name → dataset) and `dataSource` (`App`, `Decision` or
`Feed`). Templates bind `id@major`; a later minor may only add optional inputs, lists and actions
(§4.3).

`InputSpec`: `type` (`string`, `int`, `long`, `float`, `bool`, `color`, `image`), `required`,
`default`, `maxLength`, `min`, `max`, `role`, `description`, `since`. `ListSpec`: `item` (field →
`InputSpec`), `max`, `description`, `since`. `ActionSpec`: `kind`, `args`, `description`, `since`,
`placement` (a `present`'s, §8.2) and `input` (a `set`'s, §7.1).
`since` is the contract minor that added the input, list or action; 0 when absent.

### 4.1 Binding a dataset

A dataset is a JSON object. Binding it to a contract produces flat named values or a list of
problems; it must refuse rather than drop:

- a key that is neither an input nor a list is a problem;
- for each input: a missing or `null` value takes `default`; still missing and `required` is a
  problem; otherwise the value must have the input's type, where `int`, `long`, `float` and
  `bool` reject JSON strings, `int` and `long` take any JSON number with a whole-number value
  (`3`, `3.0` and `3e0` alike; beyond 2^53 only an integer literal), `int` must fit 32 bits, `string` must respect `maxLength`, numbers
  must respect `min` and `max`, `color` is `#RRGGBB` (opaque) or `#AARRGGBB`, and `image` is an
  image reference (§6.1);
- a list must be a JSON array of objects, at most `max` long; it binds `<list>.count` (int, the
  number bound) and `<list>.<i>.<field>` for `i` from 0, with each field checked as an input; an
  unknown field in an item is a problem.

The binding result is the same everywhere data enters: on the device, in the publisher (examples
and placement payloads), on a decision server, and in agent tools.

### 4.2 Named values in the document

A template reads its data as Remote Compose named values in the `USER` domain, under the flattened
names above. Theme roles are `theme.<role>`: Material 3 colour roles (`theme.primary`, `theme.surface`,
…), rounded-corner shape sizes in dp (`theme.shape.extraSmall` through `theme.shape.extraLarge`,
floats), and typography font family names (`theme.font.display` and `theme.font.body`, strings,
naming either a catalog font asset family or a built-in family such as `sans-serif`, `serif`, or
`monospace`). A publisher must refuse a template whose `reads` names a value its contract cannot
produce, and a theme pack that names anything but theme roles (it themes a design or host; it never
sets a contract's data) or whose `mode` is not `light` or `dark`.

The publisher rejects theme asset hashes that do not identify catalog fonts. When a replacement
catalog references a missing asset, its prefetch is incomplete and the previous downloaded catalog
remains active, subject to withdrawals.

A `ThemePack` may also carry `fonts` (font family names), `assets` (hashes of catalog font assets
resolved by the publisher from `fonts` and `theme.font.*` values, prefetched and retained alongside
templates), `group` (shared identifier pairing `light` and `dark` packs under one logical theme),
`audience` (matched against facts as in §2.3), and `automatic` (`true` if absent; `false` for
seasonal or experiment-only themes). All of these fields are additive with defaults and do not raise
`minClient`: older clients ignore them and keep their usual theme.

### 4.3 Evolution

Within one major, a contract changes only in ways every template and data producer of that major
survives. A new minor may:

- add an optional input, list, list field, action or action argument, with `since` set to the new
  minor;
- loosen a limit (raise `maxLength` or a list's `max`, widen `min`/`max`), when every template still
  draws at the new limit;
- change descriptions, examples and defaults.

Anything else needs a new major: removing an input, list, field, action or action argument;
changing a type, an action's `kind` or a `set`'s `input`; adding a required input or argument, or making an optional
one required; and tightening a limit, since producers (an action's arguments are produced by
templates) already send values the old limit allowed. A publisher must
refuse a catalog that holds two versions of one major whose difference is not a minor change, or an
input, list or action whose `since` is above its contract's `minor`, or whose `since` is above 0
while it is `required`.

A template's `requiresMinor` is the highest `since` among the inputs, list fields and actions it
`reads` and `emits` (a list value takes the higher of its list's and its field's; theme roles count
as 0). An optional input or list field with a `default` counts as 0: an app that doesn't fill it
binds the default (clients bind with the catalog's contract), so a design can start reading a new
flag without leaving older apps behind, as long as the default keeps what they drew before. The
publisher computes it, so a template that reads a newer input without a default never reaches an
app that doesn't fill it, and one that emits a newer action never reaches an app that can't route it.

Clients below level 3 don't filter by minor (§2.1). A publisher decides, per catalog and per
contract, whether that is acceptable: **lenient** (the default) leaves `minClient` as it is, and
**strict** raises it to 3 when any template of the contract has a `requiresMinor` above 0, so a
pre-minor client refuses the manifest and keeps the templates it had.

## 5. Selection

### 5.1 Eligibility

A template entry is eligible for a query (contract, player capabilities, optional width and height
in dp, optional design, variant, theme and tags, and optionally the contract `minor` the app
implements, and the facts of what the slot draws) when all of these hold: its contract equals the query's; its design exists, is not
revoked and has that contract; the entry is not revoked; with a `minor` in the query, its
`requiresMinor` is at most that minor; its
`bytes` fit the player's budget; the player allows every risky feature in its `features` (the
player's `features`, none by default); its `rcApiLevel` is at most the player's; the player supports
every profile it lists; the surfaces are equal; the containers are equal; the size range covers
the requested width and height where given; for a `host` theme the player accepts `host`, and for
a baked theme it equals the requested theme, or, with none requested, is one the player accepts;
and every requested tag equals the entry's or its design's.

### 5.2 Choosing

Among eligible entries, the best is the one with the highest `rcApiLevel`, then the one whose
theme equals the requested theme, then the smallest size range (`(maxW − minW) × (maxH − minH)`,
with a missing minimum taken as 0 and a missing maximum as 100000), then the lowest `sha256`. A
query picks:

1. the best entry of the requested design, if any; else
2. among **automatic** designs, those whose `automatic` isn't false and that are `Always` or
   installed, with a non-empty `audience`, those with the highest audience rank for the query's
   facts (§2.3): the best entry of the requested variant, then of `default`, then of any; else
3. among automatic designs with an empty `audience`, the best entry of the requested variant,
   then of `default`, then of any.

A design with an audience the facts don't match is never picked automatically, though it still
plays when requested (step 1).

A client must choose only among entries whose blob and assets it has on disk when it draws
without the network. A design that is requested but not available falls back to the automatic
choice, never to nothing.

### 5.3 Exact references

Decisions and feed items name a template by `designId` or by `sha256`. An exact `sha256`
reference must pass §5.1 and must be played exactly or not at all: a client must never substitute
another template for it, whether because it is missing, ineligible, revoked or not downloadable. A
decision must draw only in the template it names.

An exact hash may also resolve from the app's bundled catalog when no downloaded manifest is
usable. The bundled entry must pass the same eligibility gate, match any requested design id,
and have its document and all declared assets present. Accepted revocations still apply after
the downloaded catalog expires. Missing or incompatible exact hashes
never substitute another template.

### 5.4 Most specific first

A slot may ask with an ordered list of queries for one contract, most specific first (tagged for
one item, then its group, then none). The first query that has a template decides, chosen by §5.2
for that query; the downloaded catalog answers every query before the bundled one is asked. With
an experiment arm (§8.1), the arm applies within the deciding query; when no query has a template
automatic selection may pick, the last query is planned on its own, so an arm's design that only an
arm may pick (`automatic: false`) still draws as it would for that query alone. A design tagged for one item
should have a variant of its own, so the plain query's `default` design still wins for every other
item.

## 6. Resources

### 6.1 Image references

An image value (in a dataset, or a URL a document draws) has one of three forms, and any other is
invalid:

| Form | Meaning |
| --- | --- |
| `asset:<64 hex>` | a catalog image asset, verified like a blob |
| `https://…` | a remote image, fetched only as §6.2 allows |
| `app:<key>` | an image the app supplies itself (an avatar, an entity picture) |

`http:`, `data:`, `file:` and everything else is refused by binding. A document draws a data-bound
image from the URL `livery:value/<input>`, which the client resolves to that input's current value.
The bitmap's declared width and height are the most pixels the template draws it at, or 1 × 1 when it
doesn't say. A client may keep a smaller copy of the picture, with both sides at least the declared
size; at 1 × 1 it keeps the picture as it is.

### 6.2 Remote images and the proxy

A document never fetches anything itself. A client fetches a remote image:

- through `imageProxy`, when the manifest has one: `urlTemplate` with `{url}` replaced by the
  source URL percent-encoded (RFC 3986, everything but `A–Z a–z 0–9 - . _ ~`), `{width}` and
  `{height}` by the slot's size in pixels clamped to 1…`maxWidthPx` / `maxHeightPx`, and
  `{format}` by the first of `formats`. When `sourceHosts` is not empty, the source host must equal
  one or be a subdomain of one, or the image is not fetched;
- otherwise, directly, only when its host equals or is a subdomain of a host the app allowlists.

The host is the URL's real authority host: the authority runs from after `https://` to the first
`/`, `?`, `#` or `\`; a URL whose authority holds user information (`a@b`, which reaches `b`) or
which uses a backslash there is refused outright; the port is dropped, the host is compared in
lowercase, and an IPv6 literal keeps its brackets.

Redirects are held to the same rule, before they are followed: a proxied fetch may only be
redirected within the proxy's own host, and a direct fetch only to an allowlisted host. A client
must never contact a refused destination, so it follows redirects itself and checks each hop;
checking the final URL is too late.

The proxy is the one image host the device trusts: it resizes for the slot, normalises the format
and strips cookies and tracking.

### 6.3 Asset entries and fonts

An asset entry is `sha256`, `bytes`, `mime`, `kind` (`image` or `font`), `name` (an image's name),
`font` (`family`, `weight` default 400, `italic` default false) and `license` (SPDX id, required for
fonts). A client must download a template's `assets` with it and must not hand a template out
until all of them are on disk. A template's `fonts` names families; each is a catalog font asset,
`google:<family>` (a downloadable font the app may opt into) or `system:<family>`. A player asks for
a face; the client answers with the exact face, else the nearest weight of the same style in the
family, else the player's fallback.

## 7. Actions

A template emits a Remote Compose **host named action** whose name is a contract action and whose
value is either nothing, a JSON object whose values are all strings (the arguments), a single text
value or number (passed as the argument `value`). Anything else is not an action. A client must
drop, and report, an action its contract doesn't declare, one whose kind has no handler, and an
`open-url` whose `url` is not allowlisted. Built-in kinds: `open-url`, `navigate`, `dismiss`,
`track`, `refresh`, `present` (opens the screen placement its `placement` names, §8.2), `set`
(changes the input its `input` names, §7.1); anything else is the app's (`app:<kind>`). A publisher
must refuse a `present` action without a `placement`, and a `placement` on any other kind.

An action's `args` declare its arguments, each a `string`, `int`, `long`, `float` or `bool` with
the input checks it carries (`required`, `maxLength`, `min`, `max`); a catalog declaring another type
is refused. A client checks them in name order before routing: a required argument missing, or a
declared one that isn't of its type or is out of its range, drops and reports the action. The
action's event carries only the declared arguments that were given (`args`); one the contract
doesn't declare still reaches the app's handler, but never an event, so an analytics pipeline only
ever sees what the contract names.

A `track` action needs no handler: the client records its `Action` event and does nothing else (a
handler an app registers for `track` still runs). It reports an interaction that changes only the
template's own state, combined with that change in one tap (`combinedAction(valueChange(…),
hostAction(…))`).

### 7.1 Writing an input back: `set`

A `set` action says the person changed one of the template's inputs, from the template's own
control (a toggle, a stepper, a slider), to the action's `value`. Its `input` names that input: one
of the contract's own `inputs` (not a list field), of a type an action can carry (`string`, `int`,
`long`, `float`, `bool`), and not a theme role. It declares no `args`: its one argument is `value`,
required and checked as that input is checked by binding (§4.1: type, `min`, `max`, `maxLength`). A
`bool` input also takes `1` and `0`, which is how a document's boolean reaches the host, and the
client passes it on as `true` or `false`. A publisher must refuse a `set` without an `input`, one
whose `input` breaks these rules or that declares `args`, and an `input` on any other kind.

A `set`'s text value is its `value` exactly as sent, never read as an arguments object: an empty
string, spaces, or text that starts with `{` are values a person can type. The document computes
`value` when tapped, so it needs no state of its own: a stepper's `+` sends
`quantity + 1`. The host writes the value back to wherever the input's value comes from (the app's
model, an A2UI data-model path) and the new value comes back into the document as the input, so
the document and its source can't disagree. A value the input doesn't allow (a step past `max`) is
dropped and reported like any action that fails its check, and nothing is written. Like any action,
a `set` goes to a handler for its kind; the client checks it first, its `Action` event carries
`value`, and an app with nothing to write back registers no `set` handler, which drops and reports
it (§7).

A host that dispatches only numeric host actions (a launcher widget's `RemoteViews` player) gets
the template's named actions rewritten when it is instantiated: each becomes the numeric action
whose id rc-players' `RcWidgetActionIds.register` gives the action's name, with the action's text
value, if any, as its metadata. The player evaluates that metadata when tapped and delivers it with
the tap, so the arguments arrive as above. Numeric values are dropped on such a host.

A host that runs only `SendPendingIntent` (a Glance Wear widget) gets each distinct tap (action and
constant arguments) rewritten to send its own `PendingIntent` index, in order of first appearance;
the host app supplies the `PendingIntent` for each. A `PendingIntent` is fixed when the widget is
published, so a tap whose value is not a constant text (or nothing) can't be carried there: it is
left unrewritten, which the host ignores.

## 8. Decisions, feeds and events

- A **decision** names a template (`designId` or `sha256`), carries the data, a TTL, tracking URLs
  and experiment arms.
- A **placement rule** is a local decision: schedule (`startEpochMs` inclusive, `endEpochMs`
  exclusive), conditions (platform, locale prefix, app version, segments), a sticky rollout, an
  experiment `arm` (§8.1) and a frequency cap. The highest priority eligible rule wins, ties to the
  lexically lower `id`. The rollout bucket is FNV-1a 32 of the UTF-8 bytes of
  `<experiment>:<bucketing id>`, unsigned, modulo 10000; the rule applies when the bucket is in
  `[fromBasisPoints, toBasisPoints)`. A rule with an `arm` applies only while that experiment runs
  for the user and assigns them that arm; its decision's `experiments` names it.
- A **frequency cap** counts the rule's impressions on the device. A client may share them between
  a user's devices, but decisions must read only what is on the device: a shared count arrives by
  a background sync, never while a slot decides.
- A **feed page** is `feed`, `items` (each an `id`, a template reference, data and tracking),
  `next` and `ttlSeconds`.
- **Events** are `Impression` (first frame drawn), `Viewable` (at least half on screen for one
  unbroken second), `Action` (with its declared `args`, §7), `Dismiss`, `Fallback`, `Error`,
  `Exposure` (§8.1) and `Leave` (the template left the screen, or its slot showed another item;
  `durationMs` is the time it was at least half on screen since it appeared), with the placement,
  decision, feed item, design and blob they concern, and `experiments`: the arm of every experiment
  that shaped what drew. A host that is only handed a document and never reports drawing it (a
  launcher or Wear widget) emits no `Impression`, `Viewable` or `Leave`: publishing is not drawing.
  Its taps are `Action` events like any other.

### 8.1 Experiments

An experiment is `id` (lowercase letters, digits and `_`, starting with a letter, at most 20, so it
names analytics parameters and remote configuration keys unchanged and two experiments never share
one), `arms` (each an `id`, a `weight`, default 1, `designs`: contract `id@major` → design id,
`variants`: contract `id@major` → design variant name, and optional `theme`: theme pack `id` or
`group` for the host app's theme), a schedule (`startEpochMs` inclusive, `endEpochMs` exclusive),
`conditions` as for placement rules, and `allocationBasisPoints` (default 10000).

It **runs** for a user within its schedule when the conditions match. Local assignment enrols the
user when the bucket of `<id>:<bucketing id>` (as above) is below `allocationBasisPoints`, in the
first arm (arms with weight 0 skipped) whose cumulative weight is above `a × totalWeight / 10000`
(integer arithmetic), where `a` is the bucket of `<id>#arm:<bucketing id>`. The two buckets are
independent, so raising the allocation only adds users and an enrolled user keeps their arm. A
client may take the arm from another assigner instead (a remote configuration service); an arm id
the experiment doesn't list counts as no answer.

A slot of a contract that names no design takes its design arm from the experiments with an arm
that names a design or variant for that contract: the first of them, in manifest order, that is
running, not locally opted out by the user, and gives the user an arm. Experiments that name
neither for the contract don't touch the slot. With an arm that names a design, the slot draws that
design, when it has a template for the slot and automatic selection may pick it (the design is
`Always` or installed, §5.2: an arm never draws a skin nobody installed); otherwise it selects as
usual and carries no arm. With an arm that names a variant, selection runs as in §5.2 with that
`variant` requested, allowing non-automatic (`automatic: false`) designs of that variant to
participate alongside automatic ones while preserving `audience` priority: a targeted audience's
`default` design still beats a general design of the requested variant, and if the chosen design
does not have the requested variant the slot draws it without carrying the arm. Older clients that
do not read `variants` ignore the unknown key and keep drawing their usual automatic design
(provided seasonal designs set `automatic: false`, which requires level 6), so `variants` does not
raise `minClient`. With an arm that names neither (a control), it selects as usual and carries the
arm, so the control group is exposed the same way as the others. The first
time a template an arm chose draws (its `Impression`, whether the arm picked its design or a rule
for the arm decided it), the client emits one `Exposure` event for that experiment and arm. Planning
is not exposure, and a host that reports no impressions reports exposure when it knows the user saw
the template. Exposure, not assignment, is what an analysis counts.

### 8.2 Secondary screens

A **screen placement** is one the app shows as a secondary screen, not in a slot. The app declares
each: its contract, the presentations it allows and its default. A presentation is `dialog`
(centred over a scrim, at the template's size), `sheet` (along the bottom, full width) or
`fullscreen`; `inline` is a slot's, never a screen's. A decision or placement rule for a screen
placement may ask for one (`presentation`, `inline` meaning none asked); the client uses the
placement's default when none is asked, and refuses, reporting a `Fallback`, one the app doesn't
allow, so a catalog or server can never show a full screen where the app allows only a sheet. A
screen's template is built for its presentation: its target's container is `screen:dialog`,
`screen:sheet` or `screen:fullscreen`, and a publisher must refuse such a template whose contract
declares no `dismiss` action, so every screen can be closed from itself.

A screen opens two ways, both on the device and never waiting on the network (it draws from what
is downloaded, or not at all, reporting a `Fallback`; a client may then download it for next time):

- **The app's moment** (an interstitial): the app asks whether a screen placement has something to
  show now. Its rules decide, with their schedule, conditions, arms and frequency cap; a rule's
  decision counts as an impression for its cap when it shows. Nothing shows while a screen is
  already showing.
- **A `present` action** (§7): its `placement` names the screen placement it opens. Its data comes,
  in order, from the opening decision's `screens` entry for that action (`template`, `data`,
  `presentation`), which becomes the screen's decision with `decisionId`
  `<opening decisionId>><action>` and the opener's tracking and experiments; from the app's own
  data for the placement and the action's declared arguments; or from the placement's rules.

Depth: a screen opened by the app or from a slot is at depth 1; a screen at depth 1 may open one at
depth 2; a screen at depth 2 can't open another (the `present` is dropped and reported as a
`Fallback`). Closing a screen closes the one it opened. Each close is a `Dismiss` with `detail`
`action` (the template's `dismiss`), `system` (back, a swipe, a scrim tap) or `replaced`; a
template's `dismiss` in a screen closes that screen, and in a slot is the app's. A screen is a
slot otherwise: `Impression`, `Viewable`, `Action` and `Leave` as §8.

The host writes `livery.inset.top`, `livery.inset.bottom`, `livery.inset.start` and
`livery.inset.end` (floats, dp) into a screen's template, the safe-area insets of the window it
draws in; a contract needn't declare them, and a template may read them.

### 8.3 Contract decision requests

A client may request a decision for a contract without a placement. The app configures the full
HTTPS endpoint (recommended path: `/v1/decisions/query`). It accepts `POST` with
`Content-Type: application/json` and a `DecisionRequest`:

```json
{
  "query": {
    "contract": "promo/banner@1",
    "caps": {"surface": "in-app", "maxRcApiLevel": 7, "profiles": ["androidx"]},
    "widthDp": 360,
    "theme": "dark",
    "minor": 1
  },
  "params": {"offer": "summer"},
  "context": {
    "nowEpochMs": 1000,
    "platform": "web",
    "locale": "en-GB",
    "appVersion": 4,
    "bucketingId": "app-scoped"
  }
}
```

`query` is the device's `TemplateQuery`; its optional fields and defaults are the same as §5.
`context` is supplied by the app, with optional `segments` (default empty) and `nowEpochMs`
(default 0, replaced with the current time before sending). Only `params` comes from the agent:
for A2UI `template: {"query": {...}}`, the inner object is `params`. A key such as `url` in params
is opaque data, never a destination. Clients must not follow endpoint redirects. The app owns
endpoint authentication and the server's selection logic; Livery does not run a server.

A `200` response is the normal §8 `Decision`, including `placement`, `decisionId`, `template` and
`data`. `204` means no decision. Other statuses, malformed or oversized answers mean no decision;
the reference HTTP adapter caps the response at 256 KiB. Unknown response fields are ignored.
The response's template must fit the requested contract, capabilities, size and minor. A supplied
`template.contract` that differs from `query.contract` is refused. Decisions with a nonpositive
TTL are not used.

A render must not await this request or a template download. A2UI draws the installed automatic
design with its resolved component data while fetching. After the answer and document arrive,
`SlotPlanner.forDecision` validates the server's data and exact choice; if either fails, the
component keeps the automatic design and its original data. Host theme inputs override server
values for those roles. Cached answers expire after their TTL (the adapters cap retention at one
day); a subsequent render requests a fresh answer. No-answer results may be retained for 30 seconds.
A changed request or app context must not display an earlier request's answer.

When the host knows the A2UI component identity, `a2ui:<surfaceId>/<componentId>` is the event
`decisionId`, including planner errors and fallbacks. The original server decision remains in the
render plan, with its placement, tracking and experiments. A host without that identity uses the
server decision id. The Kotlin `Decider` query overload defaults to no answer, preserving existing
placement implementations. This is an additive request API; manifest schema and `minClient` do
not change.

### 8.4 Asks

Most screens have a place where something may show but usually doesn't. An **ask** (`asks` in the
manifest) says where and when the app's server may have something, so a client knows from what it
downloaded ahead whether a slot is empty, filled or worth a request. It is `id`, `placement`,
`priority`, a schedule, `conditions`, `rollout` and `arm`, as a placement rule has, and:

| Key | Default | Meaning |
| --- | --- | --- |
| `frequency` | none | how often anything this ask brought may show |
| `answerFrequency` | none | how often each answer, by its id, may show |
| `ttlSeconds` | `300` | how long an answer holds before the client asks again; "nothing" is an answer |
| `everySeconds` | none | while an answer is on screen, how often to ask again |

For a placement, take the winning eligible placement rule (§8) and the winning eligible ask, chosen
the same way. The slot is:

- **maybe**, when there is an ask and no rule, or its priority is above the rule's. The rule's
  decision, if any, is for when the server has nothing or doesn't answer;
- **always**, when there is a rule otherwise: its decision shows, and nothing is asked;
- **no**, with neither: nothing shows and nothing is asked.

This is worked out on the device and must not wait for the network, and again when a rule, an ask
or an experiment starts or ends, or someone signs in or out, while the slot is on screen. For a *maybe* the client asks
the app's server, in the app's own way, with the placement, the app's parameters for it (the session
the screen is about) and the decision context. The server answers with nothing, or an **answer**: an
`id`, a `kind`, a JSON object `value` and a `revision` that grows with each change to that id. The
client projects `kind` and `value` (§9) and draws the design chosen for the dataset, with `id` as its
`decisionId` and the ask's placement on its events. A kind the catalog can't draw takes no room.

A client must not ask again while an answer holds, except by `everySeconds` while a card is on
screen, and never more often than every two seconds. Asks made while the app isn't in view must
stop. When the server doesn't answer, a client waits longer before each new try, and an answer on
screen stays. An answer older than its `ttlSeconds` must not be drawn anew. Answers may be one
person's: a client must forget them when that person signs out.

**Counting.** A cap says whether something may start to show. It never takes what is on screen
away; a card that starts to show later, once the last has left, is checked again. Impressions count under `ask:<id>` for `frequency` and `ask:<id>:<answer id>` for
`answerFrequency`; a rule's count under its own id. A client may count an impression soon after the
same thing left the screen (a scroll, a rotation) as the same showing.

`asks` needs no level: a client that ignores it shows what the placement rules say, and never asks.
A publisher must refuse an ask with a `ttlSeconds` below 1, an `everySeconds` below 2, a cap that
allows nothing, or an unknown arm. Like placement rules, asks may not be signed by a key limited to
some contracts (§3.2).

## 9. Projections

A projection says how a value an app hands over raw becomes a contract's dataset, so a catalog can
draw kinds of data an app was released without. It is `id`, `kind`, `contract` (`id@major`),
`when` (a CEL expression, optional), `inputs` (input name → CEL), `lists` (list name → CEL),
`facts` (fact name → CEL), `priority` (an int, 0 if absent), `examples` (name → `value` and
`context`) and `revoked`. The expressions are in Livery's subset of CEL
([PROJECTIONS.md](PROJECTIONS.md)) and read two variables: `value`, the raw value, and `context`,
a JSON object the app supplies beside it.

An app asks with a `kind`, a `value` and a `context`. The candidates are the manifest's
projections whose `kind` equals the request's exactly, that aren't revoked and whose `contract`
the manifest has, by `priority` descending and then `id`. For each in turn:

1. `when`, when present, must give `true`; `false` or `optional.none()` skips the projection, and
   anything else (an error, another type) fails it.
2. Each input's expression gives its value; `optional.none()` leaves the input out of the dataset.
   Each list's expression must give a list, and each fact's a string. Any error fails the
   projection.
3. The dataset is bound to the contract (§4.1). Problems fail the projection.

The first projection that neither skips nor fails answers, with its contract, its dataset and its
facts; the app selects a template for them as for any dataset (§5), passing the facts with its
own. With none, the app draws its own fallback. A failure is reported, never drawn.

A publisher must refuse a projection whose contract the catalog lacks, that names an input or
list its contract doesn't have, that names a theme role (`theme.*`: the host's), whose
expressions don't compile, or whose examples don't all project and bind. Projections need no
level: a client that ignores them draws what it did before.

## Conformance

`conformance/` holds inputs and the reference answers:

| File | Checks |
| --- | --- |
| `decision-request.json` | §8.3: request wire shape, shared by Kotlin and Swift |
| `exact-bundled.json` | §5.3: exact hashes in the bundled catalog, including unavailable and incompatible requests |
| `selection.json` | §5: a manifest and queries (with installed designs and the player's allowed `features`), and the `sha256` chosen or `null` |
| `binding.json` | §4.1: a contract and datasets, and the bindings or the sorted names of the problems |
| `resources.json` | §1 URL resolution, §6.1 image references, §6.2 proxied and direct URLs |
| `signing.json` | §3.2: manifests, signatures and trusted keys, and `accepted` or `rejected` |
| `template-signing.json` | §3.4: template signatures, by the same test key: `accepted`, or `rejected` with the reason |
| `experiments.json` | §8.1: experiments and users (bucketing id, time, segments), and the arm or `null` |
| `actions.json` | §7, §7.1: a contract's actions (`set`s among them) and emitted arguments, and the arguments its event carries or why it is dropped |
| `optional-slots.json` | §8.4: rules, asks and impressions, and whether the slot is `no`, `always` or `maybe`, with the ask and the decision |
| `screens.json` | §8.2: screen placements, a requested presentation and depth, and the presentation used or why the screen is refused |
| `design-arms.json` | §8.1: experiments with design arms, and per contract and user the design arm (experiment, arm, design or none) or `null` |
| `missing-theme-asset.json` | §4.2: retain the previous catalog when a replacement references a missing font asset |
| `themes.json` | §4.2: theme pack resolution across mode, named id/group tie-breaking, audience priority, and automatic filtering |
| `cel.json` | §9: Livery's CEL subset: expressions over one `value` and `context`, and the result, `none`, an error, or a refusal to compile. Written by hand from CEL's definition, not generated; `livery-projection` runs it |

The Kotlin client writes them (`./gradlew :livery-client:jvmTest -Plivery.conformance.update=true`)
and fails when its answers drift from them; every other implementation must run them in its own
tests. `signing.json` carries its private key so the cases can be regenerated. It is a test key and
signs nothing real.

When replacing a cached catalog, refresh keeps the previous manifest active until its required
replacement templates and assets finish downloading. Failed downloads keep the playable cache;
the accepted serial watermark is still persisted immediately so rollback protection survives a
failure or interruption. Kotlin and Swift use the same activation order.

A pending replacement bypasses the previous catalog’s freshness TTL after failure backoff expires.
Browser sessions sharing persistent state serialize the complete refresh with an origin-wide Web Lock,
so a stale response cannot lower the persisted accepted serial or replace a newer catalog.

Verified design and template revocations apply immediately to the active snapshot and bundled
fallback, before replacement downloads. These withdrawals persist across failed downloads,
restarts and expiry of the previous catalog; unrelated playable content remains available.
Accepted withdrawals are stored independently of the active snapshot, including revoked hashes
and design IDs present only in the bundled catalog.
