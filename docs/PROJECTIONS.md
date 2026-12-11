# Projections: drawing data an app has never seen

An app draws a Livery template by handing it data that fits a contract. That works for data the
app already knows how to shape. It doesn't help an app that was released before the data existed:
a new kind of embed on a social network, a record type from another app on the same protocol, an
API object added last month. The app has nowhere to put the data, so it draws nothing, or a plain
link.

A **projection** closes that gap from the catalog. The app hands Livery the value raw, with a
**kind** (its own word for what the value is), and the catalog says, in [CEL](https://cel.dev)
expressions, how that kind becomes a contract's dataset. The dataset then goes through
`ContractBinder` and `TemplateSelector` like any other, so a projection can make a card *say*
something new, never *do* something the contract and the app didn't already allow.

```
app: kind "fyi.example.blog.entry", value {…raw JSON…}, context {author: …}
      │
      ▼  manifest.projections (signed, with the catalog)
Projector ── `when` guard ── inputs/lists/facts in CEL ──► dataset + facts
      │
      ▼
ContractBinder.bind(contract, dataset) ──► TemplateSelector (facts pick the design) ──► player
```

This is the plain meaning of "projection" here. It isn't `livery-a2ui`'s projection, which goes the
other way: a contract as an A2UI component.

## A projection

`projections/<any>.json` in a catalog source tree, signed into `manifest.json`'s `projections`
(PROTOCOL.md §9):

```json
{
  "id": "blog-entry-banner",
  "kind": "fyi.example.blog.entry",
  "contract": "promo/banner@1",
  "when": "value.?visibility.orValue('public') == 'public'",
  "inputs": {
    "headline": "value.title.truncate(40)",
    "body": "value.?summary.orValue('A post by @' + context.author).truncate(120)",
    "cta": "'Read'",
    "hero": "value.?cover"
  },
  "lists": {},
  "facts": { "record.kind": "'blog'" },
  "examples": {
    "full": { "value": { "title": "…", "summary": "…", "cover": "https://…" }, "context": { "author": "alice.example" } }
  }
}
```

- **`kind`** is matched exactly. Livery gives it no meaning: an AT Protocol collection NSID, a
  `$type`, an API's object type.
- **`value`** is the raw value and **`context`** is a JSON object the app adds beside it (who
  posted it, the link it came from). Those are the only two names an expression can read.
- **`when`** is a guard. When it is false, or `optional.none()`, the projection doesn't apply.
- **`inputs`** maps contract inputs to expressions, and **`lists`** maps contract lists to
  expressions that give a list of maps. A result of `optional.none()` leaves the input unset, so
  its default applies. Theme roles (`theme.*`) are the host's and can't be projected.
- **`facts`** are string facts for design selection: a design's `audience` can match them, so a
  catalog can ship a design for one kind of record on a contract the app already has.
- **`priority`** orders projections of one kind: the highest that applies and binds wins, then the
  lowest `id`. A projection that applies but fails (an error, or data that doesn't bind) falls
  through to the next one. With none left, the app draws its own fallback, never nothing.
- **`examples`** are checked by the publisher: each one must project and bind, or the catalog isn't
  built. So whatever reaches an app has been through the gate once already.

In Kotlin, `livery-projection`:

```kotlin
val projector = Projector()                       // keep one: it caches compiled expressions
when (val r = projector.project(manifest, kind = record.collection, value = record.value, context = ctx)) {
  is ProjectionResult.Ok -> {
    // r.projected.contract, .data (the dataset), .bindings, .facts: hand these to a slot.
  }
  is ProjectionResult.None -> { /* draw the app's own card; r.problems says why, for logs */ }
}
```

## A fallback, never an override

A projection is for what the app can't draw itself. An app that knows a kind keeps its own code for
it, and asks the `Projector` only about kinds it has no code for. In order:

1. **The app's own code**, for every kind it has a type for. A projection never replaces it: the app
   doesn't pass those kinds to `project`.
2. **A projection**, for a kind the app doesn't know, when the catalog has one that applies and
   binds.
3. **The app's own generic card**, when `project` returns `ProjectionResult.None`: no projection of
   that kind, none whose `when` holds, or every one failed or didn't bind (`problems` says which).
4. **A plain link**, if the app can't draw even that.

A client that doesn't run projections skips step 2 and loses nothing else: the manifest's
`projections` are ignored where they aren't understood, so the Swift and TypeScript ports, and
Kotlin clients older than `livery-projection`, land on step 3. That is why adding projections
needed no `minClient` bump.

Letting a catalog restyle a kind the app already draws (to try a new card for it without a
release) is the app's choice, per kind, and off unless the app turns it on. Livery doesn't decide
it: an app that wants it calls `project` for that kind first and keeps its own card as step 3.

## Why CEL, not jq

Both can reshape JSON. The constraints that decide it:

| | CEL | jq |
| --- | --- | --- |
| Termination | Guaranteed: no loops, no recursion, comprehensions only over finite lists. Cost is bounded by expression size × data size | Turing complete (`def` with recursion, `until`, `repeat`, `recurse`); needs a step limit to be safe at all |
| Result shape | One value. Maps directly to "this input is this value" | A stream of zero or more outputs per expression, which a contract input then has to reduce |
| Errors | Values, absorbed by `&&`/`\|\|` (commutative), so a missing field in one branch needn't fail the whole guard | Exceptions; `?` and `try` work around them |
| Missing data | The optional extension: `value.?a.b.orValue('')` | `.a.b // ""`, which also replaces `false` |
| Specification | [cel-spec](https://github.com/google/cel-spec) with a conformance suite; implementations in Go, Java, C++, JS, Rust and others | A manual; implementations agree on most programs, not all |
| Precedent for this use | Kubernetes admission and CRD validation, Firebase rules, Envoy, Google IAM conditions: untrusted-ish expressions evaluated inside a host | Command-line and batch transformation |

The deciding one is the first. A projection is code that a catalog signs and an app runs on a
phone, over data from the network, while scrolling a feed. CEL is built for exactly that, so a
catalog can't hang the app and its cost can be bounded up front. jq would be the better
language for an author reshaping one big document once.

There is no CEL for Kotlin Multiplatform: `cel-java` is JVM-only. So `livery-projection` has its own
interpreter of a subset, in pure Kotlin with no dependencies, held to
[`conformance/cel.json`](../conformance/cel.json) so the Swift and TypeScript ports can follow it
case by case.

## The subset

Supported, with CEL's semantics:

- **Literals:** int (64-bit, decimal and hex), uint (`1u`), double, string (single, double and
  triple quotes; raw `r'…'`; all of CEL's escapes), bool, `null`, lists, and maps with string,
  int, uint or bool keys. Trailing commas are allowed.
- **Operators:** `?:`, `||`, `&&` (commutative, absorbing errors), `==` `!=` (heterogeneous: `1 == 1.0`),
  `<` `<=` `>` `>=` (across int, uint and double, exactly), `in`, `+` `-` `*` `/` `%` (int and uint
  overflow and division by zero are errors; no mixed-type arithmetic), and unary `!` and `-`.
- **Selection:** `a.b`, `a['b']`, `a[0]` (an int, uint or whole double index), and `has(a.b)`.
- **Optionals:** `a.?b`, `a[?i]`, optional chains (`a.?b.c.d`), `optional.of`, `optional.none`,
  `optional.ofNonZeroValue`, `.hasValue()`, `.value()`, `.orValue(x)`, `.or(opt)`, and optional
  entries in literals (`{?'k': v}`, `[?v]`).
- **Macros:** `all`, `exists`, `exists_one`, `map` (2 and 3 arguments), `filter`, over lists and
  over a map's keys.
- **Functions:** `size`, `int`, `uint`, `double`, `string`, `bool`, `dyn`. Strings: `contains`,
  `startsWith`, `endsWith`, and from CEL's strings extension `charAt`, `indexOf`, `lastIndexOf`,
  `lowerAscii`, `upperAscii`, `replace`, `split`, `substring`, `trim`, and `join` on lists. String
  indexes count code points, as in CEL.
- **Livery's own:** `s.truncate(n)` keeps at most `n` UTF-16 code units, as a contract's
  `maxLength` counts them, never splitting a character. Without it, every bounded input would need
  `size(s) > n ? s.substring(0, n) : s`, and `substring` counts code points while `maxLength`
  doesn't.

**JSON numbers.** A JSON number written as a whole number that fits 64 bits is an int; any other
is a double. CEL's protobuf mapping makes every JSON number a double, but then `value.count + 1` is
an error, and AT Protocol and most APIs mean an integer when they write one.

Not supported, and refused when the expression is compiled: bytes, `timestamp` and `duration`,
`matches` (CEL requires RE2; a backtracking engine on the device would invite slow patterns),
message construction, type names and `type()`, leading-dot names, macros beyond those above, and
the other extension libraries. Add them when a projection needs them, with conformance cases.

**Limits** (`CelLimits`), checked on every expression: 4096 characters of source, nesting 48 deep,
1024 nodes, 20,000 evaluation steps (one per node evaluated and one per comprehension iteration),
64 KiB strings, 4096-element lists and maps, and lists and maps of at most 1 MiB written out as
JSON, counting a value each time it appears (so `[1, 2].map(x, [x, x]).map(…)`, which shares values
rather than copying them, can't grow exponentially), and input nested at most 64 deep. Breaking a
limit is an error for that expression,
never a crash or a hang.

**Compile-time checks.** Every name must be `value`, `context` or a comprehension's variable, and
every function and method must be in the subset with the right number of arguments. Types are
checked when the expression runs, as CEL does with `dyn` values.

## Status

- *Done:* `livery-projection` (the interpreter, `Projector`), the `projections` manifest field,
  publisher checks with examples, and `conformance/cel.json`.
- *Planned:* the Swift and TypeScript ports (the manifest field is ignored there today, so they
  draw their fallback); a `livery-mcp` tool to try a projection against a pasted value; and
  `livery-compose` helpers that take a `Projected` straight to a slot.
