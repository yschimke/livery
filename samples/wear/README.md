# Wear sample catalog

A Wear widget of up to three rows, each an avatar, a title and a label, and the ways it can go
wrong on a round watch. `livery-render`'s and `livery-review`'s checks are tested on it, so three of
its designs are broken on purpose; don't copy those.

- `rows`: fits every container a watch gives it, in English and French. It shows as many rows as
  there is room for, counting on the height of Latin lines: in Arabic, Hindi and Japanese, whose lines
  are taller, some containers cut the last row (`text-fit`).
- `rows-clipped`: adds padding after choosing how many rows fit, so the last label is cut through
  its letters with blank space below it (`text-fit`).
- `rows-edge`: leaves the last row's side padding out, so its avatar runs past the curve
  (`curved-edge`).
- `rows-artwork`: `rows` over a full-bleed picture from the data, with artwork of its own along the
  edge. Nothing is wrong with it.
- `rows-artwork-edge`: `rows-artwork` with the mistake of `rows-edge`; the picture behind must not
  hide it (`curved-edge`).

The contract has each example in French, Arabic, Hindi and Japanese too, named for its language
(`long@ar`): titles at the limit, a combining accent, a time inside right-to-left text.

Their Kotlin is `livery-capture-cmp`'s `fixtures/WearRows.kt`; the `.rc` files are build output, in
`livery-capture-cmp/build/samples/wear` after `./gradlew :livery-capture-cmp:sampleCatalogs`.
