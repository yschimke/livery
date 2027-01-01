import { useMemo, type ReactNode } from 'react';
import type { StyleProp, ViewStyle } from 'react-native';
import { NativeCard, type CardAction } from './NativeCard';
import type { LiverySession } from './session';

/** An action a card's design fired, checked against its contract. */
export interface LiveryAction {
  /** `navigate`, `dismiss`, `open-url`, `app:…`: what the contract says the action is. */
  kind: string;
  /** Its name in the contract. */
  action: string;
  args: Record<string, string>;
}

export interface LiveryCardProps {
  session: LiverySession;
  /** The contract the card is drawn from, such as `promo/banner@1`. */
  contract: string;
  /** The contract's inputs and lists, by name. A change moves the values of the card on screen. */
  data: Record<string, unknown>;
  /** A design to draw with, rather than the one Livery picks for this device. */
  design?: string;
  variant?: string;
  /** Theme roles (`primary`, `onSurface`, …) as `#RRGGBB` or `#AARRGGBB`. Material 3's baseline fills the rest. */
  theme?: Record<string, string>;
  /** The system's unless set. */
  colorScheme?: 'light' | 'dark';
  /** Added to the session's facts, for designs with an audience. */
  facts?: Record<string, string>;
  /** What the card's events carry. */
  decisionId?: string;
  /** The room to keep before the first card of this contract says how tall it is. */
  estimatedHeight?: number;
  /** Draw in the height {@link style} gives the card, rather than the card's own. */
  fillHeight?: boolean;
  /** Shown when no design can draw: no network yet, or data the contract refuses. */
  fallback?: ReactNode | ((reason: string) => ReactNode);
  onAction?: (action: LiveryAction) => void;
  /** The card changed an input itself: a quantity, a switch. Give the new value back in {@link data}. */
  onChange?: (input: string, value: unknown) => void;
  onShown?: (design: string) => void;
  onFallback?: (reason: string) => void;
  style?: StyleProp<ViewStyle>;
  testID?: string;
}

/** A card the app fills itself: a contract's data, drawn with the design Livery picks for this device. */
export function LiveryCard({ contract, data, design, variant, theme, facts, decisionId, fillHeight, onAction, onChange, ...card }: LiveryCardProps) {
  const request = useMemo(
    () => ({ contract, props: { ...data, design, variant }, theme, facts, decisionId, fillHeight }),
    [contract, data, design, variant, theme, facts, decisionId, fillHeight]
  );
  const route = (action: CardAction) => {
    if (action.route === 'app') onAction?.({ kind: action.kind, action: action.action, args: action.args });
    else if (action.route === 'set') onChange?.(action.input, action.value);
  };
  return <NativeCard {...card} request={request} onAction={route} />;
}
