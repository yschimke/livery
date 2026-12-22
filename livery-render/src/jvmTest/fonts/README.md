# Test fonts

The fonts `livery-render`'s tests draw with on Linux, and the only ones they see (`fonts.conf`), so a
line breaks, an ellipsis falls and a glyph is missing in the same place on every machine. Roboto and Noto,
under the SIL Open Font License 1.1 (`OFL.txt`), regular weight, from Fontsource's npm packages:

| File | From | Holds |
| --- | --- | --- |
| `Roboto-Latin.ttf` | `@fontsource/roboto` 5.3.1, `latin` | Latin and combining marks, as on a watch |
| `NotoSansArabic.ttf` | `@fontsource/noto-sans-arabic` 5.3.1, `arabic` | Arabic |
| `NotoSansDevanagari.ttf` | `@fontsource/noto-sans-devanagari` 5.3.2, `devanagari` | Devanagari (Hindi) |
| `NotoSansJP-Fixture.ttf` | `@fontsource/noto-sans-jp` 5.3.2, `japanese` | only the characters in `samples/wear`'s Japanese examples |

Each is the package's woff2 saved as TrueType with fonttools. After changing the Japanese examples,
subset that one again to their characters (`fontTools.subset`, every layout feature kept).
