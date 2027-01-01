import 'dart:convert';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import 'package:livery_flutter/embed.dart';

/// A stand-in for the native side: answers a session's calls and plays the part of its native
/// views. Nothing is drawn: a test says what a card would, with [say].
class FakeLivery {
  /// [components] is what `LiverySession.components` lists, as JSON.
  FakeLivery({this.components = const []}) {
    forgetHeights();
    _messenger.setMockMethodCallHandler(_sessions, _onCall);
    _messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      final arguments = call.arguments;
      if (call.method != 'create') return call.method == 'resize' ? arguments : null;
      final id = (arguments as Map)['id'] as int;
      views.add(id);
      _messenger.setMockMethodCallHandler(_card(id), (update) async {
        final [Object? session, Object? request] = update.arguments as List;
        requests.add({
          'session': session,
          ...jsonDecode(request! as String) as Map<String, Object?>,
        });
        return null;
      });
      return id;
    });
    addTearDown(() {
      _messenger.setMockMethodCallHandler(_sessions, null);
      _messenger.setMockMethodCallHandler(SystemChannels.platform_views, null);
    });
  }

  static const _sessions = MethodChannel('ee.schimke.livery');
  static TestDefaultBinaryMessenger get _messenger =>
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  static MethodChannel _card(int id) => MethodChannel('ee.schimke.livery/card/$id');

  final List<Object?> components;

  /// Every call to a session, as `(method, arguments)`.
  final List<(String, Map<String, Object?>)> calls = [];

  /// The native views made so far, and what they were asked to show.
  final List<int> views = [];
  final List<Map<String, Object?>> requests = [];

  /// Answers a call before the usual answer does. Throw a [PlatformException] to fail it.
  String? Function(String method)? answer;

  int _opened = 0;

  Future<Object?> _onCall(MethodCall call) async {
    final [Object? method, Object? arguments] = call.arguments as List;
    calls.add((method! as String, jsonDecode(arguments! as String) as Map<String, Object?>));
    return answer?.call(method as String) ??
        switch (method) {
          'open' => '${++_opened}',
          'components' => jsonEncode(components),
          'refresh' => 'Updated',
          _ => '{}',
        };
  }

  /// A message from the card of the view [view], the latest unless given: `size`, `shown`,
  /// `fallback` or `action`.
  Future<void> say(Map<String, Object?> message, {int? view}) =>
      _send(_card(view ?? views.last), MethodCall('message', jsonEncode(message)));

  /// An event of a session.
  Future<void> emit(int session, Map<String, Object?> event) =>
      _send(_sessions, MethodCall('event', [session, jsonEncode(event)]));

  Future<void> _send(MethodChannel channel, MethodCall call) =>
      _messenger.handlePlatformMessage(channel.name, channel.codec.encodeMethodCall(call), (_) {});
}
