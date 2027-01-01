import 'dart:async';
import 'dart:convert';

import 'package:flutter/services.dart';

/// A key whose signature on a catalog this app trusts.
class LiveryKey {
  const LiveryKey({required this.keyId, required this.publicKey, this.contracts = const []});

  final String keyId;

  /// The raw Ed25519 public key, in base64.
  final String publicKey;

  /// The contracts it may sign for, as globs; any when empty.
  final List<String> contracts;

  Map<String, Object?> toJson() => {
    'keyId': keyId,
    'publicKey': publicKey,
    if (contracts.isNotEmpty) 'contracts': contracts,
  };
}

/// Which catalog to open, who signs it, and what the app allows it.
class LiveryConfig {
  const LiveryConfig({
    required this.catalog,
    this.keys = const [],
    this.unsigned = false,
    this.bundled,
    this.facts = const {},
    this.agentBytes,
    this.imageHosts = const [],
    this.urlAllowlist = const [],
    this.appKinds = const [],
    this.decisionEndpoint,
    this.decisionContext,
  });

  /// The catalog's base URL.
  final String catalog;

  final List<LiveryKey> keys;

  /// Accept an unsigned catalog. For development only.
  final bool unsigned;

  /// A catalog built into the app, drawn before any download: a folder of the Android app's assets
  /// and of the iOS app's bundle.
  final String? bundled;

  /// What the app knows of itself and its user, for designs with an audience. An agent never sets
  /// these.
  final Map<String, String> facts;

  /// Documents an agent may send inside a message. Refused when null.
  final LiveryAgentBytes? agentBytes;

  /// Hosts whose images may be fetched directly.
  final List<String> imageHosts;

  /// URL prefixes an `open-url` action may open.
  final List<String> urlAllowlist;

  /// Action kinds the app handles itself when an agent wired nothing to them (`navigate`,
  /// `dismiss`, `app:…`).
  final List<String> appKinds;

  /// A decision server for an agent's `{"query": …}` templates, and what it is told.
  final String? decisionEndpoint;
  final Map<String, Object?>? decisionContext;

  Map<String, Object?> toJson() => {
    'catalog': catalog,
    if (keys.isNotEmpty) 'keys': keys,
    if (unsigned) 'unsigned': true,
    'bundled': ?bundled,
    if (facts.isNotEmpty) 'facts': facts,
    'agentBytes': ?agentBytes,
    if (imageHosts.isNotEmpty) 'imageHosts': imageHosts,
    if (urlAllowlist.isNotEmpty) 'urlAllowlist': urlAllowlist,
    if (appKinds.isNotEmpty) 'appKinds': appKinds,
    'decisionEndpoint': ?decisionEndpoint,
    'decisionContext': ?decisionContext,
  };
}

/// Which documents an agent may send inside a message, unsigned.
class LiveryAgentBytes {
  const LiveryAgentBytes({
    required this.contracts,
    this.maxBytes = 64 * 1024,
    this.allowedKinds = const [],
  });

  final List<String> contracts;
  final int maxBytes;
  final List<String> allowedKinds;

  Map<String, Object?> toJson() => {
    'contracts': contracts,
    'maxBytes': maxBytes,
    'allowedKinds': allowedKinds,
  };
}

/// One contract as an A2UI component, which this device has a design for.
class LiveryComponentSpec {
  LiveryComponentSpec.fromJson(Map<String, Object?> json)
    : name = json['name']! as String,
      contract = json['contract']! as String,
      description = json['description'] as String? ?? '',
      schema = json['schema']! as Map<String, Object?>,
      setInputs = (json['setInputs']! as List).cast();

  final String name;
  final String contract;
  final String description;

  /// The component's JSON schema, as A2UI advertises it.
  final Map<String, Object?> schema;

  /// The inputs the card can change itself.
  final List<String> setInputs;
}

/// An impression, a view, an action or an error: Livery's `TemplateEvent`.
class LiveryEvent {
  const LiveryEvent(this.json);

  final Map<String, Object?> json;

  String get type => json['type']! as String;
  String? get designId => json['designId'] as String?;
  String? get decisionId => json['decisionId'] as String?;
  String? get action => json['action'] as String?;
  String? get detail => json['detail'] as String?;

  @override
  String toString() => jsonEncode(json);
}

/// What went wrong in a call to a session.
class LiveryException implements Exception {
  const LiveryException(this.message);

  final String message;

  @override
  String toString() => 'LiveryException: $message';
}

const _channel = MethodChannel('ee.schimke.livery');

/// Every open session by its native number: one configuration opened twice is one native session.
final Map<int, List<LiverySession>> _open = {};

Future<String> _call(String method, Map<String, Object?> args) async {
  // Set before the first call, so no event is missed.
  _channel.setMethodCallHandler(_onCall);
  try {
    return await _channel.invokeMethod<String>('call', [method, jsonEncode(args)]) ?? '';
  } on PlatformException catch (e) {
    throw LiveryException(e.message ?? e.code);
  }
}

Future<void> _onCall(MethodCall call) async {
  if (call.method != 'event') return;
  final [int session, String event] = (call.arguments as List).cast<Object>() as List;
  final heard = LiveryEvent(jsonDecode(event) as Map<String, Object?>);
  for (final LiverySession holder in [...?_open[session]]) {
    holder._heard(heard);
  }
}

/// One catalog, opened on the device: downloaded, checked against the app's keys and kept. Share
/// one between every card of the catalog.
class LiverySession {
  LiverySession._(this.id) {
    (_open[id] ??= []).add(this);
  }

  static const _maxKept = 256;

  /// The native session's number.
  final int id;

  // What cards said before the app listened.
  final List<LiveryEvent> _kept = [];
  late final StreamController<LiveryEvent> _events = StreamController.broadcast(
    onListen: () {
      _kept.forEach(_events.add);
      _kept.clear();
    },
  );
  bool _closed = false;

  /// Opens a catalog. A device that has it already opens at once and refreshes it in the
  /// background; the first start waits for the download. With no network it opens with what there
  /// is, which may be nothing: [components] is then empty until a [refresh].
  static Future<LiverySession> open(LiveryConfig config) async =>
      LiverySession._(int.parse(await _call('open', {'config': config})));

  /// Livery's events, for the app's analytics.
  Stream<LiveryEvent> get events => _events.stream;

  /// The components an agent can be offered: one for each contract this device has a design for.
  Future<List<LiveryComponentSpec>> components() async => [
    for (final Object? spec in jsonDecode(await _call('components', {'session': id})) as List)
      LiveryComponentSpec.fromJson(spec! as Map<String, Object?>),
  ];

  /// The A2UI catalog document of [components], to tell an agent about.
  Future<Map<String, Object?>> catalogSchema(String catalogId) async =>
      jsonDecode(await _call('catalogSchema', {'session': id, 'catalogId': catalogId}))
          as Map<String, Object?>;

  /// Asks for a newer catalog: `Updated`, `NotModified`, or what failed. Cards on screen take what
  /// changed.
  Future<String> refresh() => _call('refresh', {'session': id});

  /// Cards still on screen show their fallback.
  Future<void> close() async {
    if (_closed) return;
    _closed = true;
    final List<LiverySession>? holders = _open[id]?..remove(this);
    if (holders?.isEmpty ?? false) _open.remove(id);
    await _call('close', {'session': id});
    await _events.close();
  }

  void _heard(LiveryEvent event) {
    if (_events.hasListener) return _events.add(event);
    _kept.add(event);
    if (_kept.length > _maxKept) _kept.removeAt(0);
  }
}
