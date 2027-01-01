import 'package:flutter/services.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:livery_flutter/livery_flutter.dart';

import 'fake_livery.dart';

const config = LiveryConfig(
  catalog: 'https://example.com/catalog/',
  keys: [LiveryKey(keyId: 'k', publicKey: 'AAAA')],
);

Widget host(Widget child) => Directionality(
  textDirection: TextDirection.ltr,
  child: Align(
    alignment: Alignment.topLeft,
    child: SizedBox(width: 300, child: child),
  ),
);

double heightOf(WidgetTester tester) => tester.getSize(find.byType(LiveryCard)).height;

const platforms = TargetPlatformVariant({TargetPlatform.android, TargetPlatform.iOS});

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  group('a session', () {
    test('sends only the configuration the app set', () async {
      final fake = FakeLivery();
      final session = await LiverySession.open(config);
      expect(fake.calls.single.$1, 'open');
      expect(fake.calls.single.$2, {
        'config': {
          'catalog': 'https://example.com/catalog/',
          'keys': [
            {'keyId': 'k', 'publicKey': 'AAAA'},
          ],
        },
      });
      expect(await session.refresh(), 'Updated');
      expect(fake.calls.last.$1, 'refresh');
      expect(fake.calls.last.$2, {'session': session.id});
    });

    test('says why it could not open', () async {
      FakeLivery().answer = (_) => throw PlatformException(code: 'livery', message: 'no key');
      await expectLater(
        LiverySession.open(config),
        throwsA(isA<LiveryException>().having((e) => e.message, 'message', 'no key')),
      );
    });

    test('keeps its events until the app listens, and apart from other sessions', () async {
      final fake = FakeLivery();
      final session = await LiverySession.open(config);
      final other = await LiverySession.open(config);
      await fake.emit(session.id, {'type': 'Impression', 'designId': 'a'});
      await fake.emit(other.id, {'type': 'Impression', 'designId': 'b'});
      final heard = <String?>[];
      session.events.listen((e) => heard.add(e.designId));
      await fake.emit(session.id, {'type': 'Action', 'designId': 'c'});
      await pumpEventQueue();
      expect(heard, ['a', 'c']);
      await session.close();
      await session.close();
      expect(fake.calls.where((c) => c.$1 == 'close'), hasLength(1));
    });

    test('one catalog opened twice is heard by both, until each is closed', () async {
      // The same configuration is the same native session.
      final fake = FakeLivery()..answer = (method) => method == 'open' ? '7' : null;
      final sessions = [await LiverySession.open(config), await LiverySession.open(config)];
      final heard = <String>[];
      for (final (i, session) in sessions.indexed) {
        session.events.listen((e) => heard.add('$i ${e.type}'));
      }
      await fake.emit(7, {'type': 'Impression'});
      await pumpEventQueue();
      expect(heard, ['0 Impression', '1 Impression']);
      await sessions.first.close();
      await fake.emit(7, {'type': 'Action'});
      await pumpEventQueue();
      expect(heard.last, '1 Action');
      expect(heard, hasLength(3));
      await sessions.last.close();
    });
  });

  group('a card', () {
    testWidgets('sends its data and takes the height its card has', (tester) async {
      final fake = FakeLivery();
      final session = await LiverySession.open(config);
      LiveryCard card(String headline, {double? estimated}) => LiveryCard(
        session: session,
        contract: 'promo/banner@1',
        data: {'headline': headline},
        design: 'bold',
        theme: const {'primary': Color(0xff112233)},
        brightness: Brightness.dark,
        estimatedHeight: estimated,
      );
      await tester.pumpWidget(host(card('Hi', estimated: 90)));
      await tester.pump();
      expect(heightOf(tester), 90);
      expect(fake.requests, [
        {
          'session': session.id,
          'contract': 'promo/banner@1',
          'props': {'headline': 'Hi', 'design': 'bold'},
          'theme': {'primary': '#ff112233'},
          'colorScheme': 'dark',
        },
      ]);
      await fake.say({'type': 'size', 'heightDp': 132});
      await tester.pump();
      expect(heightOf(tester), 132);

      // New data goes to the same view, and the same data isn't sent again.
      await tester.pumpWidget(host(card('Two')));
      await tester.pumpWidget(host(card('Two')));
      await tester.pump();
      expect(fake.views, hasLength(1));
      expect(fake.requests, hasLength(2));

      // The next of its kind starts at that height.
      await tester.pumpWidget(const SizedBox());
      await tester.pumpWidget(host(card('Three')));
      expect(heightOf(tester), 132);
    }, variant: platforms);

    testWidgets('shows the fallback when nothing can draw, and the card when it can again', (
      tester,
    ) async {
      final fake = FakeLivery();
      final session = await LiverySession.open(config);
      await tester.pumpWidget(
        host(
          LiveryCard(
            session: session,
            contract: 'promo/banner@1',
            data: const {},
            fallback: (_, reason) => SizedBox(height: 40, child: Text('plain: $reason')),
          ),
        ),
      );
      await tester.pump();
      await fake.say({'type': 'fallback', 'reason': 'fetching', 'pending': true});
      await tester.pump();
      expect(find.textContaining('plain'), findsNothing);
      await fake.say({'type': 'fallback', 'reason': 'headline: missing', 'pending': false});
      await tester.pump();
      expect(find.text('plain: headline: missing'), findsOneWidget);
      expect(heightOf(tester), 40);
      await fake.say({'type': 'size', 'heightDp': 120});
      await fake.say({'type': 'shown', 'design': 'banner-classic'});
      await tester.pump();
      expect(find.textContaining('plain'), findsNothing);
      expect(heightOf(tester), 120);
      expect(fake.views, hasLength(1), reason: 'the view is kept, to hear when it can draw');
    }, variant: platforms);

    testWidgets('gives an action and a change to the handlers of the latest build', (tester) async {
      final fake = FakeLivery();
      final session = await LiverySession.open(config);
      final heard = <String>[];
      Widget card(String build) => host(
        LiveryCard(
          session: session,
          contract: 'shop/quantity@1',
          data: const {},
          onAction: (action) => heard.add('$build: $action'),
          onChanged: (input, value) => heard.add('$build: $input = $value'),
        ),
      );
      await tester.pumpWidget(card('old'));
      await tester.pumpWidget(card('new'));
      await tester.pump();
      await fake.say({
        'type': 'action',
        'route': 'app',
        'kind': 'navigate',
        'action': 'open',
        'args': {'id': '7'},
      });
      await fake.say({'type': 'action', 'route': 'set', 'input': 'quantity', 'value': 3});
      expect(heard, ['new: navigate open {id: 7}', 'new: quantity = 3']);
    }, variant: platforms);

    testWidgets('fills the height it is given when asked', (tester) async {
      final fake = FakeLivery();
      final session = await LiverySession.open(config);
      await tester.pumpWidget(
        host(
          SizedBox(
            height: 200,
            child: LiveryCard(
              session: session,
              contract: 'promo/banner@1',
              data: const {},
              fillHeight: true,
            ),
          ),
        ),
      );
      await tester.pump();
      expect(heightOf(tester), 200);
      expect(fake.requests.single['fillHeight'], true);
      // Its design is chosen for that height, so it keeps it while the fallback shows.
      await fake.say({'type': 'fallback', 'reason': 'headline: missing', 'pending': false});
      await tester.pump();
      final view = find.byWidgetPredicate(
        (w) => w is AndroidView || w is UiKitView,
        skipOffstage: false,
      );
      expect(tester.getSize(view).height, 200);
      expect(fake.views, hasLength(1));
    }, variant: platforms);
  });
}
