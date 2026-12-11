title: Projections
order: 22

# Projections

**In one line:** draw data your app was released without. Your app hands Livery a value it doesn't
understand, with a name for what it is; the catalog's CEL expressions turn it into one of your
contracts' datasets, and a signed template draws it.

## When you need one

Your app knows how to fill its contracts from the data it knows. New data arrives after a release:
a new kind of post embed, a record type from another app on the same protocol, a new object in an
API. Without a projection, the app has nowhere to put it and falls back to a plain link. With
one, the catalog says how that data fills a contract you already have, and the next refresh
draws it, with no release.

A projection can only produce data. It still passes the contract's gate (types, lengths, required
inputs), its actions are the contract's, and the template is chosen as usual. So it can make a
card *say* something new, never *do* something your app didn't allow.

## A fallback, not an override

Projections only fill in for data your app can't draw. Keep your own code for everything you
already support, and ask Livery only about the rest:

1. Your own card, for data your app knows.
2. A projection, for data it doesn't, when the catalog has one that fits.
3. Your own generic card, when there is none (`ProjectionResult.None`).
4. A plain link, if all else fails.

Clients that don't run projections yet (the Swift and TypeScript ones) ignore them and go straight
to your generic card. Letting a catalog restyle data your app already draws is up to you, per kind,
and off unless you call `project` for it first.

## In a catalog

`projections/<any>.json` in the source tree:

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
  "facts": { "record.kind": "'blog'" },
  "examples": {
    "full": { "value": { "title": "Writing a CEL interpreter", "cover": "https://cdn.example/c.jpg" }, "context": { "author": "alice.example" } }
  }
}
```

`value` is the raw value and `context` is what your app adds beside it. `livery build` refuses a
projection that names an input its contract lacks, sets a theme role, doesn't compile, or has an
example that doesn't project and bind. `facts` reach design selection, so a design with an
`audience` can be made for one kind of data.

## In the app

```kotlin
val projector = Projector()   // livery-projection; keep one, it caches compiled expressions

when (val r = projector.project(manifest, kind = "fyi.example.blog.entry", value = raw, context = ctx)) {
  is ProjectionResult.Ok -> {
    // Draw r.projected.data with r.projected.contract, passing r.projected.facts to selection.
  }
  is ProjectionResult.None -> {
    // Your own fallback; r.problems says why, for your logs.
  }
}
```

## The language

A subset of [CEL](https://cel.dev), the expression language Kubernetes and Firebase rules use: no
loops or recursion, so every expression ends, and each is held to limits on size and steps. It has
CEL's operators, optionals (`a.?b.orValue('')`), the `map`, `filter`, `all` and `exists` macros,
conversions and the common string functions, plus `truncate(n)` for a contract's `maxLength`. The
full list, and why CEL rather than jq, is in
[`docs/PROJECTIONS.md`](https://github.com/yschimke/livery/blob/main/docs/PROJECTIONS.md).

*Planned:* projections in the Swift and TypeScript clients (they ignore them today and draw your
fallback), and an agent tool to try a projection against a pasted value.
