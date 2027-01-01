import 'package:flutter/widgets.dart';

import 'native_card.dart';
import 'session.dart';

/// An action a card's design fired, checked against its contract.
class LiveryAction {
  const LiveryAction({required this.kind, required this.action, required this.args});

  /// `navigate`, `dismiss`, `open-url`, `app:…`: what the contract says the action is.
  final String kind;

  /// Its name in the contract.
  final String action;
  final Map<String, String> args;

  @override
  String toString() => '$kind $action $args';
}

/// A card the app fills itself: a contract's data, drawn with the design Livery picks for this
/// device.
class LiveryCard extends StatelessWidget {
  const LiveryCard({
    super.key,
    required this.session,
    required this.contract,
    required this.data,
    this.design,
    this.variant,
    this.theme = const {},
    this.brightness,
    this.facts = const {},
    this.decisionId,
    this.estimatedHeight,
    this.fillHeight = false,
    this.fallback,
    this.onAction,
    this.onChanged,
    this.onShown,
    this.onFallback,
  });

  final LiverySession session;

  /// The contract the card is drawn from, such as `promo/banner@1`.
  final String contract;

  /// The contract's inputs and lists, by name. A change moves the values of the card on screen.
  final Map<String, Object?> data;

  /// A design to draw with, rather than the one Livery picks for this device.
  final String? design;
  final String? variant;

  /// Theme roles (`primary`, `onSurface`, …). Material 3's baseline fills the rest.
  final Map<String, Color> theme;

  /// The system's unless set.
  final Brightness? brightness;

  /// Added to the session's facts, for designs with an audience.
  final Map<String, String> facts;

  /// What the card's events carry.
  final String? decisionId;

  /// The room to keep before the first card of this contract says how tall it is.
  final double? estimatedHeight;

  /// Draw in the height the card is given, rather than the card's own.
  final bool fillHeight;

  /// Shown when no design can draw: no network yet, or data the contract refuses.
  final Widget Function(BuildContext context, String reason)? fallback;

  final ValueChanged<LiveryAction>? onAction;

  /// The card changed an input itself: a quantity, a switch. Give the new value back in [data].
  final void Function(String input, Object? value)? onChanged;
  final ValueChanged<String>? onShown;
  final ValueChanged<String>? onFallback;

  @override
  Widget build(BuildContext context) => NativeCard(
    session: session,
    request: {
      'contract': contract,
      'props': {...data, 'design': ?design, 'variant': ?variant},
      if (theme.isNotEmpty) 'theme': themeRoles(theme),
      if (facts.isNotEmpty) 'facts': facts,
      'decisionId': ?decisionId,
      if (fillHeight) 'fillHeight': true,
    },
    brightness: brightness,
    estimatedHeight: estimatedHeight,
    fallback: fallback,
    onShown: onShown,
    onFallback: onFallback,
    onAction: (action) => switch (action) {
      AppAction(:final kind, :final action, :final args) => onAction?.call(
        LiveryAction(kind: kind, action: action, args: args),
      ),
      SetAction(:final input, :final value) => onChanged?.call(input, value),
      // Only an A2UI component has an agent's actions.
      AgentAction() => null,
    },
  );
}
