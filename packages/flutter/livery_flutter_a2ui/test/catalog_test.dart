import 'dart:convert';
import 'dart:io';

import 'package:a2ui_core/a2ui_core.dart';
import 'package:a2ui_flutter/a2ui_flutter.dart';
import 'package:a2ui_flutter/basic_catalog.dart' as v1;
import 'package:a2ui_flutter/v0_9/basic_catalog.dart' as v0_9;
import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:livery_flutter/livery_flutter.dart';
import 'package:livery_flutter_a2ui/livery_flutter_a2ui.dart';

import '../../livery_flutter/test/fake_livery.dart';

const catalogId = 'https://example.com/c';

/// What livery-embed answers for the sample catalog's quantity stepper.
final List<Object?> components =
    jsonDecode(File('../../test-data/components.json').readAsStringSync()) as List<Object?>;

class Version {
  const Version(this.wire, this.at, this.base);

  final String wire;

  /// The key of a data binding.
  final String at;
  final CatalogImplementation Function() base;
}

final versions = [
  Version('v0.9', 'path', () => v0_9.basicCatalog()),
  Version('1.0', '@path', () => v1.basicCatalog()),
];

void main() {
  for (final version in versions) {
    group('A2UI ${version.wire}', () {
      late FakeLivery fake;
      late MessageProcessor<ComponentImplementation> processor;
      final problems = <String>[];
      final sent = <Map<String, Object?>>[];
      final appActions = <String>[];

      /// One surface with one card, its quantity bound to the data model or not.
      Future<void> show(WidgetTester tester, Object quantity, {Object? setQuantity}) async {
        for (final list in [problems, sent, appActions]) {
          list.clear();
        }
        fake = FakeLivery(components: components);
        final session = await LiverySession.open(
          const LiveryConfig(catalog: 'https://example.com/', unsigned: true),
        );
        final catalog = await liveryCatalog(
          session,
          base: version.base(),
          catalogId: catalogId,
          options: LiveryA2uiOptions(
            theme: const {'primary': Color(0xff112233)},
            brightness: Brightness.light,
            onProblem: (component, message) => problems.add('$component: $message'),
            onAppAction: (action, component) => appActions.add('$component: $action'),
            fallback: (_, _, _) => const Text('plain'),
          ),
        );
        processor = MessageProcessor(
          catalogs: [catalog],
          unifiedOutbound: true,
          outboundListener: (message) => sent.add(message.toJson()),
        );
        addTearDown(processor.dispose);
        final root = {
          'id': 'root',
          'component': 'ShopQuantity',
          'name': {version.at: '/item/name'},
          'quantity': quantity,
          if (setQuantity != null) 'actions': {'setQuantity': setQuantity},
        };
        const data = {
          'item': {'id': 'i1', 'name': 'Oats', 'quantity': 2},
        };
        final errors = processor.model.onError.subscribe((e) => problems.add('$e'));
        addTearDown(errors.unsubscribe);
        processor.processMessages([
          {
            'version': version.wire,
            'createSurface': {'surfaceId': 'chat', 'catalogId': catalogId},
          },
          {
            'version': version.wire,
            'updateDataModel': {'surfaceId': 'chat', 'path': '/', 'value': data},
          },
          {
            'version': version.wire,
            'updateComponents': {
              'surfaceId': 'chat',
              'components': [root],
            },
          },
        ]);
        expect(sent, isEmpty, reason: 'the messages are valid');
        await tester.pumpWidget(
          Directionality(
            textDirection: TextDirection.ltr,
            child: Align(
              alignment: Alignment.topLeft,
              child: A2uiSurface(surface: processor.model.getSurface('chat')!),
            ),
          ),
        );
        await tester.pump();
      }

      Map<String, Object?> props() => fake.requests.last['props']! as Map<String, Object?>;
      void update(String path, Object value) => processor.processMessages([
        {
          'version': version.wire,
          'updateDataModel': {'surfaceId': 'chat', 'path': path, 'value': value},
        },
      ]);
      const variant = TargetPlatformVariant({TargetPlatform.android});

      testWidgets('draws a component with its values resolved', (tester) async {
        await show(tester, {version.at: '/item/quantity'});
        expect(problems, isEmpty);
        expect(fake.requests.single, {
          'session': isA<int>(),
          'component': 'ShopQuantity',
          'props': {'name': 'Oats', 'quantity': 2},
          'theme': {'primary': '#ff112233'},
          'decisionId': 'a2ui:chat/root',
          'colorScheme': 'light',
        });
        update('/item/name', 'Rice');
        await tester.pump();
        expect(props()['name'], 'Rice');
      }, variant: variant);

      testWidgets(
        "writes a changed value, and sends the agent's event with its context read then",
        (tester) async {
          await show(
            tester,
            {version.at: '/item/quantity'},
            setQuantity: {
              'event': {
                'name': 'quantityChanged',
                'context': {
                  'id': {version.at: '/item/id'},
                },
              },
            },
          );
          update('/item/id', 'i2');
          final wired = (props()['actions']! as Map)['setQuantity'] as Map;
          final event = wired['event'] as Map;
          await fake.say({
            'type': 'action',
            'route': 'set',
            'input': 'quantity',
            'value': 3,
            'agent': {
              'route': 'agent',
              'name': 'setQuantity',
              'action': {
                'event': {
                  ...event,
                  'context': {...event['context'] as Map, 'value': 3},
                },
              },
              'shadowed': <String>[],
            },
          });
          await tester.pump();
          expect(props()['quantity'], 3);
          expect(problems, isEmpty);
          expect(sent, hasLength(1));
          expect(sent.single['action'], containsPair('name', 'quantityChanged'));
          expect(sent.single['action'], containsPair('sourceComponentId', 'root'));
          expect(sent.single['action'], containsPair('context', {'id': 'i2', 'value': 3}));
        },
        variant: variant,
      );

      testWidgets('tells the agent what it got wrong', (tester) async {
        await show(tester, 2);
        await fake.say({'type': 'action', 'route': 'set', 'input': 'quantity', 'value': 3});
        await fake.say({
          'type': 'fallback',
          'reason': 'invalid data: name: long',
          'pending': false,
        });
        await tester.pump();
        expect(find.text('plain'), findsOneWidget);
        expect(problems, [
          "ShopQuantity: ShopQuantity.quantity is not bound to a data-model path, so the card can't "
              'write it',
          'ShopQuantity: invalid data: name: long',
        ]);
      }, variant: variant);

      testWidgets('gives the app the actions the agent left alone', (tester) async {
        await show(tester, 2);
        await fake.say({
          'type': 'action',
          'route': 'app',
          'kind': 'navigate',
          'action': 'open',
          'args': <String, String>{},
        });
        expect(appActions, ['ShopQuantity: navigate open {}']);
      }, variant: variant);
    });
  }
}
