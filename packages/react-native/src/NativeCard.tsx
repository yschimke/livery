import { useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { useColorScheme, View, type NativeSyntheticEvent, type StyleProp, type ViewStyle } from 'react-native';
import LiveryView, { type NativeMessageEvent } from './LiveryViewNativeComponent';
import type { LiverySession } from './session';

/** livery-embed's `EmbedRequest`. */
export interface CardRequest {
  contract?: string;
  component?: string;
  props: Record<string, unknown>;
  theme?: Record<string, string>;
  facts?: Record<string, string>;
  decisionId?: string;
  fillHeight?: boolean;
}

export type CardAction =
  | { route: 'agent'; name: string; action: Record<string, unknown>; shadowed: string[] }
  | { route: 'set'; input: string; value: unknown; agent?: { action: Record<string, unknown>; shadowed: string[] } }
  | { route: 'app'; kind: string; action: string; args: Record<string, string> };

type Message =
  | { type: 'size'; heightDp: number }
  | { type: 'shown'; design: string }
  | { type: 'fallback'; reason: string; pending: boolean }
  | ({ type: 'action' } & CardAction);

export interface NativeCardProps {
  session: LiverySession;
  request: CardRequest;
  colorScheme?: 'light' | 'dark';
  estimatedHeight?: number;
  fallback?: ReactNode | ((reason: string) => ReactNode);
  onAction: (action: CardAction) => void;
  onShown?: (design: string) => void;
  onFallback?: (reason: string) => void;
  style?: StyleProp<ViewStyle>;
  testID?: string;
}

/**
 * How tall each kind of card last was, so the next one in a list takes its place at once rather
 * than growing from nothing and moving what is under it.
 */
const heights = new Map<string, number>();

/** Forgets every height. For tests. */
export const forgetHeights = () => heights.clear();

/** The native view, sized as its card asks, and the app's fallback in its place when nothing can draw. */
export function NativeCard({ session, request, colorScheme, estimatedHeight, fallback, onAction, onShown, onFallback, style, testID }: NativeCardProps) {
  const system = useColorScheme();
  const scheme = colorScheme ?? (system === 'dark' ? 'dark' : 'light');
  const kind = `${session.id} ${request.contract ?? request.component} ${request.props.design ?? ''}`;
  const [height, setHeight] = useState<number | undefined>(() => heights.get(kind) ?? estimatedHeight);
  const [reason, setReason] = useState<string>();
  const text = useMemo(() => JSON.stringify({ ...request, colorScheme: scheme }), [request, scheme]);

  // A tap goes to the handlers of the latest render, whatever render the native view was made in.
  const latest = useRef({ kind, onAction, onShown, onFallback });
  useEffect(() => {
    latest.current = { kind, onAction, onShown, onFallback };
  });

  const onLiveryMessage = useCallback((event: NativeSyntheticEvent<NativeMessageEvent>) => {
    const message = JSON.parse(event.nativeEvent.message) as Message;
    const to = latest.current;
    switch (message.type) {
      case 'size':
        heights.set(to.kind, message.heightDp);
        return setHeight(message.heightDp);
      case 'shown':
        setReason(undefined);
        return to.onShown?.(message.design);
      case 'fallback':
        // Its documents are on their way: the card keeps its place until they are here.
        if (message.pending) return;
        setReason(message.reason);
        return to.onFallback?.(message.reason);
      case 'action':
        return to.onAction(message);
    }
  }, []);

  const failed = reason !== undefined;
  // Never 0: a view with no area isn't drawn, and so never says how tall its card is.
  // One that fills its space keeps it under the fallback: its design is chosen for that height.
  const size: ViewStyle = failed && request.fillHeight ? { opacity: 0, position: 'absolute', top: 0, bottom: 0, left: 0, right: 0 } : failed ? { height: 1, opacity: 0, position: 'absolute', left: 0, right: 0 } : request.fillHeight ? { flex: 1 } : { height: Math.max(height ?? 0, 1) };
  return (
    <View style={[request.fillHeight ? { flex: 1 } : undefined, style]} testID={testID}>
      {/* Kept while the fallback shows: new data or a new catalog can bring its card back. */}
      <LiveryView
        session={session.id}
        request={text}
        onLiveryMessage={onLiveryMessage}
        style={[{ alignSelf: 'stretch' }, size]}
        pointerEvents={failed ? 'none' : 'auto'}
      />
      {failed ? (typeof fallback === 'function' ? fallback(reason) : fallback) : null}
    </View>
  );
}
