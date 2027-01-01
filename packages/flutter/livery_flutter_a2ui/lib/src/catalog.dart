import 'dart:async';

import 'package:a2ui_core/a2ui_core.dart';
import 'package:a2ui_flutter/a2ui_flutter.dart';
import 'package:flutter/widgets.dart';
import 'package:json_schema_builder/json_schema_builder.dart';
import 'package:livery_flutter/embed.dart';
import 'package:livery_flutter/livery_flutter.dart';

/// How a surface's Livery cards look, and who hears about them.
class LiveryA2uiOptions {
  const LiveryA2uiOptions({
    this.theme = const {},
    this.brightness,
    this.onAppAction,
    this.onProblem,
    this.fallback,
  });

  /// Theme roles (`primary`, `onSurface`, …). Material 3's baseline fills the rest.
  final Map<String, Color> theme;

  /// The system's unless set.
  final Brightness? brightness;

  /// An action of a kind in the session's `appKinds` that the agent wired nothing to.
  final void Function(LiveryAction action, String component)? onAppAction;

  /// What the agent should hear about: data a contract refuses, no design that can draw, a changed
  /// value it gave no path for. Send it as A2UI's `error` message.
  final void Function(String component, String message)? onProblem;

  /// Drawn when no design can. Nothing by default.
  final Widget Function(BuildContext context, LiveryComponentSpec spec, String reason)? fallback;
}

/// [base] with a component for each contract [session] can draw, under [catalogId].
///
/// [base] is one of `a2ui_flutter`'s basic catalogs, or the app's own. It decides the version of
/// A2UI: `package:a2ui_flutter/basic_catalog.dart` is 1.0 and `v0_9/basic_catalog.dart` is 0.9.
Future<CatalogImplementation> liveryCatalog(
  LiverySession session, {
  required CatalogImplementation base,
  required String catalogId,
  LiveryA2uiOptions options = const LiveryA2uiOptions(),
  String? instructions,
}) async => base.derive(
  catalogId: catalogId,
  addComponents: await liveryComponents(session, options: options),
  instructions: instructions,
);

/// A component for each contract [session] can draw, to put in a catalog of the app's own.
Future<List<ComponentImplementation>> liveryComponents(
  LiverySession session, {
  LiveryA2uiOptions options = const LiveryA2uiOptions(),
}) async => [
  for (final LiveryComponentSpec spec in await session.components())
    ComponentImplementation(
      name: spec.name,
      schema: Schema.fromMap(spec.schema),
      builder: (context, node, props, _) =>
          _Card(session: session, spec: spec, options: options, node: node, props: props),
    ),
];

class _Card extends StatelessWidget {
  const _Card({
    required this.session,
    required this.spec,
    required this.options,
    required this.node,
    required this.props,
  });

  final LiverySession session;
  final LiveryComponentSpec spec;
  final LiveryA2uiOptions options;
  final ComponentNode<ComponentImplementation> node;
  final ComponentProps props;

  void _problem(String message) => options.onProblem?.call(spec.name, message);

  /// Sends what the agent wired to a template's action, its paths read now.
  Future<void> _send(AgentAction agent) async {
    if (agent.shadowed.isNotEmpty) {
      _problem("the event context names the template's own arguments ${agent.shadowed}");
    }
    final ComponentContext? context = node.context;
    if (context == null) return;
    if (agent.action.containsKey('functionCall')) {
      // Runs on the device, by the catalog's own function.
      final Object? actions = node.props.peek()['actions'];
      final Object? run = actions is Map ? actions[agent.name] : null;
      if (run is NodeAction) await run();
      return;
    }
    final Map<String, dynamic>? resolved = await context.dataContext
        .withUserActivation()
        .resolveActionAsync(agent.action);
    if (resolved != null) await context.dispatchAction(resolved);
  }

  void _onAction(CardAction action) {
    switch (action) {
      case AgentAction():
        unawaited(_send(action));
      case SetAction(:final input, :final value, :final agent):
        final WritableBinding<Object?>? binding = ComponentProps(node.props.peek()).writable(input);
        if (binding != null) {
          binding.set(value);
        } else {
          _problem(
            "${spec.name}.$input is not bound to a data-model path, so the card can't write it",
          );
        }
        if (agent != null) unawaited(_send(agent));
      case AppAction(:final kind, :final action, :final args):
        options.onAppAction?.call(LiveryAction(kind: kind, action: action, args: args), spec.name);
    }
  }

  @override
  Widget build(BuildContext context) {
    final ComponentContext? a2ui = node.context;
    final written = a2ui?.componentModel.properties ?? const <String, Object?>{};
    // The agent's own colour, where the surface's theme carries one (A2UI 0.9).
    final Object? primary = a2ui?.surface.theme['primaryColor'];
    return NativeCard(
      session: session,
      request: {
        'component': spec.name,
        'props': {
          for (final String key in written.keys)
            // As the agent wrote them: Livery adds the template's arguments before they are read.
            key: key == 'actions' ? written[key] : props.value(key),
        },
        'theme': {...themeRoles(options.theme), if (primary is String) 'primary': primary},
        'decisionId': 'a2ui:${a2ui?.surface.id}/${node.componentId}',
      },
      brightness: options.brightness,
      fallback: switch (options.fallback) {
        final fallback? => (context, reason) => fallback(context, spec, reason),
        null => null,
      },
      onFallback: _problem,
      onAction: _onAction,
    );
  }
}
