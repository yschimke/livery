title: Sharing cards
order: 17

# Sharing cards

**In one line:** mark the card with `Modifier.cardSnapshot`, capture it as a PNG, and
`rememberCardSharer()` puts it in the platform's share sheet with its link.

`livery-share` is optional and draws nothing itself. It captures any composable, so a card is shared
the same way whether a Livery design or your own fallback drew it, and it shows what the person was
looking at: the design they were served, its theme, its loaded images.

## A picture or a link

A share sheet sends one or the other, and the app that receives it decides what people see. Offer
both, and let the person pick:

| | `ShareAs.Image` | `ShareAs.Link` |
| --- | --- | --- |
| What is sent | the PNG, with the message and link as its text | the message and link, as text |
| Chats | the picture, usually with the text as its caption | the text, with a preview built from the link's page |
| Apps that post only pictures | the picture; the text is dropped, link included | not offered, or no picture |
| Opens your app | only from the link in the caption, where it is kept | yes, through an app link |

So the picture should say what it is without its caption: put a name and a short address on it. HTML
isn't a third option: Android has an extra for it (`EXTRA_HTML_TEXT`), but it is a styled
alternative to the text that mail apps may use, not a card other apps draw.

## 1. Add the module

```kotlin
implementation(platform("ee.schimke.composeai:livery-bom:<version>"))
implementation("ee.schimke.composeai:livery-share") // from the release after 0.42.0
```

On Android it brings its own `FileProvider` (`<applicationId>.livery.share`), which serves only the
pictures it wrote, only to the app a person picked. There is nothing to declare.

## 2. Show the card, then share it

The card is captured from the screen, so show it: a sheet with a preview and a button per form tells
people what they are about to send.

```kotlin
val snapshot = rememberCardSnapshot()
val sharer = rememberCardSharer()
val scope = rememberCoroutineScope()
val background = MaterialTheme.colorScheme.surface

Column(Modifier.cardSnapshot(snapshot).background(background).padding(16.dp)) {
  LiverySlot(talk.id, host, fallback = { NativeTalkCard(talk) }) { planTalk(talk) }
  Text("Example Conf · example.com")
}

fun share(shareAs: ShareAs) = scope.launch {
  val card = SharedCard(
    title = talk.title,
    text = "${talk.title}\n${talk.speakers}",
    url = "https://example.com/talks/${talk.id}",
    png = snapshot.capturePng(background = background),
    fileName = talk.title,
  )
  if (sharer.share(card, shareAs) == ShareResult.Copied) showMessage("Copied")
}
Button(onClick = { share(ShareAs.Image) }) { Text("Share image") }
Button(onClick = { share(ShareAs.Link) }) { Text("Share link") }
```

- **Size.** The picture is 1200 px wide by default, and as tall as the card's shape makes it. The
  drawing is replayed at that size, so text is sharp from a small preview.
- **Background.** Pass one. What the card leaves clear is transparent otherwise, and apps that
  convert pictures to JPEG show it black.
- **Everyone's picture alike.** The card is laid out for this person's screen and text size. To send
  the same picture from every phone, give it a fixed width and provide a `LocalDensity` with a
  `fontScale` of 1 around it.
- **Images** are in the picture once they are on screen; an animation is caught at the frame it is on.

## What each platform does

| Platform | `ShareAs.Image` | `ShareAs.Link` |
| --- | --- | --- |
| Android | the Sharesheet, `image/png` with the message as text | the Sharesheet, text, with the card as its preview's thumbnail |
| iOS | the activity sheet, with the picture and the message | the activity sheet, with the link as an item of its own |
| Browser | Web Share with a file; else the picture downloads and the message is copied | Web Share; else copied |
| Desktop | the clipboard, as a picture and as text | the clipboard, as text |

`ShareResult` says which happened: `Opened`, `Copied` (tell the person, nothing else shows it) or
`Failed`. No platform reports reliably whether something was then sent.

## The link's own preview

Chats and social apps don't draw your card for a link: they fetch its page and read its OpenGraph
tags (`og:title`, `og:description`, `og:image`). To have the preview look like the card, serve a
picture of it as `og:image`, 1200 × 630 px. On a JVM server, [`livery-render`](../platforms.md) draws the
same template without a device:

```kotlin
val png = TemplateRenderer.png(template, bindings, RenderSpec(widthDp = 600, heightDp = 315, density = 2f), images, typefaces)
```

Render it once per card and keep it: a preview service gives a page a few seconds, and many cache
what they got for days.

**Give it a design of its own.** A card made for a phone is the wrong shape, and has buttons nobody
can press. Make a contract for the picture with no actions, and a design with the `snapshot` surface
at a fixed size:

```json
{ "surface": "snapshot", "rcApiLevel": 7, "profiles": ["androidx"], "theme": "baked:light",
  "size": { "minWidthDp": 600, "maxWidthDp": 600, "minHeightDp": 315, "maxHeightDp": 315 } }
```

- Set `install` to `Always`, or automatic selection never picks it. It costs the apps nothing: each
  downloads only what the surfaces in its own `targets` draw.
- Pick it as an app does, so tags and audiences work: a `TemplateRepository` on the server, over the
  same channel and with the same trusted key, whose target is
  `PlayerCapabilities("snapshot", …, themes = setOf("baked:light"))`. A new design then reaches link
  previews without a deploy.
- Use large type and few words: a chat draws it as narrow as 300 px. Don't animate it.
- Load the photos first and return them from your `RcImageLoader`'s `cached`, so they are drawn. Ship
  the fonts, or install them where you render: a server's default face is not a phone's.

**Draw it on request,** so what changes in your data is in the next picture:

- Put a version in the picture's address, a hash of the template's `sha256` and the data. The answer
  can then be cached for good, and a change gets a new address, which is what makes a preview service
  fetch it again.
- Draw one at a time and keep the last few. The first picture after a start loads the player and takes
  a few seconds on a small server; the ones after it take a fraction of one.
- When there is no design yet, or drawing fails, answer with another image.
- Limit the size of any photo you didn't make, in bytes and in pixels, before decoding it.

On Linux, Skia's library links to `libGL`, `libX11` and `libfontconfig`, which a Java image may not
have: on Debian or Ubuntu, install `libgl1` and `libfontconfig1`, and the fonts your text needs.
If you copy the jars into one folder, keep them apart: Compose has jars of the same name in different
groups, and one would overwrite another.

If the server can't draw, a scheduled job can draw every picture and publish them as static files, as
current as its last run.

**Say what it is in the page:** `og:image` with `og:image:width`, `og:image:height` and
`og:image:alt`, and `twitter:card` set to `summary_large_image`, without which X draws a thumbnail.
