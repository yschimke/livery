# Livery in A2UI, for Flutter

[Livery](https://livery.coo.ee/) cards as components of an [A2UI](https://a2ui.org) surface drawn by
[`a2ui_flutter`](https://pub.dev/packages/a2ui_flutter), in A2UI 0.9 or 1.0. An agent names a card and
sends its data; the app draws a signed design that it chose.

> Prototype: used from a checkout of this repository. It is not on pub.dev yet.

Set the app up as [`livery_flutter`](../livery_flutter) says, then:

```dart
import 'package:a2ui_flutter/basic_catalog.dart'; // 1.0; v0_9/basic_catalog.dart for 0.9

final catalog = await liveryCatalog(
  session,
  base: basicCatalog(),
  catalogId: 'https://example.com/a2ui/v1',
  options: LiveryA2uiOptions(onProblem: (component, message) {}), // tell the agent
);
final processor = MessageProcessor<ComponentImplementation>(catalogs: [catalog]);
processor.processMessages(messages);

A2uiSurface(surface: processor.model.getSurface('chat')!)
```

Each contract the device can draw is a component: `shop/quantity@1` is `ShopQuantity`. Send the agent
`session.catalogSchema(catalogId)` so it knows them. [The guide](../../../docs/A2UI.md) says how values,
actions and designs map, and [the sample](../../../samples/a2ui/flutter) is a whole app.
