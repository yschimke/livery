import 'dart:convert';

import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:flutter/widgets.dart';

import 'session.dart';

/// What a card fired, checked against its contract.
sealed class CardAction {
  const CardAction();

  factory CardAction.fromJson(Map<String, Object?> json) => switch (json['route']) {
    'agent' => AgentAction.fromJson(json),
    'set' => SetAction(json['input']! as String, json['value'], switch (json['agent']) {
      final Map<String, Object?> agent => AgentAction.fromJson(agent),
      _ => null,
    }),
    _ => AppAction(
      json['kind']! as String,
      json['action']! as String,
      (json['args']! as Map).cast(),
    ),
  };
}

/// The A2UI action an agent wired to the template's [name], with the template's own arguments in
/// its context; [shadowed] are the agent's keys they replaced.
class AgentAction extends CardAction {
  AgentAction.fromJson(Map<String, Object?> json)
    : name = json['name']! as String,
      action = json['action']! as Map<String, Object?>,
      shadowed = (json['shadowed']! as List).cast();

  final String name;
  final Map<String, Object?> action;
  final List<String> shadowed;
}

/// The card changed [input] to [value] itself.
class SetAction extends CardAction {
  const SetAction(this.input, this.value, this.agent);

  final String input;
  final Object? value;
  final AgentAction? agent;
}

/// An action the app handles.
class AppAction extends CardAction {
  const AppAction(this.kind, this.action, this.args);

  final String kind;
  final String action;
  final Map<String, String> args;
}

/// How tall each kind of card last was, so the next one in a list takes its place at once rather
/// than growing from nothing and moving what is under it.
final Map<String, double> _heights = {};

@visibleForTesting
void forgetHeights() => _heights.clear();

/// A card drawn in a native view, as tall as it asks to be, with [fallback] in its place when
/// nothing can draw. [request] is `livery-embed`'s `EmbedRequest`.
class NativeCard extends StatefulWidget {
  const NativeCard({
    super.key,
    required this.session,
    required this.request,
    required this.onAction,
    this.brightness,
    this.estimatedHeight,
    this.fallback,
    this.onShown,
    this.onFallback,
  });

  final LiverySession session;
  final Map<String, Object?> request;
  final ValueChanged<CardAction> onAction;
  final Brightness? brightness;
  final double? estimatedHeight;
  final Widget Function(BuildContext context, String reason)? fallback;
  final ValueChanged<String>? onShown;
  final ValueChanged<String>? onFallback;

  @override
  State<NativeCard> createState() => _NativeCardState();
}

class _NativeCardState extends State<NativeCard> {
  static const _viewType = 'ee.schimke.livery/card';

  MethodChannel? _channel;
  String _sent = '';
  double? _height;
  String? _reason;

  String get _kind {
    final Map<String, Object?> request = widget.request;
    final Object? design = (request['props'] as Map?)?['design'];
    return '${widget.session.id} ${request['contract'] ?? request['component']} ${design ?? ''}';
  }

  bool get _fills => widget.request['fillHeight'] == true;

  @override
  void initState() {
    super.initState();
    _height = _heights[_kind] ?? widget.estimatedHeight;
  }

  @override
  void dispose() {
    _channel?.setMethodCallHandler(null);
    super.dispose();
  }

  Future<void> _onCall(MethodCall call) async {
    if (!mounted || call.method != 'message') return;
    final message = jsonDecode(call.arguments as String) as Map<String, Object?>;
    switch (message['type']) {
      case 'size':
        final double height = (message['heightDp']! as num).toDouble();
        _heights[_kind] = height;
        if (height != _height) setState(() => _height = height);
      case 'shown':
        if (_reason != null) setState(() => _reason = null);
        widget.onShown?.call(message['design']! as String);
      case 'fallback':
        // Its documents are on their way: the card keeps its place until they are here.
        if (message['pending'] == true) return;
        final reason = message['reason']! as String;
        setState(() => _reason = reason);
        widget.onFallback?.call(reason);
      case 'action':
        widget.onAction(CardAction.fromJson(message));
    }
  }

  void _created(int id) {
    _channel = MethodChannel('$_viewType/$id')..setMethodCallHandler(_onCall);
    _sent = '';
    _send();
  }

  void _send() {
    final MethodChannel? channel = _channel;
    if (channel == null) return;
    final Brightness brightness = widget.brightness ?? MediaQuery.platformBrightnessOf(context);
    final String request = jsonEncode({...widget.request, 'colorScheme': brightness.name});
    final key = '${widget.session.id} $request';
    if (key == _sent) return;
    _sent = key;
    channel.invokeMethod<void>('update', [widget.session.id, request]);
  }

  @override
  Widget build(BuildContext context) {
    _send();
    final String? reason = _reason;
    final TextDirection direction = Directionality.maybeOf(context) ?? TextDirection.ltr;
    final Widget view = switch (defaultTargetPlatform) {
      TargetPlatform.android => AndroidView(
        viewType: _viewType,
        layoutDirection: direction,
        onPlatformViewCreated: _created,
      ),
      TargetPlatform.iOS => UiKitView(
        viewType: _viewType,
        layoutDirection: direction,
        onPlatformViewCreated: _created,
      ),
      _ => throw UnsupportedError('Livery draws on Android and iOS'),
    };
    // Kept, at the same place in the tree, while the fallback shows: new data or a new catalog can
    // bring its card back. Never 0 tall: a view with no area isn't drawn, and so never says how
    // tall its card is.
    final double height = reason != null ? 1 : (_height ?? 0).clamp(1, double.infinity);
    return Stack(
      fit: _fills && reason == null ? StackFit.expand : StackFit.loose,
      children: [
        if (_fills && reason == null)
          KeyedSubtree(key: _viewKey, child: view)
        else
          SizedBox(
            height: height,
            width: double.infinity,
            child: Visibility.maintain(
              visible: reason == null,
              child: KeyedSubtree(key: _viewKey, child: view),
            ),
          ),
        if (reason != null) ?widget.fallback?.call(context, reason),
      ],
    );
  }

  final GlobalKey _viewKey = GlobalKey();
}

/// Theme roles as `livery-embed` reads them: `#AARRGGBB`.
Map<String, String> themeRoles(Map<String, Color> theme) => theme.map(
  (role, color) => MapEntry(role, '#${color.toARGB32().toRadixString(16).padLeft(8, '0')}'),
);
